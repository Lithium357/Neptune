# Exact 1.21.11 independent cube world-authority audit

December 11, 2026. Read-only inspection of cached Minecraft 1.21.11 named common classes, Yarn 1.21.11+build.6, with workspace JDK 21 `javap -c -private`. JAR paths and SHA-256 identities are recorded in [cubic-minecraft-1.21.11-api.txt](cubic-minecraft-1.21.11-api.txt). No builds, Minecraft launches, dependency changes, source edits, original-save access or artifact changes were performed. Proposed integration below is not implemented or runtime-accepted by this audit.

The existing repository, native palette view, transport/interest and rendering work remain independent scene infrastructure. They do not make `ServerWorld` or `ClientWorld` authoritative for cubes. Final V1 still requires real independently loaded/generated/saved/ticked/rendered cubes, and all revised gameplay/content scope.

## Verified read and height contracts

| Exact symbol | Inspected behavior | Integration consequence |
| --- | --- | --- |
| `World.getBlockState(BlockPos)` | Calls `isInLoadLimit` first; outside returns VOID_AIR. Inside, converts X/Z to section coordinates, calls `getChunk(int,int)` and delegates to `WorldChunk.getBlockState`. | A cubic read must branch **before** the old height gate and native chunk call. Redirecting only `WorldChunk.getBlockState` leaves high/deep queries returning air first. |
| `World.getFluidState(BlockPos)` | Same initial load-limit gate; outside returns empty fluid. Inside calls `getWorldChunk(position)` and its fluid getter. | Route both state and fluid reads consistently. Water movement cannot be fixed solely through a collision-shape view. |
| `World.isInLoadLimit(BlockPos)` | Requires `!isOutOfHeightLimit(position)` and horizontal `ChunkPos.isLoadable` through `isChunkLoadable`. | The effective runtime bounds must agree with the selected cube dataset and finite X/Z bounds. |
| `WorldView.getBottomY()/getHeight()` defaults | Return `getDimension().minY()/height()`. `World` has no separate declaration of these two methods in the inspected class. | Any Mixin/override plan must account for interface defaults; an injection into a nonexistent declared `World.getHeight` body is not established by this audit. |
| `HeightLimitView.isOutOfHeightLimit(int)` | Compares against `getBottomY()` and `getTopYInclusive()`; section index/count helpers derive from those values. | Broad height overrides affect native section allocation/indexing, not only void damage or read bounds. |
| `World.isValid(BlockPos)` | Static general validity allows Y from -20,000,000 inclusive to +20,000,000 exclusive, plus native horizontal validity. | The target heights are not rejected by this static vertical range; no global replacement of this constant is needed. |
| `World.getWorldChunk(BlockPos)`, `getChunk(int,int)` | Both use X/Z only. The latter requests FULL and casts to `WorldChunk`; status/boolean overload delegates to `ChunkManager`. | Direct callers remain column API boundaries even after world state reads are routed. |

`World.setBlockState(BlockPos,BlockState,int,int)` is also a synchronous column operation: load-limit check, native `getWorldChunk`, native mutation, then listener, neighbor, state-replacement and comparator-related work. Replacing its block array write alone does not establish the native lifecycle, persistence or network effects. Existing asynchronous durable repository mutation cannot simply be returned from this synchronous boolean method as if commit had already succeeded.

## Verified collision path: a lightweight facade is possible

`CollisionView` extends `BlockView`, requires `getWorldBorder()`, `getChunkAsView(int,int)` and `getEntityCollisions(Entity,Box)`, and supplies native block-shape/collision iteration defaults. `World.getChunkAsView(int,int)` currently calls `getChunk(x,z,FULL,false)`; it does not require creation but still returns a native column when present.

`BlockCollisionSpliterator.getChunk(blockX,blockZ)` converts X/Z to section coordinates, caches the returned **BlockView** by horizontal `ChunkPos.toLong`, and calls `CollisionView.getChunkAsView`. `computeNext()` then passes a full integer XYZ `BlockPos.Mutable` to that view's `getBlockState` and native shape context. No Y is packed into this horizontal cache key, and no full-height column is required by this interface contract.

Thus a non-null resident-only cube-backed `BlockView` facade for a requested X/Z can serve native block collision at any valid cube Y. It must dispatch every queried global Y to the appropriate cube; it cannot capture just one cube selected when the X/Z facade was created, because the iterator reuses that facade across Y. It can expose cube-world height metadata without constructing `WorldChunk`.

Important missing-data behavior: `computeNext()` skips a null view. Returning null for unloaded in-bounds cubes would silently permit movement through missing terrain. A playable path needs a separate readiness/movement gate that holds the player at the last safe position until the entire swept/stepping/body/eye neighborhood is resident. Do not synchronously load in a shape query, substitute air, or let a routine missing cube exception crash the player tick.

Native fluid movement has another gate: `Entity.updateMovementInFluid` returns immediately when `isRegionUnloaded()` is true. That method expands the entity bounding box by one block, then calls `World.isRegionLoaded(minX,minZ,maxX,maxZ)` **without Y**. A cubic movement implementation must replace that readiness decision for participating entities with independent 3D cube readiness. Replacing only `getFluidState` can leave an apparently correct water palette with no native swimming/push behavior.

Native collision callbacks also use `World.getBlockState`, `BlockState.getInsideCollisionShape` and block collision callbacks. The inspected entity collision visitor deduplicates nonair intersected positions through `BlockPos.asLong()` in a per-check `LongSet`. Ordinary local movement spans a small Y range, but a long teleport/sweep spanning aliased heights is not a proven wide-position path. Audit or replace that selected cubic path rather than globally changing packed-position semantics.

## Verified native WorldChunk facade allocation blocker

`Chunk`'s constructor accepts a `HeightLimitView`, palettes and optional section array. It allocates:

- `new ChunkSection[heightLimitView.countVerticalSections()]`;
- a same-height post-processing-list array;
- `new ChunkSkyLight(heightLimitView)`;
- then calls `fillSectionArray`, which constructs a new native `ChunkSection` for **every null entry**.

At height24576 this creates 1536 section objects per native column, even if only one cube is wanted. Supplying a mostly-null section array does not make it sparse. A simple subclass/facade still executes its superclass constructor. Raising `World.getHeight()` first and then constructing ordinary world chunks therefore violates the independent allocation boundary.

Use the `BlockView` collision facade for the first read/collision slice. A real `WorldChunk` compatibility facade, if later necessary, needs a separate audited constructor/storage/lifecycle boundary; this audit does not certify a safe one. Never serialize a palette facade through `SerializedChunk` and assume entities, block entities, ticks, light or cube identity survived.

## Verified void and movement wire behavior

`Entity.attemptTickInVoid()` checks **`getY() < getEntityWorld().getBottomY() - 64`**. Base `Entity.tickInVoid()` discards the entity. `LivingEntity.tickInVoid()` applies **4.0 out-of-world damage** through `serverDamage`. With the current -2032 bottom, a player at -10952 is far below the native void threshold. With a proper -12288 cube-world bottom, the analogous threshold would be -12352.

Do not suppress void damage globally or make a gameplay proof depend on invulnerability. For an explicitly participating cubic entity, use the active dataset's lower bound while retaining vanilla behavior elsewhere. A world-wide height override would also alter the constructor/section helpers described above and must not precede their containment/replacement.

`PlayerMoveC2SPacket.PositionAndOnGround` reads/writes **three doubles** and its flags, rather than packed block positions. `ServerPlayNetworkHandler.onPlayerMove` retains native invalid-movement, pending-teleport, collision and speed checks; its vertical clamp is -20,000,000..+20,000,000. Native movement coordinate encoding therefore supports the target heights without a global `BlockPos` protocol change. Keep those movement validations; add cube readiness and authoritative collision rather than accepting arbitrary client coordinates.

However the handler also calls `ServerChunkManager.updatePosition(player)`. That delegates to `ServerChunkLoadingManager.updatePosition`, which updates watched section/entity tracking, native level-manager enter/leave work and native X/Z cylindrical watch packets. Cube interest alone does not disable this ordinary column ticket/watch graph. The native section-position key itself has a different packing contract from block positions; do not assume all packed keys share the 12-bit Y limit.

Spawn is another verified direct column path: `Entity.getWorldSpawnPos(ServerWorld,BlockPos)` calls native `getWorldChunk` and `sampleHeightmap(MOTION_BLOCKING_NO_LEAVES,...)`. Cubic spawn/re-entry must use validated independent cube geometry and bounded context, not this heightmap fallback at an extreme location.

Native interaction/hit/update packets that use `PacketByteBuf.writeBlockPos/readBlockPos` still alias Y; the earlier network audit remains applicable. Movement doubles do not repair placement, breaking, block-entity or update packets.

## Proposed smallest genuinely playable authority slice

This is a proposal for a deliberately bounded gameplay fixture, **not evidence of an implemented hook set or a full V1 world**:

1. Introduce an explicit new-dataset Overworld authority/session gate, independent of existing Normal saves. Attach a bounded resident cube set to both logical worlds. Redirect participating block/fluid reads before native height/chunk gates and provide the resident X/Z collision facades above. Nether, End and inactive/historical worlds retain native methods.
2. Acquire and pin a small independently saved room/platform plus support/interaction halo at each target height. Publish only after server residency and client application readiness. Let an actual native player walk, jump, land and collide across a vertical16-block boundary using native shapes and ordinary validated movement packets. Supply dataset-correct void handling, 3D region readiness and real native player/camera coordinates; a translated preview mesh is not that proof.
3. Treat missing movement support as a pending boundary: bounded async acquisition, no owner-thread waits, last-safe-position correction, then resume after readiness. Keep simulation/collision leases distinct from visual interest so a renderer Forget cannot remove the floor under a player. In the first bounded fixture, instrument every fallback/ticket/chunk request and keep the native startup/carrier footprint fixed; any unexpected column generation is a failed gate, not an acceptable invisible prerequisite.
4. Add validated wide break/place requests for a small explicit fixture block set: signed cube XYZ plus validated local coordinates, session/revision, player reach and server raycast against the authoritative cube view. Use the existing ordered durable repository transaction, publish after commit, then send authoritative updated cube state/receipt. Do not globally change vanilla block-position packing or claim the palette format supports arbitrary block entities/ticks. Read-only walking alone establishes movement/collision, not complete survival interaction.
5. Prove server/client state, collision and durable edit/reload at +9048/-10952, ordinary gravity/void behavior, negative and16-block boundaries, unload/reload, disconnect/re-entry and vanilla Nether/End return. Count generated/loaded/saved cubes and reject any entire-column allocation/serialization attributable to these requests.

Before expanding that fixture into unrestricted player exploration, replace/contain the native X/Z player watch/ticket graph and direct chunk callers, provide independent spawn and heightmap semantics, and complete entities, block entities, scheduled/random work, fluids, neighbors, redstone, lighting and cross-cube content ownership. Broad `getBottomY/getHeight` changes are justified only when those native consumers can no longer create full-height columns from them. The API audit identifies a practical native collision/read seam; it does not establish that a handful of read interceptions alone makes the engine playable.
