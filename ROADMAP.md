# Neptune roadmap

Authoritative scope and complete acceptance criteria: SPECIFICATION.md, section 23. All V1 features and prohibitions remain in scope. This checkpoint works only on Milestone 0.

## Milestone 0 — complete on the tested Windows/RDNA3 environment

| Requirement / acceptance gate | Current evidence |
| --- | --- |
| Initialize exact Fabric project and pin dependencies | Project/build script/wrapper/mod ID `neptune`; exact-version fixture compiled successfully |
| Java 21 | Temurin 21.0.13.1+2 verified; project uses release/toolchain 21 |
| Basic common/client entrypoints | Implemented and compiled |
| Build/test infrastructure and architecture | Gradle wrapper, JUnit, standalone benchmark, client GameTest and architecture document |
| Gradle build succeeds | Final locked wrapper build passed; seven unit tests, zero failures/errors |
| Maximum height | Ten actual codec cases pass; full-height technical preset implemented |
| Minecraft launches with Neptune | Actual client/common entrypoints and integrated server launched; packaged production server entrypoint also passed before EULA gate |
| Test world supports full requested range | Real world bounds, min/max placement and outside-range rejection passed; screenshots inspected |
| Extreme-height blocks survive saving/loading | Real server/world close and disk reopen passed; heightmap, inventory, entities, fluids, structure blocks and border also retained |
| OpenCL detection and CPU/GPU correctness | Java LWJGL detected RDNA3 GPU and matched all 1048576 outputs in all warmups/samples; device/event/buffer results recorded |
| Unsupported OpenCL fails gracefully | Real missing-library and invalid-device processes passed via CPU; unit tests cover runtime failure/cleanup and explicit CPU isolation |
| Reviewable checkpoint and measured results | Local Git repository, source/release artifacts, evidence, measured BENCHMARKS and explicit KNOWN_ISSUES |

## Remaining milestones — not started

| Milestone | Scope | Acceptance focus |
| --- | --- | --- |
| 1 | Deterministic tiled datasets, configurable dimensions, CPU/GPU backends, preview, memory budgets | Reproducible seed, bounded memory, documented CPU/GPU consistency, no tile seams |
| 2 | Continents, basins, plates, boundary classes, mountain foundations, volcanism | Coherent continents, approximate ocean coverage, tectonic correlations |
| 3 | Shelves, slopes, basins, trenches, ridges, seamounts, archipelagos | Depth distribution, continuous trenches, island foundations, rare extreme depths |
| 4 | Mountain systems, erosion, climate, rainfall, hydrology, biomes, refinement | Coherent ridges/valleys/drainage, no chunk or tile seams |
| 5 | Glaciers, snow mechanics, geology, stone families/environment blocks | Plausible glaciers/crevasses, identifiable uncommon powder snow, specified deep snow, complete assets, no new ores/tools |
| 6 | Custom generator/biome source, geology, caves, ore redistribution, vanilla placement, parallel processing | Playability, exploration-order determinism, persistence, accessible survival, statistical ores |
| 7 | Exactly four aquatic mobs, bioluminescence, vents, underwater atmosphere | Intended behaviors, strict populations, measured ambience cost, no roster expansion |
| 8 | Wrecks, redstone lighthouses, alpine camps, archaeology, clouds | Geographic placement, modest loot, working redstone, storytelling, no cairn blocks |
| 9 | Profiling, memory/frame/chunk optimization, exploration/extreme-height playtests, balancing, release | Reproducible build, full required functionality/tests, honest limitations/performance, install instructions, no prohibited expansion |

At each milestone compile, run automated/relevant smoke tests, record actual results, update status/issues/design decisions, and produce a reviewable working checkpoint. Performance targets remain 20 TPS, 60 FPS and configurable memory near 24 GiB, with actual benchmarks required before claims.
