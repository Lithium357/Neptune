# Saving-game hang diagnosis — December 5, 2026

Observed user installation: Minecraft 1.21.10/Fabric, Neptune 0.3.0-development, artifact SHA-256 b0e65847b9614a216f28cb17b707cc1a203049b3dbae8f8121e574e36177640b.

Real launcher latest.log: player joins TestWorld1 at 14:59:33; saving/pausing at 14:59:41; at 14:59:46 the chunk source reports Exception generating new chunk. Root exception: IllegalStateException: Requested chunk unavailable during world generation. Stack follows ChunkRegion.getChunk -> StructureAccessor.getStructureStarts -> VegetationPlanWorld constructor line 41 -> NeptuneChunkGenerator.generateFeatures. This is a confirmed mod error, not an OutOfMemoryError in that log. A preceding Client shutdown crash report records a watchdog while disconnecting.

The captured run reported 28672 MiB maximum heap. The current Fabric launcher profile was independently read and has -Xmx24G. No launcher settings were edited. Increasing heap cannot correct an invalid generation dependency request.

Workspace-only TestWorld1 snapshot: seed -8475683815244478873, settings format 2 / chunk version 3, 215 files, 20750752 bytes excluding session.lock. Source was checked with a read-only exclusive session.lock handle. An earlier ReadWrite lock probe was denied by filesystem permissions; the later read-only check succeeded. Source and snapshot level.dat SHA-256: acfe66072bb08ead15a6d3b65b97e2b4ba104a768febe4840343152779cc859a. Original level.dat still matched after the isolated test started. Original save, mods and launcher profile were not modified. User save/raw reports are not committed.

Baseline experiments are retained honestly: baseline-runtime hit Fabric test framework packet synchronization timeout; baseline-streaming held 16/8 for 60 seconds then failed the framework's all-chunks-render predicate, saving/closing during cleanup. Neither experiment reproduced the original native structure exception. The user launcher log supplies the direct failure evidence.

The optional largeViewSmoke/asyncStreaming profile disables only Fabric GameTest's artificial packet barrier, retaining normal game networking. Ordinary regression tests keep the barrier enabled. This profile tests hold/save/close/reopen rather than waiting for every distant render mesh. It uses 16 GiB heap and real render 16/simulation 8; it does not establish 24 GiB process memory, 20 TPS, 60 FPS or complete distant-mesh rendering.

Final shifted-structure check passed: eight masks matched actual native starts, copied save held/saved/closed, all dimensions saved. See saving-hang-shifted-structures.txt. A 6.612-second catch-up warning remains a performance limitation.
