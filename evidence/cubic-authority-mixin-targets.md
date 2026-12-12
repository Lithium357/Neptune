# Exact 1.21.11 bounded cube-authority Mixin targets

December 11, 2026. Read-only `javap -c -s -private` inspection of the cached named Minecraft 1.21.11 common/client JARs, Yarn 1.21.11+build.6. Provenance/hashes are in [cubic-minecraft-1.21.11-api.txt](cubic-minecraft-1.21.11-api.txt). Only this evidence document was written; no build, Minecraft launch or production source edit occurred. This records verified bytecode seams and separately labels proposed hooks; it does not establish runtime Mixin application or gameplay acceptance.

## Verified target descriptors

All three world methods below are declared on `net.minecraft.world.World`. No declaration overriding these methods was found on the inspected `ServerWorld` or `ClientWorld` classes.

| Target class | Exact named method selector | Proposed narrow hook |
| --- | --- | --- |
| `World` | `getBlockState(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/block/BlockState;` | Cancellable HEAD, return authority state only for an explicitly active Overworld authority query. |
| `World` | `getFluidState(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/fluid/FluidState;` | Cancellable HEAD with the same ownership/bounds predicate. |
| `World` | `getChunkAsView(II)Lnet/minecraft/world/BlockView;` | Cancellable HEAD returning a lightweight full-Y-dispatching resident `BlockView` facade for authority collision queries. |
| `Entity` | `move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V` | Cancellable HEAD readiness gate for explicitly participating entities; retain native movement when ready. |
| `Entity` | `isRegionUnloaded()Z` | Cancellable HEAD replacing the old horizontal-only test with 3D resident readiness for participating entities. |
| `Entity` | `attemptTickInVoid()V` | Redirect only the bottom-Y invocation inside this method, rather than raising the world height or globally suppressing void behavior. |

Expected callback types are `CallbackInfoReturnable<BlockState>`, `CallbackInfoReturnable<FluidState>`, `CallbackInfoReturnable<BlockView>`, `CallbackInfo`, and `CallbackInfoReturnable<Boolean>` respectively. Explicit descriptors avoid overload ambiguity. Runtime validation still needs required injection counts and an actual packaged native gate.

## Verified world method bodies and ordering

`World.getBlockState` bytecode:

```text
0: this.isInLoadLimit(position)
5: if false -> Blocks.VOID_AIR.defaultState
15: derive section X/Z
30: this.getChunk(x,z) -> WorldChunk
36: WorldChunk.getBlockState(position)
```

`World.getFluidState` bytecode:

```text
0: this.isInLoadLimit(position)
5: if false -> Fluids.EMPTY.defaultState
15: this.getWorldChunk(position)
23: WorldChunk.getFluidState(position)
```

HEAD interception is necessary to avoid both the old dimension height rejection and native column request. Hooking only the later `WorldChunk` call cannot repair an extreme query that has already returned air/empty fluid. Inactive worlds and unhandled ordinary queries should continue through the unchanged native body.

`World.getChunkAsView` contains only `getChunk(sectionX,sectionZ,ChunkStatus.FULL,false)` and returns it as `BlockView`. Its descriptor takes **section X/Z**, not block X/Z, and has no Y argument. The facade must evaluate the full incoming block position on every state/fluid request; it cannot permanently choose a single vertical cube when created.

The native `BlockCollisionSpliterator.getChunk` converts candidate block X/Z through `ChunkSectionPos.getSectionCoord`, obtains this view and caches it by horizontal `ChunkPos.toLong`. `computeNext()` passes full integer X/Y/Z to `BlockView.getBlockState`; there is **no world bottom/top/height clipping in the inspected iterator or its constructor**. A null returned view is skipped, so null is not a safe representation of pending in-bounds collision terrain.

## Exact void invocation owner

Inside `Entity.attemptTickInVoid()V`, the relevant instruction is:

```text
5: invokevirtual Entity.getEntityWorld:()Lnet/minecraft/world/World;
8: invokevirtual net/minecraft/world/World.getBottomY:()I
11: bipush 64
13: isub
... compare entity Y against bottom minus64
20: invokevirtual Entity.tickInVoid:()V
```

The exact Mixin `@At(INVOKE)` target is:

```text
Lnet/minecraft/world/World;getBottomY()I
```

It is **World**, with `invokevirtual`, even though the implementation of the height getter originates from the `WorldView` interface default. A redirect instance handler receives the invoked `World` and returns `int`; its inactive fallback can call that world's native `getBottomY()` because only this call site is redirected. The participating entity is the Mixin `this`, allowing a narrower predicate than world identity alone.

For the active cube dataset return its minimum Y, retaining the existing minus64 comparison and virtual `tickInVoid` dispatch. Base entities discard there; living entities apply native out-of-world damage. Do not return a permanently unreachable sentinel, cancel the entire method unconditionally, or alter `World.getBottomY/getHeight` to implement only this protection.

## Verified movement and readiness bodies

`Entity.isRegionUnloaded()Z` expands its current bounding box by1, computes floor/ceil **X/Z only**, and invokes:

```text
Lnet/minecraft/world/World;isRegionLoaded(IIII)Z
```

It negates that result. No Y bounds or cube coordinate is supplied. `Entity.updateMovementInFluid` calls this method before scanning fluids. A 3D override here enables correct fluid readiness, but it is not a substitute for gating a proposed movement before its collision reads.

`Entity.move(MovementType,Vec3d)` ordering inspected:

1. `noClip` branch directly changes position and clears collision flags.
2. Piston adjustment, movement multiplier and sneaking adjustment.
3. Private `adjustMovementForCollisions(Vec3d)`.
4. Conditional fall-resetting water raycast through `World.raycast`.
5. Queue collision checks, change position and update collision/ground flags.
6. Landing/support lookup through `World.getBlockState`, fall handling and native block behavior.

There is **no getBottomY/getTopY/getHeight/isOutOfHeightLimit test in this inspected move/collision chain before collision iteration**. Native movement can therefore retain its shape/step calculations at extreme Y when the views are authoritative. A HEAD gate runs before sneaking and collision reads; a gate placed only at `setPosition` is too late. The active authority must choose its policy for no-clip/spectator entities explicitly; do not use no-clip as the ordinary collision acceptance proof.

The private helper calls native entity collisions for `boundingBox.stretch(movement)`, then:

```text
Entity.adjustMovementForCollisions(Entity,Vec3d,Box,World,List) -> Vec3d
Entity.findCollisionsForMovement(Entity,World,List,Box) -> List
World.getBlockCollisions(Entity,Box) -> Iterable
BlockCollisionSpliterator -> CollisionView.getChunkAsView -> BlockView.getBlockState
```

The public static helper's exact descriptor is:

```text
(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Box;Lnet/minecraft/world/World;Ljava/util/List;)Lnet/minecraft/util/math/Vec3d;
```

Step-up handling makes additional collision queries after stretching upward by `getStepHeight()`; one branch stretches downward by approximately `1e-5`. Preserve these native computations rather than reducing collision readiness to the end-position cube alone.

### Exact collision scan padding

For **each axis**, `BlockCollisionSpliterator` constructs its candidate integer range as:

```text
minimum = floor(box.minAxis - 1e-7) - 1
maximum = floor(box.maxAxis + 1e-7) + 1
```

It then feeds all six coordinates to `CuboidBlockIterator`. At an exact integer lower edge, the epsilon plus subtraction can reach two block coordinates below that edge. A naive `floor(bounds.expand(1))` readiness test can miss a neighboring cube at a16-block boundary. Gate the entire swept/step query with those exact padding rules or an appropriately conservative margin (e.g.2 blocks plus the native step extension), while independently covering eye/fluid/support reads. Keep the finite cube count budget before enumerating this support range.

## Narrow integration and acceptance limits

Proposed hooks must share an explicit active Overworld authority/session and bounded residency predicate. Read callbacks must be nonblocking; acquire/pin beforehand and hold movement at the last safe location while missing support is loaded. Do not return air/null for pending cubes, fall back to implicit column generation inside the facade, or catch missing data by fabricating a floor. The ordinary Nether/End and inactive Normal worlds need exact native fallthrough.

Leave world height, dimension metadata, section-array size and global packed-position/network formats unchanged for this bounded authority fixture. These seams support native resident reads, shapes, movement readiness and correct local void policy; they do not replace native player tickets, entity tracking, spawn, writes, scheduled work or lighting. Record native column request/allocation counters around the actual player fixture, verify same-Y and cross16-boundary collision at both extremes, and retain the separate broader integration requirements in [cubic-world-authority-audit.md](cubic-world-authority-audit.md).
