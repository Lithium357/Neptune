# Geographic simulation foundation

This records the M1–M3 geographic foundations and the completed M4 geographic climate, hydrology and terrain work. It is not the final world generator or a V1 completion claim. The active goal remains the full specification.

## Coordinates and settings

The December 4 user amendment is authoritative: sea level +48, with a 4064-block vertical span centered on zero. The interval is [-2032, 2032), so bedrock starts at -2032 and the highest buildable block is +2031. Moving sea level does not move bedrock or the build limit. A peak 1950 blocks above sea datum would be Y 1998 and fits below the build limit. Earlier sea-level-0 datasets/previews are historical and have been moved to the task's `work/geography-prototypes` directory.

`GenerationSettings` validates finite independent horizontal dimensions, vertical profile, sea level, continent/plate counts, target ocean fraction, tile size, worker count, storage quota, cache and working-memory budgets, and a configured system budget. Defaults remain 250000 × 250000 blocks, 75% ocean, 5 continental groups, 24 plates, 128 cells per tile, 256 MiB cache, 256 MiB working reservation budget, at most 6 workers, 16 GiB geographic storage, and 24 GiB system budget. The latter is a configuration/planning constraint, not OS-wide RSS enforcement. Actual whole-system performance remains a release-validation requirement.

Properties use `world.width`, `world.length`, `world.minY`, `world.height`, `world.seaLevel`, `geography.continents`, `geography.plates`, `geography.oceanPermille`, `geography.tileCells`, `geography.cacheMiB`, `geography.workingMiB`, `geography.workers`, `geography.storageMiB`, and `system.memoryBudgetMiB`. Existing world data retains persisted settings. A different seed, physical setting or algorithm fingerprint is rejected rather than silently substituted. Runtime budgets/backend choice can change without changing geographic values.

The core supports 4096..59999968 horizontal dimensions within Minecraft's coordinate envelope; initialization also checks a conservative storage estimate before scheduling work. Debug vertical profiles require consistent minY/height/sea values. The primary 4064-block profile is unchanged.

## Global model and backend consistency

Current algorithm version 7 establishes seeded continental groups from overlapping elliptical lobes and a bounded coastal perturbation. A bounded calibration grid selects the continental threshold to approximate the configured ocean fraction. This supplies persistent, continent-scale spatial relationships; the world is not composed from independent per-chunk noise decisions.

Plate seeds have movement vectors and continental/oceanic classifications. Pairwise clipped Voronoi boundaries are constructed once as finite global segments. Their movement relationship classifies continental convergence, oceanic–continental convergence, oceanic convergence, continental rift, oceanic divergence and transform boundaries. Continuous segment-distance influence fields establish initial mountain belts, ocean basins/ridges/trenches, fault/rift valleys and volcanic influence. Gentle coordinate deformation curves those boundaries. Geographic refinement and final balancing remain M2–M4 work.

An earlier nearest-two-plates formulation produced visible triangular elevation jumps at plate junctions. That was found by inspecting actual maps and replaced before the M1 checkpoint. The first prototype is not a release candidate.

Global geometry uses seeded integer feature parameters, with StrictMath operations during one-time plan construction and quantization to block coordinates. The packed immutable plan is persisted. CPU and OpenCL samplers use the same unsigned hash, signed 64-bit integer arithmetic, integer square root, fixed interpolation, tie ordering and field layout. No floating-point terrain calculation occurs in the GPU sampling kernel. CPU/GPU equality is tested bit-for-bit, including negative coordinates and high-bit seeds. This does not establish future floating-point erosion equivalence.

The fifteen base fields include elevation, continent/plate membership, boundary class/distance, mountain/volcanic influence, ocean depth/region, volcanic feature type, continentalness, trench/ridge/canyon influence and water level. The global landscape adds actual climate, drainage, spill/runoff, roughness and initial biome data. Glaciers and detailed geology remain M5 algorithms; no placeholder fields pretend to implement them.

## Persistence, concurrency and budgets

Every resolution uses independent 2D tiles with a one-sample shared halo. A 128-cell tile contains 129 × 129 samples and fifteen int32 fields (998460 payload bytes). Sampling uses global coordinates and floor division, including across negative coordinates. Continuous fields interpolate; categorical fields select the nearest lattice sample. Different resolutions agree at shared lattice coordinates. Regional erosion deltas interpolate over exact base terrain; Minecraft rendering/generation integration remains M6.

Dataset manifests persist format/algorithm versions, settings, global plan and SHA-256 fingerprint. Gzip tile files carry identifying headers and CRC integrity checks. Writes use a temporary sibling and atomic rename. Invalid/truncated/corrupt data fails explicitly. Exclusive dataset file locks prevent multiple processes from concurrently altering the same dataset. The store counts existing files against its storage budget, including metadata or abandoned temporary files.

An LRU bounds resident tile payloads. Working-buffer reservations apply backpressure before CPU/native output allocation. Initialization uses a fixed worker pool, bounded submission queue and bounded in-flight set. Requests for the same tile deduplicate; immutable results permit parallel readers. CPU compute and compression can run across workers; a shared OpenCL queue/backend serializes device access safely. No Minecraft API is called by those workers.

Managed payload/working metrics exclude Java object overhead, graphics-driver/context allocations and total process RSS. The standalone tool runs under an explicit JVM heap cap. Full gameplay and system memory headroom are still measured targets for subsequent integration and release work.

## Standalone preview

Build:

```text
gradlew.bat build geographyCorrectness geographyToolsDistribution -PcomputeMode=opencl
```

Extract `build/distributions/neptune-geography-tools-0.2.0-development.zip`. It contains a runnable Java tool and only Gson 2.11.0 / LWJGL 3.3.3 libraries; no Minecraft game JAR, game launch, account login or Gradle runtime is needed to run it:

```text
java -Xmx1G -jar neptune-geography-tools-0.2.0-development.jar --output atlas --backend auto
java -Xmx256M -jar neptune-geography-tools-0.2.0-development.jar --output region --dataset atlas/dataset --backend cpu --x -32768 --z -16384 --regionWidth 32768 --regionLength 32768 --spacing 64 --pixels 512 --cacheMiB 8 --workingMiB 16
```

Open the exported `index.html` for selectable map layers, pan/zoom and central cross-sections. PNGs and CSV transects can also be read directly. `benchmark.json` records actual settings, backend, times, ocean fraction, sampled elevation bounds, managed memory/storage and heap snapshots. Region coordinates and sampling resolutions are configurable; world-scale initialization at unbudgeted fine resolutions is explicitly refused.

The strict `geographyCorrectness` task requires an actual OpenCL backend when requested with `-PcomputeMode=opencl`; a silent CPU fallback cannot turn that gate green. It compares all fifteen fields across four seeds and four grids, then reopens a GPU-written tile using CPU and generates an adjacent CPU tile with identical shared-edge values.

## Ocean datasets — algorithm 3

OceanProfile persists six configurable depth-band weights (defaults 200/350/300/100/40/10 permille), maximum depth 1950, five hotspot chains, and island size scale. Properties are ocean.shelfPermille, slopePermille, abyssPermille, basinPermille, deepPermille, trenchPermille, maximumDepth, hotspotChains and islandScalePermille under the ocean. prefix. The preview accepts the corresponding unprefixed CLI names. Weights must total 1000. These are calibrated targets before islands/canyons/coastal blending, not exact area guarantees.

A bounded 128-square ocean calibration maps continental distance, convergent trench influence, divergent ridge uplift and transform offsets into depth bands. Shore blending keeps the coastline continuous. Trench influence is narrowed with a fourth power and fades near land; extreme depths remain associated with convergent boundaries. Tapered shelf canyon paths incise the seabed. Transform offsets provide submarine cliffs. Curvature and fine erosion remain subsequent refinements.

Hotspot chains follow local plate motion, with decreasing peak height by age. Oceanic-convergence arcs and divergent-ridge seamount chains are explicit global features. Finite quadratic cones blend into the underlying seabed. Occasional calderas receive a lake level only after center and rim sampling proves an enclosed basin; local lake levels take precedence over the ocean datum. Tests caught and corrected that precedence when crater floors lie below sea level.

The fifteen fields now include ocean depth/region, volcanic feature type, continentalness, trench/ridge/canyon influence and water level. MIN_VALUE means no standing water. Categorical water levels preserve datum rather than interpolate a dry sentinel. Hydrology will refine river/lake representation separately. M1's earlier seven-field counts are historical evidence.

The ocean quality gate checks three full-world 256-block grids, band fractions, convergent association of extreme depths, eight-neighbor trench connectivity/elongation, and occurrence of ridges, seamounts, canyons and cliffs. This is geographic validation, not Minecraft terrain, fluids or gameplay testing. CPU/GPU strict equality, persistence switching, and byte-identical standalone CPU reload exports also pass.

## Climate, drainage and regional sampling — M4 geographic acceptance complete

Geographic algorithm 7 adds coordinate-derived folded mountain relief and preserves block-level coastal gradients with 64 times the previous continental-distance precision plus 16-bit coastal-noise interpolation. The maximum planned peak is sea level +1950 (absolute 1998 with the amended datum), additionally bounded by the chosen profile's build limit. Three coarse worlds sample peaks 1886/1950/1950 above sea. This does not validate final alpine morphology. A detailed shoreline inspection exposed repeated ~25-block quantization steps in earlier algorithms; the fixed CPU/GPU samplers and a retained coordinate regression address the cause.

Climate is a separate full-transect compute operation: temperature uses latitude and altitude, while opposing prevailing-wind moisture sweeps recharge over oceans, precipitate more on upslope terrain, and lose moisture inland. Latitude blends the wind regimes gradually. Integer CPU/OpenCL calculations are identical. Rows may be batched independently, but splitting a row would lose its moisture history and is prohibited by the pipeline's complete-transect requests. These are simplified geographic climate indices expressed as deci-degrees C and annual precipitation mm, not a weather forecast.

LandscapeDataset holds a bounded global lattice, default spacing 256, with raw elevation, thermal delta, temperature, precipitation, receiver, rainfall-weighted contributing area, spill elevation, channel water, initial biome and roughness. The default 978-square grid has 956484 cells and 38259360 payload bytes. A conservative 139207168-byte working estimate is checked before allocating. Fine full-world requests fail explicitly if over budget; no resolution is silently substituted. The lattice is geographic data, not blocks or Minecraft chunks.

Drainage uses an eight-neighbor priority flood seeded by ocean and finite-world edges. A primitive stable min heap avoids boxed per-node objects. Receiver edges follow steepest lower filled terrain where possible and retain deterministic flood parents on flats. Each parent precedes its children in processing order, making the graph acyclic. Reverse-order accumulation routes rain-derived runoff to outlets without loss. Depression spill elevations establish lake levels. Conservative synchronous talus transfers deposit exactly what they remove. Drainage-driven incision deepens larger channels, and downstream water surfaces never rise along receiver edges.

Final sampling combines exact global terrain with interpolated thermal correction, neighboring river segments, shared coordinate deformation, tapered valley banks and bounded channel widths. Lake interior drainage does not carve parallel river trenches. Both sides of a chunk/tile query use identical global data and coordinates. Detailed PNGs and CSV transects expose local artifacts; small water transitions between coarse lake levels and actual Minecraft fluid updates remain M6/M9 acceptance work. Regional erosion and rounded shared river junctions now pass independent edge/backend-switch tests. Initial biome classes use elevation, climate, roughness and standing/flowing water. Material/vegetation placement is not yet integrated.

LandscapeStore uses a fingerprinted, bounded gzip snapshot with CRC validation, complete-read checks, exclusive creation/load locking and atomic publication. Different seed/spacing/version fails explicitly. The global model is intentionally modest; fine world-scale arrays are rejected. Regional persistent refinement is implemented; Minecraft integration remains upcoming.

Build and inspect with `gradlew.bat build climateCorrectness landscapeQuality landscapePreview geographyToolsDistribution -PcomputeMode=opencl`. The independent distribution also supports `java -Xmx1G -cp "neptune-geography-tools-0.2.0-development.jar;lib/*" dev.neptune.preview.LandscapePreview --output landscape --backend auto` (use colon rather than semicolon on Linux). Set --seed, --spacing and --dataset as needed. This exports all ten lattice layers, sampled full terrain and three detailed regions, cross-section CSVs, HTML and measured JSON. It is not a gameplay release.

## Regional terrain and curved rivers — M4 final state

Algorithm 7 applies the same smooth boundary-space coordinates to plate membership, mountains, trenches and ridges. Arc/ridge island positions use an iterated inverse of that mapping. Tests reconstruct canonical positions within two blocks and verify actual long-arc curvature; per-world CPU/GPU fields still match exactly.

Landscape format 2 rounds D8 drainage into shared quadratic junctions. An incoming edge ends at a common outgoing edge midpoint, with matching water level and width; headwaters and lake outlets have connecting halves. Scalar Bezier water profiles descend monotonically. Eight short chords approximate each spatial curve for distance queries, and a bounded neighborhood search covers its full support. River incision/banks follow those curves, rather than carving sharp grid corners.

Regional format 2 persists only the correction to analytical terrain. Defaults: regional.spacing=16, regional.tileCells=64, regional.erosionPasses=8 and regional.cacheMiB=16. Physical profile changes are rejected against persisted headers; cache size may change. CLI equivalents are --regionalSpacing, --regionalTileCells, --erosionPasses, --regionalCacheMiB and --regionalDataset. No fine world-scale initialization is performed.

A tile computes a halo of 2 * passes + 1 samples because each erosion pass depends on two neighboring cell layers. CPU and GPU use synchronous conservative transfers. GPU batches upload once and retain two buffers across all passes before one readback. Shore protection preserves wet beds and adjacent water levels; retained potential fill levels let newly submerged banks receive lake water. Final samples respect profile bounds and the sea+1950 peak target.

Tests cover nonzero erosion, every shared vertex and block interpolation position along negative/positive tile edges, independent generation order, CPU/GPU persistence switching, corruption/settings failure, eviction and bounded working/cache metrics. The standalone preview adds three actual erosion maps to its detailed terrain, for 17 PNGs overall; the current CPU reload reproduces every PNG byte-for-byte. Detailed lakes still exhibit small sampled transitions between coarse water levels. Real Minecraft fluid updates and resulting behavior/performance remain M6/M9 validation, not a sealed-lake claim from the preview.
