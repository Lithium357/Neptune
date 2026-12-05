# Geographic simulation foundation

This is the implementation record for Milestone 1 and the initial continental/tectonic work for Milestone 2. It is not the final world generator or a V1 completion claim. The active goal remains the full specification.

## Coordinates and settings

The December 4 user amendment is authoritative: sea level +48, with a 4064-block vertical span centered on zero. The interval is [-2032, 2032), so bedrock starts at -2032 and the highest buildable block is +2031. Moving sea level does not move bedrock or the build limit. A peak 1950 blocks above sea datum would be Y 1998 and fits below the build limit. Earlier sea-level-0 datasets/previews are historical and have been moved to the task's `work/geography-prototypes` directory.

`GenerationSettings` validates finite independent horizontal dimensions, vertical profile, sea level, continent/plate counts, target ocean fraction, tile size, worker count, storage quota, cache and working-memory budgets, and a configured system budget. Defaults remain 250000 × 250000 blocks, 75% ocean, 5 continental groups, 24 plates, 128 cells per tile, 256 MiB cache, 256 MiB working reservation budget, at most 6 workers, 16 GiB geographic storage, and 24 GiB system budget. The latter is a configuration/planning constraint, not OS-wide RSS enforcement. Actual whole-system performance remains a release-validation requirement.

Properties use `world.width`, `world.length`, `world.minY`, `world.height`, `world.seaLevel`, `geography.continents`, `geography.plates`, `geography.oceanPermille`, `geography.tileCells`, `geography.cacheMiB`, `geography.workingMiB`, `geography.workers`, `geography.storageMiB`, and `system.memoryBudgetMiB`. Existing world data retains persisted settings. A different seed, physical setting or algorithm fingerprint is rejected rather than silently substituted. Runtime budgets/backend choice can change without changing geographic values.

The core supports 4096..59999968 horizontal dimensions within Minecraft's coordinate envelope; initialization also checks a conservative storage estimate before scheduling work. Debug vertical profiles require consistent minY/height/sea values. The primary 4064-block profile is unchanged.

## Global model and backend consistency

Algorithm version 3 establishes seeded continental groups from overlapping elliptical lobes and a bounded coastal perturbation. A bounded calibration grid selects the continental threshold to approximate the configured ocean fraction. This supplies persistent, continent-scale spatial relationships; the world is not composed from independent per-chunk noise decisions.

Plate seeds have movement vectors and continental/oceanic classifications. Pairwise clipped Voronoi boundaries are constructed once as finite global segments. Their movement relationship classifies continental convergence, oceanic–continental convergence, oceanic convergence, continental rift, oceanic divergence and transform boundaries. Continuous segment-distance influence fields establish initial mountain belts, ocean basins/ridges/trenches, fault/rift valleys and volcanic influence. Gentle coordinate deformation curves those boundaries. Geographic refinement and final balancing remain M2–M4 work.

An earlier nearest-two-plates formulation produced visible triangular elevation jumps at plate junctions. That was found by inspecting actual maps and replaced before the M1 checkpoint. The first prototype is not a release candidate.

Global geometry uses seeded integer feature parameters, with StrictMath operations during one-time plan construction and quantization to block coordinates. The packed immutable plan is persisted. CPU and OpenCL samplers use the same unsigned hash, signed 64-bit integer arithmetic, integer square root, fixed interpolation, tie ordering and field layout. No floating-point terrain calculation occurs in the GPU sampling kernel. CPU/GPU equality is tested bit-for-bit, including negative coordinates and high-bit seeds. This does not establish future floating-point erosion equivalence.

Implemented fields are elevation, continent ID, plate ID, nearest tectonic boundary class/distance, mountain influence and volcanic influence. Climate, drainage, glaciers, detailed geology and biome fields are not filled with fake placeholders; those datasets will be added with their actual algorithms.

## Persistence, concurrency and budgets

Every resolution uses independent 2D tiles with a one-sample shared halo. A 128-cell tile contains 129 × 129 samples and fifteen int32 fields (998460 payload bytes). Sampling uses global coordinates and floor division, including across negative coordinates. Continuous fields interpolate; categorical fields select the nearest lattice sample. Different resolutions agree at shared lattice coordinates. Adaptive cross-resolution terrain blending is not yet an implemented renderer/generator feature.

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
