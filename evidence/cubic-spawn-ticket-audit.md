# Minecraft 1.21.11 configuration spawn prerequisites

Read-only cached-source/bytecode audit, December14, 2026. Inspected the pinned named common JAR with workspace JDK21 `javap -c -s -private` and `-v`, plus Fabric networking5.1.6+6b6d71a53e source JAR. No builds or game launches. Dependency/JAR provenance is in `cubic-minecraft-1.21.11-api.txt`. This audit separates observations from proposed replacement hooks; it does not establish elimination of runtime player-column tracking.

## Verified task shape and access

Outer class `net.minecraft.server.network.PrepareSpawnTask` is public and implements ServerPlayerConfigurationTask. Fields:

```text
public static final KEY : ServerPlayerConfigurationTask.Key
public static final CHUNK_LOAD_RADIUS : int
package-final server : MinecraftServer
package-final player : PlayerConfigEntry
package-final chunkLoadProgress : ChunkLoadProgress
private stage : PrepareSpawnTask$Stage
```

Declared public methods:

```text
sendPacket(Ljava/util/function/Consumer;)V
hasFinished()Z
tick()V
onDisconnected()V
onReady(Lnet/minecraft/network/ClientConnection;Lnet/minecraft/server/network/ConnectedClientData;)Lnet/minecraft/server/network/ServerPlayerEntity;
getKey()Lnet/minecraft/server/network/ServerPlayerConfigurationTask$Key;
```

`Stage` is a package-access nested static sealed interface. `javap -v` PermittedSubclasses contains exactly LoadPlayerChunks and PlayerSpawn. Both concrete nested classes have **private final** InnerClasses access flags. Their constructors include the synthetic outer task parameter. A new arbitrary Stage implementation is therefore not a drop-in option.

`PrepareSpawnTask$LoadPlayerChunks` fields:

```text
private final world : ServerWorld
private final spawnPos : CompletableFuture<Vec3d>
private final rotation : Vec2f
private chunkLoadingFuture : CompletableFuture<?>
private final chunkCounter : ChunkLoadingCounter
package-final field_61135 : PrepareSpawnTask
```

Methods and constructor descriptors:

```text
<init>(Lnet/minecraft/server/network/PrepareSpawnTask;Lnet/minecraft/server/world/ServerWorld;Ljava/util/concurrent/CompletableFuture;Lnet/minecraft/util/math/Vec2f;)V
public cancel()V
public tryFinish()Lnet/minecraft/server/network/PrepareSpawnTask$PlayerSpawn;
private method_72300(Lnet/minecraft/util/math/ChunkPos;)V
```

`PrepareSpawnTask$PlayerSpawn` has private-final world:ServerWorld, spawnPos:Vec3d, rotation:Vec2f, and package-final synthetic outer field_61141:PrepareSpawnTask. Constructor:

```text
<init>(Lnet/minecraft/server/network/PrepareSpawnTask;Lnet/minecraft/server/world/ServerWorld;Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec2f;)V
```

Its public methods are tick()V and onReady(ClientConnection,ConnectedClientData)ServerPlayerEntity. Private static method_72303(ServerPlayerEntity,ReadView)V restores saved ender pearls and root vehicle after player admission.

## Verified ticket and wait behavior

PrepareSpawnTask.sendPacket loads saved player data, reads SavePos.CODEC, resolves saved dimension and rotation, and constructs LoadPlayerChunks. A present saved Vec3d is used as the position future; absent position falls back through private method_72293(ServerWorld,SpawnPoint) to `SpawnLocating.locateSpawnPos(...)`. Consequently, selecting an existing actor with a verified saved position is a narrower case than replacing native new-player spawn search.

LoadPlayerChunks.tryFinish:

1. Checks spawnPos.isDone at4 and returns null while unresolved. It joins the completed position at16, propagating position-future failure.
2. If chunkLoadingFuture is null, derives ChunkPos from BlockPos.ofFloored(saved Vec3d), then invokes chunkCounter.load(world,Runnable) at57. The runnable is method_72300.
3. method_72300 calls `world.getChunkManager().addChunkLoadingTicket(ChunkTicketType.PLAYER_SPAWN,chunkPos,3)` at13 and stores the returned future in chunkLoadingFuture.
4. Native progress callbacks initialize LOAD_PLAYER_CHUNKS, report chunkCounter full/total counts, and initialize the horizontal spawn position.
5. It checks chunkLoadingFuture.isDone at135. It does **not join that future** before finishing progress and constructing PlayerSpawn at175. A substitute exceptional future therefore needs explicit error checking; merely setting it completed-exceptionally would still permit the native stage transition.

PrepareSpawnTask.hasFinished calls tryFinish and publishes a nonnull PlayerSpawn into its private stage field. PrepareSpawnTask.tick delegates to PlayerSpawn.tick once that stage exists. PlayerSpawn.tick refreshes `ServerChunkManager.addTicket(PLAYER_SPAWN,chunkPos,3)` at25; bypassing only the initial loading ticket would still leave this native ticket refresh.

PlayerSpawn.onReady starts with `ServerWorld.loadChunks(ChunkPos,3)V` at21. Exact implementation:

```text
ChunkPos.stream(center,radius).toList()
server.runTasks(() -> method_72271(list))
```

For radius3 this is the inclusive7x7 horizontal area. The condition first calls ServerEntityManager.loadChunks(), then requires ServerWorld.isChunkLoaded(chunkPos.toLong()) for every position. That is **entity storage readiness**: ServerWorld.isChunkLoaded(J)Z delegates directly to ServerEntityManager.isLoaded(J)Z. This call is not a second independent cube palette check, and cannot safely remain an unconditional wait after its native tickets have been suppressed.

Replacing configuration readiness therefore requires coordinated handling of all three sites: initial loading ticket, waiting-stage ticket refresh, and the final entity-column wait. Do not globally alter ServerWorld.loadChunks or PLAYER_SPAWN ticket semantics.

## Verified threading and lifecycle

Fabric ServerConfigurationConnectionEvents source explicitly documents BEFORE_CONFIGURE and CONFIGURE as running on Netty event loops. ServerConfigurationNetworkAddon.isOnReceiveThread() returns true, and its receive implementation directly calls the registered configuration packet handler. Completing a task in that callback can call the native queue poller and start the next task on that thread. `sendPacket` is therefore not an implicit Minecraft owner-thread boundary.

Native configuration handler fields currentTask and prepareSpawnTask are private. endConfiguration constructs PrepareSpawnTask, queues it before JoinWorldTask, then calls private pollTask(). pollTask calls task.sendPacket synchronously. The normal owner tick chain is:

```text
MinecraftServer.tickNetworkIo
 -> ServerNetworkIo.tick
 -> ClientConnection.tick
 -> TickablePacketListener.tick
 -> ServerConfigurationNetworkHandler.tick
```

That handler tick calls currentTask.hasFinished(), advances finished tasks, and then invokes prepareSpawnTask.tick(). The hasFinished/start-task exception paths disconnect with configuration-error text. `onReady(ReadyC2SPacket)` explicitly forces the main thread before transitioning outbound play and invoking PrepareSpawnTask.onReady.

ServerConfigurationNetworkHandler.onDisconnected invokes prepareSpawnTask.onDisconnected before clearing its field. PrepareSpawnTask.onDisconnected only calls LoadPlayerChunks.cancel when that stage is current, then clears stage. Native cancel only calls spawnPos.cancel(false); it does not define cleanup for repository leases supplied by a replacement implementation. A PlayerSpawn-stage disconnect also requires custom cube ownership cleanup.

## Verified construction and saved-data order

After the final native entity-column wait, PlayerSpawn.onReady:

1. Constructs ServerPlayerEntity at47.
2. Loads player NBT again at86; applies `Entity.readData(ReadView)` through the bootstrap method handle at116.
3. Applies the previously resolved Vec3d/rotation with refreshPositionAndAngles at139.
4. Calls PlayerManager.onPlayerConnect at156; this includes the current explicit bootstrap admission hold, native play-handler setup, GameJoin, initial teleport, and world insertion.
5. Restores saved ender pearls and root vehicle through method_72303 at168, in that order.

The second player-data read and native restoration must remain intact. Replacing a ticket prerequisite is not authorization to discard or silently rewrite saved Pos, Rotation, Motion, FallDistance, RootVehicle or EnderPearls. Checking hasVehicle at onPlayerConnect HEAD does not prove that saved RootVehicle is absent: native vehicle restoration occurs afterward. Selected awake/unmounted support must explicitly reject or separately coordinate such data before bypassing its native entity-chunk prerequisite.

## Proposed narrow replacement

The following is a proposed implementation boundary, not completed behavior:

* Select only the already acknowledged configuration connection/actor and persisted Overworld dataset, with an explicit saved position. Match exact connection plus UUID, not world selection alone. Missing/new-player position and ordinary Overworld/Nether/End actors retain native tasks.
* Associate bounded support admission with the particular outer PrepareSpawnTask. Initialize only immutable selection/identity from a Netty start path; perform repository/controller admission and cleanup on the server owner, normally from hasFinished polling or a server-executed initialization. Do not query worlds or wait for disk on the configuration packet thread.
* The simplest semantic boundary is selected LoadPlayerChunks.tryFinish: return null while bounded asynchronous support is pending; propagate failure/timeout; return native PlayerSpawn with the exact resolved world/position/rotation only after support is pinned. Access to the private nested constructor requires an explicit access strategy; do not introduce an unpermitted Stage subclass. A more surgical alternative is substituting the future at method_72300's ticket invocation, but then exceptional completion must be checked explicitly because vanilla only tests isDone, and native progress counts no longer describe the new cube workload.
* For the same positively selected stage, suppress PlayerSpawn.tick's radius3 ticket refresh and only that onReady call to ServerWorld.loadChunks. Keep construction, saved NBT read, positioning, onPlayerConnect and supported saved-entity restoration native. Bypassing the final call requires an explicit guarantee about saved entity dependencies; cube block palettes alone do not replace entity storage.
* Compute finite body/step/margin support from the resolved position, bound cube count, resident bytes, pending loads and timeout before admission, and hold real repository leases. Accepted acquisitions retain claims until completion. A disconnect must close current leases and dispose late completions without relying on another live handler tick.
* Transfer those pins into a connection-owned admission record before the native stage completes. onPlayerConnect consumes that record and installs the existing actor hold. Retain pins until the runtime PHYSICS controller has acquired equivalent ownership and client application receipts are established, then release configuration ownership. Never create an unpinned interval between configuration and runtime control.
* Cleanup must cover LoadPlayerChunks cancellation, PlayerSpawn waiting for Ready, configuration-to-play failure, actor admission failure, disconnect and server stop. The existing configuration receipt deadline should not silently restart at every polling step. Identity checks and terminal state must prevent stale callbacks from binding a replacement connection.

This would replace one configuration-stage column prerequisite for explicit saved Overworld actors. Native player tracking, world insertion, other entity/chunk callers, respawn target resolution and ordinary runtime column packets remain separately measurable and required work. No runtime column-elimination claim follows from suppressing these three spawn-preparation sites.
