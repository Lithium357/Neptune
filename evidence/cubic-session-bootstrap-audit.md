# Minecraft 1.21.11 saved-player bootstrap and teleport audit

Read-only audit, December 11, 2026. Inspected cached named Minecraft common/client-only JARs with workspace JDK21 `javap -c -s -private` and `-v`. No builds or game launches. Exact dependency provenance is recorded in `cubic-minecraft-1.21.11-api.txt`; this audit concerns that pinned 1.21.11 runtime, not an older join implementation. Facts below are bytecode observations; proposed coordinator hooks are explicitly separated.

## Verified teleport contract

`ServerPlayNetworkHandler` has no public pending-teleport query in its declared API. The relevant fields are private:

```text
requestedTeleportPos Lnet/minecraft/util/math/Vec3d;
requestedTeleportId I
lastTeleportCheckTicks I
```

The public methods are:

```text
requestTeleport(DDDFF)V
requestTeleport(Lnet/minecraft/entity/EntityPosition;Ljava/util/Set;)V
onTeleportConfirm(Lnet/minecraft/network/packet/c2s/play/TeleportConfirmC2SPacket;)V
syncWithPlayerPosition()V
canInteractWithGame()Z
tickLoading()V
```

`requestTeleport(EntityPosition,Set)` sets last-check ticks at offsets0..5; increments requested ID at10..16 and wraps at MAX_INT; invokes `player.setPosition(EntityPosition,Set)` at36; records the resulting player position in requestedTeleportPos at47; constructs/sends PlayerPositionLookS2CPacket at57..60. The double overload constructs EntityPosition with zero delta and an empty flag set. It does not synchronize lastTickXYZ/updatedXYZ.

`onTeleportConfirm` first forces the server main thread at offset9. ID mismatch returns without clearing anything. Matching ID with null pending position disconnects as invalid movement. Matching ID with a pending position applies it at80, copies it to updatedXYZ at91/102/113, invokes `player.onTeleportationDone()` at120, then clears requestedTeleportPos at125. This is the successful native acknowledgement boundary.

Private `handlePendingTeleport()Z` returns true while requestedTeleportPos is nonnull and resends after more than20 handler ticks. It updates last-check ticks even when no teleport is pending. Calling it as a polling query would therefore have side effects. `canInteractWithGame()` merely checks `!dead && remainingLoadingTicks <= 0`; it proves neither cube readiness nor teleport acknowledgement. `tickLoading()` decrements that vanilla countdown, not a terrain capability fence.

**Proposed observation:** add an exact accessor for the pending Vec3d and, if tracking a specific requested teleport, its ID. Capture ID after the request, wait on the server owner thread for native confirmation, and fail/restart if a different request supersedes it. Alternatively observe the successful nonnull-to-null assignment in onTeleportConfirm, preserving its preceding thread/ID validation. An unrestricted method-RETURN event is insufficient because mismatched-ID paths also return normally. Do not manually clear either field. Reset coordinator observation on player replacement, disconnect or dimension handoff.

## Verified saved-position and join order

1. `PrepareSpawnTask.sendPacket(Consumer)V` calls PlayerManager.loadPlayerData(PlayerConfigEntry) at22 and extracts ServerPlayerEntity.SavePos. It resolves the saved dimension and saved position before the play connection exists. Missing saved position falls back to native spawn resolution.
2. `PrepareSpawnTask$LoadPlayerChunks.tryFinish()` waits for spawnPos, constructs ChunkPos from BlockPos.ofFloored(Vec3d), and starts native column loading. Its helper `method_72300(ChunkPos)V` calls `ServerChunkManager.addChunkLoadingTicket(PLAYER_SPAWN,chunkPos,3)` at13. This is X/Z column readiness, not independent vertical cube readiness.
3. `PrepareSpawnTask$PlayerSpawn.tick()` refreshes a PLAYER_SPAWN ticket at saved X/Z with radius3.
4. `ServerConfigurationNetworkHandler.onReady(ReadyC2SPacket)V` forces the main thread at9, transitions outbound to play at41, checks duplicate/join admission, then invokes PrepareSpawnTask.onReady(ClientConnection,ConnectedClientData) at129.
5. Nested `PrepareSpawnTask$PlayerSpawn.onReady` calls `ServerWorld.loadChunks(ChunkPos,3)` at21, constructs ServerPlayerEntity at47, calls loadPlayerData again at86, and applies the data at116. The `javap -v` bootstrap handle proves the consumer is `REF_invokeVirtual Entity.readData(ReadView)V`. It then calls `refreshPositionAndAngles(Vec3d,FF)` at139 before `PlayerManager.onPlayerConnect(...)` at156. After that call it restores ender pearls and root vehicle through method_72303(ReadView).
6. `PlayerManager.onPlayerConnect(ClientConnection,ServerPlayerEntity,ConnectedClientData)V` receives an already-loaded, already-positioned player. It constructs the play handler at169 and transitions inbound at197. It sends GameJoin at326, calls requestTeleport at554, inserts player/list/map membership at603/618, sends world info at639, and invokes ServerWorld.onPlayerConnected at645. It invokes player.onSpawn at665 and enables packet flushing at681. The inspected onSpawn only opens the player screen handler.

Consequently, a play JOIN callback can register a prepared coordinator before ordinary later ticks, but cannot retrospectively prevent configuration-stage native column loading. A native-column-free saved-player bootstrap must address PrepareSpawnTask separately. Existing ordinary carrier prerequisites must remain explicit in measured evidence until that is implemented.

Fabric play capability negotiation and Neptune's current Ready payload are later than configuration spawn preparation. The existing client sends Ready from its client tick only after a world and advertised channel exist. A join-time request cannot assume this payload, decoded Physics Data, or its application receipts already exist.

## Verified simulation hazards before readiness

Pending native teleport does not suspend player simulation:

* `ServerPlayNetworkHandler.tick()V` calls private `tickMovement()Z` at39 when the server is not paused, then continues base network ticking when the result is false.
* `tickMovement()` calls syncWithPlayerPosition at1 and **ServerPlayerEntity.playerTick()V at50**, then restores position from lastTickXYZ, increments handler ticks, updates movement counts and checks floating. No preceding pending-teleport/cube-readiness check protects that playerTick call.
* `ServerPlayerEntity.playerTick()V` invokes `PlayerEntity.tick()V` at15 (except its spectator/unloaded branch), then hunger and other player updates. A packet-only movement gate cannot protect inherited terrain/fluid/void simulation here.
* `ServerPlayerEntity.tick()V` is a separate path. It starts with networkHandler.tickLoading at4, then interaction manager, screen/camera/criterion handling and later terrain-related tickFallStartPos/tickVehicleInLavaRiding. Gating playerTick alone does not establish that this second path is safe.
* `ClientPlayerEntity.tick()V` returns while ClientPlayNetworkHandler.isLoaded is false at4..10, then invokes AbstractClientPlayerEntity.tick at19 before sending movement/input. Vanilla loaded state does not know Neptune Physics Data readiness.

The previously audited Entity attemptTickInVoid uses native World.getBottomY, and Entity.move readiness alone does not suppress the rest of base entity ticking. Saved low-Y actors therefore need a bootstrap simulation gate before terrain authority is usable; a teleport handshake alone is inadequate.

## Proposed smallest bounded coordinator slice

These are implementation proposals, not claims of completed bootstrap:

* Identify an explicitly selected cubic dataset and pending actor before player world admission, using persisted dataset/session metadata. Do not infer activation merely from height, and leave ordinary Overworld/Nether/End players native. `PlayerManager.onPlayerConnect` HEAD is an exact seam receiving the loaded player before its world insertion and before the native initial teleport. Earlier configuration spawn preparation needs a distinct scoped change for column migration.
* While pending, hold that actor's terrain simulation at both ServerPlayerEntity tick/playerTick entry paths, and gate game interactions after their native thread/finite checks. Keep the network handler, configuration/play packets, keepalive/disconnect, cube IO/encoding, receipts and coordinator timeout running. Do not cancel the whole network-handler tick or mutate native invulnerability/noClip flags. Preserve saved position, velocity and fall state through the hold rather than simulating unavailable terrain or supplying a fake floor.
* Establish the corresponding client pending actor before its first terrain simulation. A client gate needs explicit dataset activation knowledge before vanilla loaded state can release ClientPlayerEntity.tick; a late visual Begin alone is not a proof. Continue packet dispatch and cube receiver ticking while the local actor is held.
* Load bounded current body/step/margin support from the repository, deliver PHYSICS, and await application receipts. Attach/refresh exact server/client authority domains. Release only after matching dataset/actor identity, actual server physics residency, client Physics application and the relevant native teleport confirmation are all established. Teleport confirmation and cube receipts are independent fences.
* Bound bootstrap duration and pending work. Missing capability, incompatible dataset, decode/IO failure, disconnect, respawn or world change must terminate/restart ownership explicitly. Failure must not resume an extreme actor into absent terrain. Bootstrap cancellation must retain accepted load/encoding claims until terminal cleanup, as existing controllers do.

Saved root vehicles/ender pearls are restored after onPlayerConnect by the native path; freezing only an unmounted player does not prove vehicle bootstrap. Keep those cases explicit until their ownership and simulation are coordinated. Save/reopen evidence must include real persisted extreme positions, initial connection delay, both acknowledgement fences, timeout cleanup and preserved ordinary dimensions. This prerequisite does not complete world-session/save bootstrap or the broader amended V1 scope.
