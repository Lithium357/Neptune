# Exact Minecraft 1.21.11 cubic-engine feasibility audit

Audit date: December 11, 2026. Stabilization baseline: `7c30904`, tested Neptune `0.4.1-development`. Current source: `0.4.2-cubic-foundation`, an unreleased storage foundation. This audit used existing source and the cached named Minecraft common/client JARs with Yarn `1.21.11+build.6`, inspected using JDK 21 `javap -c -private`. No target-version change, dependency change, cloud operation, original user-save modification, or Minecraft process launch was performed by the audit.

The baseline specification, its governing amendments, [REQUIREMENTS_UPDATE.md](../REQUIREMENTS_UPDATE.md), and the complete archived [world/geography/mob amendment](../specifications/2026-12-05-world-geography-and-mobs.txt) govern the work. The final requirement remains independently addressed, generated, saved, loaded, ticked, rendered and unloaded vertical cubes, with separate horizontal/vertical rendering and simulation ranges. A taller vanilla column cannot satisfy it. Preserve vanilla Nether/End and the existing useful geography implementation.

The final terrain targets are sea Y+48, peaks near Y+9048 and deepest seabed near Y-10952, with construction/geology headroom. The first engineering candidate uses **16×16×16 cubes** and a separate dataset definition of **minimum Y-12288, height24576, maximum Y+12287**. Those bounds provide3239 blocks above the peak target and1336 below the seabed target. Cube size and headroom were delegated engineering choices; these are candidates for the new engine, **not an installed Minecraft world dimension**.

## Evidence and limits

[cubic-minecraft-1.21.11-api.txt](cubic-minecraft-1.21.11-api.txt) preserves bounded raw bytecode/signature excerpts supporting the facts below, with full local JAR paths and SHA-256 values:

- Common named JAR: `cfceb20ecd64cb3628c51efee36de8ec7d44e7bf0ef1d4904d2e3d0bcc4b291e`.
- Client named JAR: `ce0cb4a79674926d7e9bba8ea312b7ebf575e8dd0e3d0ebac619e3306b1f3e7e`.

“Verified” in the constraint tables below means inspected source/bytecode for this exact version. It does not mean an implemented replacement has passed gameplay tests. Existing4064-column tests establish their named checkpoint, not cubic compatibility.

Actual storage-slice runtime results are separate evidence:

- Initial pure cube/file-IO run: [cubic-store-unit-tests.txt](cubic-store-unit-tests.txt), successful in26s. The final suite has100 tests and zero failures/errors in the inspected JUnit XML reports, including eight cube-file tests after the zero-length-record accounting recovery regression was added.
- Actual native test first run: [cubic-native-palette-storage.txt](cubic-native-palette-storage.txt), successful in1m2s. Final-source rerun: [cubic-native-palette-storage-final.txt](cubic-native-palette-storage-final.txt), successful in57s including Gradle/game startup and shutdown. The final diagnostic body measured126.8428ms; that is not a gameplay frame-time result.
- Six requested native cubes:10349 encoded payload bytes; initial logical stored bytes1965; after two boundary edits and reopen1998 bytes; conservative disk accounting61440 bytes. Uniform air payload153 bytes and uniform water180 bytes. Each comparison pass checked24576 block states and384 biome entries. Copy isolation, native counts, exact independent save/edit/reopen, only-six-cubes and malformed payload gates passed.
- Actual native packed-Y negative controls produced856 from9048 and1336 from-10952. This confirms the existing native limit; the independent cube records retain the requested signed coordinates.

These passes establish the storage slice described below. They do not establish gameplay cube access or expanded dimension support.

## Verified native constraints

| Subsystem and exact symbol | Verified behavior | Required integration boundary |
| --- | --- | --- |
| `BlockPos.asLong(int,int,int)`, `unpackLongY`, static initializer | X/Z each use26 bits; Y uses `64−2×26=12` signed bits. The Y field masks before packing and sign-extends on read. Y9048 aliases to856; Y-10952 aliases to1336. A plain `BlockPos` object still holds full integer coordinates. | Audit every packed block-position key and wire format. Use explicit cube coordinates plus local coordinates, or another validated wide key. Do not globally shrink vanilla X/Z packing without preserving Nether/End and ordinary vanilla behavior. |
| `PacketByteBuf.writeBlockPos/readBlockPos` | Encodes one long through `BlockPos.asLong`, reads through `BlockPos.fromLong`. | Native interaction, block-entity and other packets using this primitive need an explicit wide-position protocol boundary. A custom cube-data packet alone cannot fix ordinary interactions. |
| `ChunkSectionPos.asLong/unpackY` | Section coordinates already use22 bits X,20 signed bits Y,22 bits Z. Y mask is1048575. | Section-position packing has sufficient range for the proposed cubes. It must not be confused with12-bit block Y. Root's signed integer cube-record coordinates also avoid that truncation. |
| `DimensionType` static initializer, codec and constructor | `MAX_HEIGHT=(1<<12)−32=4064`, `MAX_COLUMN_HEIGHT=2031`, `MIN_HEIGHT=-2032`; codec and constructor constrain height/minimum/multiples of16 and combined bounds. | Raising JSON limits alone neither fixes packed coordinates nor removes column lifecycles. Dimension/world height access needs deliberate Overworld integration later. |
| `Chunk` constructor | Allocates both `ChunkSection[]` and `ShortList[] postProcessingLists` using `heightLimitView.countVerticalSections()`. The object is owned by an X/Z `ChunkPos`. | A native `WorldChunk`/`ProtoChunk` remains a full-height column allocation/lifecycle even when its palettes are mostly empty. Cube acquisition must not require constructing that column. |
| `SerializedChunk.toNbt/fromNbt` | Root `yPos` is an int, but each section's `Y` is written with `i2b; putByte("Y")` and read with `getByte("Y",0)`. Target section coordinates565 and-685 exceed signed-byte range. | Reuse inner native palette codecs, not this outer column envelope. Persist signed cube Y in a new versioned envelope and reject incompatible data. |
| `RegionBasedStorage.getTagAt/write`, `EntityChunkDataAccess.readChunkData/writeChunkData` | Storage interfaces are addressed by X/Z `ChunkPos`. | Independently replaceable cube records need their own address, storage ownership, unload and atomic-save boundaries. Native entity storage needs separate migration. |
| `ChunkData.writeSections/getSectionsPacketSize` | Iterates every entry of `WorldChunk.getSectionArray()`. Reader rejects a sections buffer larger than2097152 bytes. `ChunkDataS2CPacket` addresses an X/Z chunk. | Stream independently versioned cube payloads/deltas with residency controls and bounded queues. Increasing the old buffer limit is not cube streaming. |
| `ClientChunkManager.ClientChunkMap` | Uses an `AtomicReferenceArray<WorldChunk>`, center X/Z, `getIndex(int,int)` and a horizontal radius. | Replace/bridge client residency with independently present or absent cube Y, rather than merely hiding meshes from loaded columns. |
| `BuiltChunkStorage.setViewDistance/createChunks` | Sets `sizeY=world.countVerticalSections()` and allocates `BuiltChunk[sizeX*sizeY*sizeZ]`; camera updates iterate all section Y. | Bound renderer allocation and rebuild/occlusion scheduling in three dimensions. Separate H/V rendering ranges need real independent residency. Existing section meshing primitives may be reusable; replacement behavior is not yet verified. |
| `Heightmap` constructor and population | Stores256 column maxima with `ceilLog2(chunk.getHeight()+1)` bits each, attached to a `Chunk`; native population scans a column's sections. | Keep surface/skyline knowledge separately from loaded cube bodies. A query must not require loading every cube above or below it. Edits that change skyline need persistent invalidation/metadata rules. |
| `LightStorage`, `SkyLightStorage` | Section light arrays exist, but enabling/retaining and top-section semantics are column-owned. `ChunkLightProvider.checkBlock` queues `BlockPos.asLong()` values. | Cube-local propagation/boundary exchange needs wide queued positions and independent residency. Direct sky must use validated geographic/edit skyline knowledge, not “unloaded means air.” |
| `WorldTickScheduler.scheduleTick` | Routes both block and fluid ticks through a map keyed by `ChunkPos.toLong(tick.pos())`. | Scheduled and random ticks, fluid work and redstone-related delayed actions need cube ownership and independent simulation eligibility. Preserve queued work over unload/reload. |
| `ServerChunkManager`, `ServerChunkLoadingManager`, `ChunkTicketManager`, `ChunkRegion` | Acquisition, holders, generation regions, tickets, watch/tick eligibility and dependencies are built around X/Z chunks and their status graph. | Introduce actual cube acquisition/status/dependency and H/V ticket/range semantics. A standalone store is only a foundation for this replacement. |
| `ServerEntityManager.updateTrackingStatus`, `shouldTick`, `EntityChunkDataAccess` | Load/tick/unload ownership is X/Z `ChunkPos`, although `SectionedEntityCache` already indexes entity sections in3D. | Reuse suitable section indexing; replace column-level eligibility and persistence. Verify movement, spawning, tracking, passengers and block-entity lifecycle across independently unloaded cubes. |
| `PathNode.hash`, `PathNodeMaker.getNode(int,int,int)` | Hash masks Y with255. `getNode` uses that hash directly as the key of an `Int2ObjectMap`, not as a collision-resolved full coordinate key. | Nodes256 Y apart can alias in one search. Whether a particular current navigator reaches such a span is unverified; adopt wider/cube-local keys or prove and enforce a safe search boundary. |

Collision, fluids, redstone and ordinary block interactions also depend on world/block-view access and neighbor/tick eligibility. Their full behavior was **not** proved by reading the entry points above. A replacement must explicitly handle absent neighboring cubes, cross-cube updates, pending work and no duplication/loss; it must not manufacture a full-height column or force all vertical neighbors to answer a local query. Structure references, starts, masks and generation dependencies likewise require a separate cross-cube ownership audit before native structure/vegetation generation is routed into cubes.

## Native palette APIs that can be reused now

`PalettesFactory` is a standalone public class in1.21.11. `PalettesFactory.fromRegistryManager(dynamicRegistryManager)` constructs:

- `getBlockStateContainer()`: mutable native16³ `PalettedContainer<BlockState>`.
- `blockStatesContainerCodec()`: native codec built from `BlockState.CODEC`, `PaletteProvider.forBlockStates(Block.STATE_IDS)` and AIR. Persistence uses named states/properties and packed palette data, not a file of unstable global state IDs.
- `getBiomeContainer()` and `biomeContainerCodec()`: native4³ registry-entry biome palette and corresponding registry-aware codec.

`new ChunkSection(blockStates, biomes)` calls `calculateCounts()`. `ChunkSection.copy()` copies its block and biome containers and counts. `PalettedContainer.copy()` uses `Data.copy()`. `ChunkSection` itself has no absolute position or world/chunk field; a local section is therefore a practical reusable16³ cube payload without constructing a column. Source ownership/synchronization is still required while taking a snapshot. These copy APIs do not establish arbitrary concurrent mutation safety.

Uniform air/water can use the native singular palette representation; no duplicate palette implementation is necessary. The new `NativeCubeSnapshot` holds a defensive section copy and stores both native palette codecs in an explicit signed-XYZ/format1 envelope. Its decode is strict and bounded; it does not use `SerializedChunk`, `BlockPos.asLong`, world block access or native column requests.

## Existing Neptune limits that must migrate

| Current source location | Verified intermediate assumption | Migration requirement |
| --- | --- | --- |
| [GenerationSettings](../src/main/java/dev/neptune/geography/GenerationSettings.java) | `minY>=-2032`, height<=4064, upper exclusive<=2032; defaults-2032/4064/sea48. | New independently versioned cube-world definition/bounds; do not reinterpret old saved settings. |
| [OceanProfile](../src/main/java/dev/neptune/geography/OceanProfile.java) | Maximum depth is restricted to1401..2000, default1950. | Retune bathymetry and its distributions to the confirmed depth target. |
| [GeographicPlan](../src/main/java/dev/neptune/geography/GeographicPlan.java), [geography.cl](../src/main/resources/neptune/kernels/geography.cl) | CPU and OpenCL both clamp terrain to sea+1950 and configured old minimum/maximum clearance. | Change CPU/GPU references together, version geographic datasets and remeasure numerical agreement/coverage. |
| [LandscapeDataset.Sample.erodedBy](../src/main/java/dev/neptune/landscape/LandscapeDataset.java) | Retains a sea+1950 elevation clamp. | Remove/rescale intermediate caps consistently through regional and erosion stages. |
| [NeptuneChunkGenerator](../src/main/java/dev/neptune/world/NeptuneChunkGenerator.java) | Reports4064/-2032; `fill` computes geology from global minimum Y through highest bed, then fills sections upward from that minimum. `getColumnSample` allocates the entire height. | Request and assemble bounded cube intervals with reusable immutable column/geographic context. A different disk format alone cannot remove this full-height work. |
| [VegetationPlanWorld](../src/main/java/dev/neptune/world/VegetationPlanWorld.java), [WriteOwnership](../src/main/java/dev/neptune/vegetation/WriteOwnership.java), [NativeVegetationCandidates](../src/main/java/dev/neptune/world/NativeVegetationCandidates.java) | Local position is `(y-bottom)*256+z*16+x`; bound is4064*256; owner neighborhood and commit lock are horizontal-column based. | Version candidate ownership/persistence and introduce deterministic cross-cube group resolution. Preserve native pairs, complete kelp, vines, masks, block entities and interrupted replay evidence. |
| [ReferenceSkyLight](../src/main/java/dev/neptune/lighting/ReferenceSkyLight.java) | Bounded static opacity-based reference for existing planning; engine-light tests cover full stone/leaves including top boundary. | Retain the useful reference but do not mistake it for a dynamic sparse-cube lighting engine, shape-occlusion proof or emission implementation. |
| Existing dimension JSON and saved world metadata | The actual Overworld remains the tested4064 column profile; current saved formats intentionally reject incompatible settings. | Keep existing saves/artifacts separate. New cube records and later gameplay formats require explicit identities and no silent conversion. |

Climate/PET, lapse rate, glacier morphology, cave/ore placement, geological depth ranges and volumetric water/seabed habitats require calibration against the expanded geography. Source inspection alone does not establish suitable distributions after rescaling. Preserve the regional/geographic work and retune it behind new dataset versions rather than replacing it with unrelated cube noise.

## First functional boundary: independent storage, not gameplay cubes

The first permitted slice is a real independently addressed storage path using `CubePosition`, `CubeWorldDefinition`, `CubeFileStore` and native `NativeCubeSnapshot`, exercised inside an actual1.21.11 test process. It has concrete payloads, native state/biome palettes, bounded files, format/identity checks and independent edit/save/read/reopen operations. It is not an empty engine scaffold.

The native diagnostic obtains only registries from the diagnostic world. Six standalone cubes cover the+9048/-10952 targets, vertical16-block neighbors, uniform air and uniform water. It compares4096 states and64 biome entries per cube, checks copy independence and native counts, edits opposite boundary faces, closes/reopens the independent store and verifies that no intervening column cubes were allocated. A native packed-Y negative control demonstrates why this storage address differs from vanilla block packing. Temporary test files belong under the passed workspace output path.

This **does not** mean a player can visit those heights, that the diagnostic dimension was raised, or that any cube was installed into `ServerWorld`/`ClientWorld`. The current Minecraft world is still the diagnostic column preset. No renderer, ticket graph, native interaction packet, fluid scheduler, entity manager, structure pass or world chunk generator has been replaced by this slice.

## Remaining acceptance gates

1. Preserve the passing native palette/file and pure file-IO gates recorded above, including actual bytes, exact state/biome equality, strict corrupt/version/bounds/budget rejection and safe reopen. Keep ordinary0.4.1 regression evidence distinct. Broader crash/power-loss recovery and long-run file scalability remain additional work.
2. Introduce actual independently requested cube acquisition/generation/residency into an Overworld-only runtime path. Demonstrate by instrumentation that a cube request never generates, loads, allocates or serializes the entire vertical column.
3. Supply wide-position boundaries and versioned cube/network protocols; implement bounded server/client H/V loading and rendering ranges, with independent H/V simulation ranges. Preserve vanilla Nether/End behavior and client/server agreement.
4. Prove cross-cube native feature ownership, boundary lighting, fluid/neighbor/redstone/scheduled work, collision, block entities, entities and navigation. Test interrupted generation, edited save/reload and unload/reload at both extremes and boundaries, without losing queued state or duplicating content.
5. Recalibrate geography, climate/PET, snow/glaciers, geology/caves/ores and volumetric habitats for sea+48/peak+9048/seabed-10952 plus agreed headroom. Validate across seeds and CPU/GPU paths with explicit new formats.
6. Measure bounded RAM/VRAM, disk and pending-work budgets, exploration throughput, frame times and simulation behavior. Retain the complete revised V1 content/survival/multiplayer scope. Neither a storage pass nor a taller column completes cubic-engine acceptance or V1.
