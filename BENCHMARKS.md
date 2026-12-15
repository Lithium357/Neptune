# Neptune measured results

This is a chronological evidence journal. The initial December4 sections describe historical Minecraft1.21.10 checkpoints; current source targets the explicitly approved1.21.11. See the dated1.21.11 repair/revalidation sections below for current results.

Measured locally on December 4, 2026. Target: Minecraft 1.21.10 / Fabric / JDK 21. All entries below distinguish the actual exercised behavior from broader V1 objectives. No 20 TPS, 60 FPS, or full-world memory claim is made.

## Environment and commands

Java: Temurin 21.0.13.1+2. Gradle wrapper: 8.14.3 with verified distribution SHA-256. Loom: 1.11.8. Loader: 0.20.1. Fabric API: 0.138.4+1.21.10. Yarn: 1.21.10+build.3. LWJGL: 3.3.3. Dependency locks are checked in.

OpenCL/clinfo identifies Radeon RX 7800 XT / gfx1101, driver 3686.0 (PAL,LC), device OpenCL 2.0, OpenCL C 2.0, platform OpenCL 2.1, compiler available, and 17,163,091,968 bytes reported global device memory. The CPU/RAM hardware target is the user's Ryzen 5 5600 / 32 GiB specification; this checkpoint does not independently measure installed total system RAM.

Executed from the project with JAVA_HOME pointing to Java 21 and a workspace-local GRADLE_USER_HOME:

```text
gradlew.bat --no-daemon --console=plain --write-locks build runClientGameTest computeBenchmark computeCpuBenchmark computeInvalidDeviceBenchmark computeMissingRuntimeBenchmark -Pelements=1048576
gradlew.bat --no-daemon --console=plain --write-locks build runClientGameTest productionServerSmoke
gradlew.bat --no-daemon --console=plain build computeBenchmark computeCpuBenchmark computeInvalidDeviceBenchmark computeMissingRuntimeBenchmark productionServerSmoke -Pelements=1048576
```

The second run corrects a test-only simulation-distance option from unsupported 4 to supported 5. The last run gives CPU and GPU equal warmups and verifies the locked build. The final client run uses view distance 2 and simulation distance 5; it is not an ordinary-settings performance benchmark.

## Build and automated tests

The exact-version Fabric fixture built successfully, followed by the Neptune project. Seven JUnit tests pass with zero failures/errors: five compute tests (stable hash/order behavior, missing-native recovery, runtime-device recovery, CPU-only isolation, invalid options) and two configuration persistence/validation tests. Test XML is retained in `evidence/TEST-*.xml`.

The Gradle wrapper downloaded and verified its distribution. The lockfile covers resolved project dependencies. The release contains common/client entrypoints and four nested LWJGL core/OpenCL/native JARs with distinct Fabric IDs. The later all-in-one packaging also nests the complete Fabric API JAR as a fifth dependency. Test-mod classes are excluded.

The production Fabric server launcher loaded the actual remapped Neptune JAR and its nested dependencies on Minecraft 1.21.10, reached the common entrypoint, and stopped normally at the unaccepted EULA gate. `eula=false` remained in place. This proves packaged initialization and server-side class safety, not a running dedicated world or external-player connection. First launch also emitted the normal missing server.properties diagnostic before creating defaults.

## Height codec

The official server bundle matched published SHA-1 `95495a7f485eedd84ce928cef5e223b757d2f764`. A standalone Java 21 probe bootstrapped the real dimension codec and tested modified copies of the bundled overworld JSON. All ten cases and constant assertions passed:

| Case | Result |
| --- | --- |
| Vanilla min_y -64, height 384 | Accepted |
| min_y -2032, height 4064 | Accepted |
| height 4080 | Rejected |
| min_y -2048 | Rejected |
| min_y 2016, height 16 | Accepted |
| min_y 2032, height 16 | Rejected |
| height 0 | Rejected |
| height 17 | Rejected |
| min_y 1 | Rejected |
| logical_height 17 with height 16 | Rejected |

The maximum unmodified dimension span is 4064, reaching Y -2032 through 2031 inclusive. The ordinary overworld is 384 blocks high, ending at Y 319. Reproduce the standalone diagnostic with `tools/Test-Height.ps1 -JavaHome <jdk21> -CachePath <cache>`; it downloads the official artifact and validates the published checksum. Raw results: `evidence/height-probe.txt`.

## Actual Minecraft client and disk persistence

`runClientGameTest` launched Minecraft 1.21.10 with Neptune's common/client entrypoints and an integrated server. The final suite passed. It created the selectable Neptune technical preset with seed 1313165396, then exercised:

- Actual world bounds -2032..2031; rejection immediately below/above the bounds.
- On-demand flat terrain layers: bedrock at -2032, surface grass at -1, air at 0.
- Glowstone at exactly -2032 and sea lantern at exactly 2031.
- WORLD_SURFACE heightmap value 2032 after placement and after reopening.
- Block-light level 15 at both emitters and propagation into the lower chamber.
- Client reception of both extreme block states through integrated-server networking, before and after reopening.
- Screenshots of the rendered upper marker and lower chamber after reload; images were visually inspected.
- Two no-gravity armor stands near opposite extremes, still present after ticks and disk reload.
- Water sources and scheduled horizontal flowing water in bounded basins near both extremes, before and after reload.
- A lower chest with an item, including retained block-entity inventory after reload.
- One-block structure-template placement at both extremes and retained placed blocks after reload.
- Vanilla Nether/End dimension bounds, the 250000-block border, persisted foundation metadata, and region-file existence.
- Actual world/server close followed by a fresh integrated-server instance opening the same disk save. This is not an in-memory NBT-only roundtrip.

The final diagnostic save contains 31 files totaling 4,136,741 bytes; region files total 4,128,768 bytes. See `evidence/test-world-storage.json`. This highly compressible flat test save does not estimate final terrain storage or whole-world cost.

During deliberate test setup/forced saving, Minecraft logged 2.677 seconds / 53 ticks behind in the final client run; earlier runs logged approximately 3.5–3.8 seconds. These are observed stalls, not acceptable-performance claims. There is no long gameplay, frame-time distribution, ordinary render-distance, survival, or remote dedicated-network benchmark yet.

Evidence: `evidence/packaged-smoke-and-client.txt`, `evidence/final-verification.txt`, `evidence/screenshots/`, and `evidence/foundation-world-metadata.json`. Terrain generation here means the flat diagnostic generator. Structure coverage means a tiny template, not all vanilla structures or their geographic placement. Entity coverage means armor stands, not all mobs or player physics.

## Java CPU/OpenCL correctness and timings

The actual Java backend compiled an OpenCL C 1.2 uint coordinate-hash kernel on the RDNA3 GPU. Every result matched Java unsigned-shift/overflow semantics. Inputs include positive/negative 32-bit values. Fixed seed: 1313165396. Both CPU and selected backend receive three warmups, followed by seven measured samples; medians are reported. Every selected output is checked in every warmup/sample.

Final run, 1,048,576 elements:

| Measurement | Median |
| --- | ---: |
| CPU host batch | 1.125500 ms |
| OpenCL host batch | 3.108000 ms |
| GPU upload event | 0.365960 ms |
| GPU kernel event | 0.015920 ms |
| GPU download event | 0.576040 ms |
| Peak explicitly allocated GPU buffers in this batch | 8,388,608 bytes (8 MiB) |

Host batch timing includes per-batch native buffer creation, copying and dispatch/readback; it excludes backend/context/program initialization and the subsequent correctness comparison. Event timings do not sum to complete host time. Allocated GPU buffer bytes exclude driver/context/compiler memory. Neither process peak RSS nor full GPU memory usage was measured.

The end-to-end GPU batch is slower than CPU for this simple hash. Kernel speed alone does not establish useful application acceleration. This result supports batching and persistent intermediate data for future, more computationally intensive workloads; it does not justify offloading every small task. No floating-point/erosion/noise or terrain density algorithm has been validated yet.

The earlier 65536-element Java run also matched every output (CPU 0.446600 ms vs OpenCL host 0.718100 ms), but used only selected-backend warmups and is retained as historical evidence in `evidence/neptune-build.txt`. Use the final equal-warmup run for the comparison above. Preliminary native smoke evidence is retained in `evidence/opencl-smoke.json` and `evidence/clinfo.txt`; the Java benchmark supersedes that host probe.

## Graceful unsupported configurations

Real standalone processes verified all three paths:

| Command task | Observed behavior |
| --- | --- |
| computeCpuBenchmark | CPU explicitly selected; OpenCL not loaded; correct results |
| computeInvalidDeviceBenchmark | Device 9999 rejected with found-device count; CPU selected; correct results |
| computeMissingRuntimeBenchmark | Deliberately nonexistent ICD library reported as unavailable; CPU selected; correct results |

The missing-runtime process emits LWJGL's expected library diagnostic; the process still completes successfully using CPU. Unit tests additionally inject a runtime device failure, verify cleanup, and verify whole-batch CPU retry. Real hardware loss was not induced.

Final build/compute/package evidence: `evidence/checkpoint-build-and-compute.txt`.

## Environment limitation

Two initial sandboxed Loom builds failed with ReadOnlyFileSystemException. An independent Java ZIP test reported writable=false/readOnly=true inside the sandbox, then writable=true/readOnly=false outside it. Automatically approved outside-sandbox builds succeeded using only local project outputs/caches. The failed build log is preserved. This is not a Minecraft version incompatibility.

## Primary sources

Packaging follow-up, December 4: `build productionServerSmoke --write-locks` succeeded with Fabric API included inside Neptune and no separate productionRuntimeMods API dependency. All seven unit tests passed again. The production Loader dependency tree shows Fabric API and its modules nested beneath Neptune, followed by the four LWJGL dependencies; Neptune initialized and the process stopped with eula=false. Evidence: `evidence/all-in-one-packaging.txt`. Both release filenames now contain the same all-in-one bytes; install only one. This follow-up checks packaging/initialization and does not repeat the world or performance benchmarks.

- [Fabric 1.21.9/1.21.10 development notes](https://www.fabricmc.net/2025/09/23/1219.html).
- [Exact-version Loader metadata](https://meta.fabricmc.net/v2/versions/loader/1.21.10) and [Yarn metadata](https://meta.fabricmc.net/v2/versions/yarn/1.21.10).
- [Fabric API versions](https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/maven-metadata.xml).
- [Mojang manifest](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json); exact server artifact URL/checksum captured in `evidence/compatibility.json`.
- [1.21.10 DimensionType API](https://maven.fabricmc.net/docs/yarn-1.21.10%2Bbuild.3/net/minecraft/world/dimension/DimensionType.html). Numeric bounds were established against the actual game artifact.
- [Fabric automated testing](https://docs.fabricmc.net/1.21.10/develop/automatic-testing); exact API/source artifacts were inspected locally for test integration.
- [Khronos OpenCL specification](https://registry.khronos.org/OpenCL/specs/unified/html/OpenCL_API.html) and [LWJGL guide](https://www.lwjgl.org/guide).

## Milestone 1 — geographic foundation and sea-level +48 amendment

The user authorized full V1 development and then amended the sea datum to +48. The centered range remains [-2032, 2032), height 4064, with highest buildable block 2031. Prior M0 results and sea-level-0 prototypes above are historical, not edited into new results. Superseded preview directories are archived under the task's work/geography-prototypes directory.

The new source builds as 0.2.0-development. Twenty-one unit tests pass with zero failures/errors: compute 6, configuration 3, geography 5, tiled storage 6, memory reservation 1. They cover signed/high-bit deterministic sampling, calibration/bounds, immutable plans, negative-coordinate shared halos, interpolation, common nodes across resolutions, disk reload, corruption failure, concurrent deduplication, eviction, initialization/storage limits, memory backpressure, geographic-dispatch fallback and the amended datum/range. Evidence: `evidence/milestone1/TEST-*.xml` and `evidence/milestone1-sea48-checkpoint.txt`.

The strict OpenCL geographic check compared **473200 int32 values**, all seven fields across four seeds and four grids, with zero mismatches. It also persisted a GPU tile, reopened it with CPU, generated an adjacent CPU tile, and compared every shared-edge field. That run measured aggregate CPU host work 401.709 ms, selected GPU host work 16.956 ms, and GPU kernel events 3.442 ms. These are aggregate observations for the tested geographic workload, not a warmed statistical gameplay benchmark or general speed guarantee.

The actual Minecraft client/integrated-server regression passed with the new diagnostic plateau at +48, unchanged -2032..2031 bounds, save/reopen, markers, lighting, entities, fluids, structure template, heightmap and metadata format 2 recording seaLevel 48. This is still a diagnostic flat world; geographic chunk integration remains upcoming.

The standalone distribution was extracted and run with **java -Xmx1G -jar**, without a Minecraft JAR, game launch or Gradle runtime. It contains the preview tool, Gson 2.11.0 and LWJGL 3.3.3 core/OpenCL/native libraries. Default seed 1313165396, full horizontal dimensions 250000 × 250000, 256-block coarse lattice, 128-cell tiles, sea level +48:

| Measurement | Actual result |
| --- | ---: |
| Global plan construction | 351.0522 ms |
| Coarse dataset initialization | 460.4253 ms |
| PNG/HTML/transect preview export | 917.977 ms |
| Geographic tiles generated | 64 |
| Sampled ocean fraction | 75.0855446% |
| Sampled absolute elevation range | -1716 to +1874 |
| Resident / peak cached payload | 29820672 bytes |
| Peak working-buffer reservation | 11575968 bytes |
| Geographic dataset files incl. metadata | 7294334 bytes |
| Peak explicit GPU buffers per dispatch | 468184 bytes |
| Aggregate GPU host dispatch work | 83.3012 ms |
| Aggregate GPU kernel events | 18.53932 ms |
| Aggregate upload/download events | 14.71595 ms |
| Post-run JVM heap used | 242512064 bytes |
| JVM maximum heap | 1073741824 bytes |

Those 64 tiles are geographic samples, not Minecraft chunks. Initialization does not pre-generate the approximately 244 million chunks. The current model is inexpensive; hydrology, erosion, glaciation and final terrain are not included in these times. Cached/working/buffer counts exclude object overhead and driver/context memory; the heap snapshot is not peak RSS or total system memory.

A separate CPU process reopened all 64 tiles without generating replacements. All nine exported PNG maps/cross-sections were byte-identical to the GPU-generated dataset's exports. CPU reload initialization was 237.5909 ms and export 972.7204 ms. Evidence: `evidence/milestone1-sea48-standalone.txt`, `evidence/milestone1-sea48-cpu-reload.txt`, and copied benchmark JSON under `evidence/milestone1/`.

An independent connected-component check of the exported elevation palette found **five major connected landmasses**, one two-pixel coastal fragment, and a horizontal ocean gap of approximately **105957 blocks between distinct landmasses**. This is a coarse-preview measurement for the default seed, not validation of all continent configurations or a shipping geography-quality claim. Evidence: `evidence/milestone1/atlas-connectivity.json`.

Before the +48 amendment, regional 64-block CPU sampling was also exercised with a 256 MiB JVM heap, 8 MiB cache and 16 MiB working budget: 16 new regional tiles, peak cache 7455168 bytes, peak working reservation 1929328 bytes, roughly 2166 ms preview/export. Its sea-level-0 preview is superseded; the regional API and bounded-memory paths remain tested. Backend/profile/platform limits remain in KNOWN_ISSUES.md.

## Milestone 2 — continental and tectonic relationships

The Java 21 build and 21 unit tests pass. `geographyQuality -PcomputeMode=opencl` uses actual GPU-sampled full-world fields at 512-block spacing, connected-component analysis, ocean-gap scans, independent boundary-motion classification and geometric proximity checks. No Minecraft chunks are generated by this benchmark.

| Seed | Ocean fraction | Major landmasses | Largest sampled intercontinental ocean gap | High-mountain samples | Strong volcanic samples | Misplaced mountain/volcanic samples |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1313165396 | 75.1389% | 5 | 105984 blocks | 6711 | 98837 | 0 / 0 |
| 0 | 75.1151% | 5 | 106496 blocks | 8571 | 92024 | 0 / 0 |
| -1 | 75.0879% | 5 | 95744 blocks | 6164 | 100008 | 0 / 0 |

Major landmasses contain over 99.96% of land samples in these initial continental fields. Boundary classes independently match nearest plate-pair motion and continental/oceanic membership at each segment midpoint. High mountains (>1000 blocks above the +48 sea datum) lie within 20 km of convergence segments; volcanic influence >500/1000 lies within 12 km of subduction/divergence segments. Those tolerances include the model's continuous coordinate deformation and influence width. Seed -1 does not contain a continental-divergence segment; feature counts vary by seed.

These are tested framework relationships, not validation of final mountain morphology, realistic erosion, detailed ocean depth distribution, island chains or game performance. Those remain their specified milestones. The coarse maps were visually inspected, including the earlier junction-artifact correction. Evidence and per-type segment counts are retained in `evidence/milestone2-quality.txt`.

## Milestone 3 — ocean and volcanic geographic datasets

Java 21 build, 23 unit tests and strict OpenCL correctness passed. All **1014000 int32 values** across four seeds/four grids match CPU exactly, including all fifteen fields and CPU reload/adjacent-edge switching. Aggregate observed CPU host work was 929.251 ms, GPU host work 28.693 ms and GPU kernel events 13.536 ms. These observations are not a statistical gameplay speed claim. Evidence: evidence/milestone3-ocean-verification-fixed.txt; unit XML under evidence/milestone3. The first lake test failed and led to the retained local-water precedence correction; the failed log is also retained.

| Seed | Ocean % | Depth bands 0–50 / 50–200 / 200–400 / 400–800 / 800–1400 / >1400 (%) | Max depth | Long trench components | Longest deep span |
| --- | ---: | --- | ---: | ---: | ---: |
| 1313165396 | 74.0450 | 20.257 / 36.429 / 29.228 / 9.128 / 3.977 / 0.981 | 1950 | 10 | 86784 blocks |
| 0 | 74.1340 | 20.030 / 35.769 / 29.780 / 9.633 / 3.850 / 0.937 | 1950 | 8 | 51456 blocks |
| -1 | 73.8097 | 20.268 / 35.709 / 30.409 / 8.815 / 3.841 / 0.958 | 1950 | 10 | 74752 blocks |

All >1400-depth samples have convergent influence >=650/1000. Long components contain 6304/6930, 5816/6632 and 6423/6749 of those samples respectively. The gate requires >=60%, allowing coarse-grid breaks and junction fragments. Volcanic cones total 111/83/122; each seed has 60 canyon segments. Above-ocean crater-lake samples total 97/54/101. Tests check hotspot age trends and outer foundation continuity; three volcanic source kinds occur in the default seed.

An extracted standalone tool generated a fresh default-world ocean atlas under java -Xmx1G: plan 457.8263 ms, 64 geographic tiles initialized in 754.3951 ms, 17 PNGs/HTML/transects exported in 1553.9323 ms. Cache 63901440 B, peak working reservation 24356256 B, files 13132110 B, peak explicit device buffers 1006648 B. Aggregate kernel 74.26468 ms, transfers 16.345 ms, post-run JVM heap 326180720 B. Sampled absolute elevations -1898..1874, ocean 74.0245%. A separate CPU process loaded all 64 tiles, generated zero, and exported all **17 PNGs byte-identically**. These figures exclude later climate, drainage, erosion, glaciation and Minecraft chunks. Managed metrics exclude total driver/process memory. Global elevation/depth/region maps were visually inspected; geometric broad boundaries remain a documented refinement concern.

## Milestone 4 — intermediate climate/drainage checkpoint (not complete)

Final geographic algorithm 6 / landscape format 1: Java 21 build and **33 unit tests pass, zero failures/errors**. New tests exercise windward rain/rain shadows, gradual latitude transition, row batching and request immutability, climate fallback, a closed basin with known spill height, steepest-slope routing, runoff conservation, thermal material conservation, landscape persistence/corruption/mismatched seed/spacing, exploration order and budget refusal. A shoreline coordinate regression caught residual interpolation steps after the first precision change; finer coastal-noise interpolation fixed it without weakening the assertion. Failed intermediate logs remain recorded. Final evidence: evidence/milestone4-precision-regression.txt and evidence/milestone4/TEST-*.xml.

Strict actual-RDNA3 comparisons pass: **1014000 geographic values**, zero mismatches (CPU host 968.928 ms, GPU host 33.020 ms, kernel 13.767 ms), and **524288 climate values**, zero mismatches (CPU 59.959 ms, GPU host 30.209 ms, kernel 13.863 ms). These aggregate workload observations include no warmed statistical confidence interval and establish no Minecraft FPS/TPS guarantee. Ocean and continental quality gates also pass again after the terrain revision.

| Seed | Global cells | Max sampled height above +48 | Rain-weighted runoff / outlet sum | Lake cells | River cells |
| --- | ---: | ---: | --- | ---: | ---: |
| 1313165396 | 956484 | 1899 | 1105609 / 1105609 | 11648 | 24798 |
| 0 | 956484 | 1950 | 1036575 / 1036575 | 12529 | 29134 |
| -1 | 956484 | 1950 | 1239833 / 1239833 | 10785 | 29155 |

Every receiver is adjacent; all drainage graphs are acyclic; spill/water surfaces never rise downstream; accumulation never decreases downstream. Rainfall-weighted counts are model units (max(1, annual precipitation /100) per land lattice cell), not measured cubic metres of water. Lake and river cells can overlap; their counts do not represent entity/chunk counts or exact block area.

Default-seed GPU pipeline and disk publication took 2647.0442 ms; 14 PNG layers/details, HTML and cross-section CSV export took 1322.8271 ms. Managed landscape payload is 38259360 B, conservative working estimate 139207168 B, compressed snapshot 4809193 B, peak explicit device buffers 1885948 B. The generation run measured 83.7668 ms geographic host work, 72.5795 ms climate host work, 337.1231 ms drainage/erosion work, 94.90036 ms aggregate GPU kernel events and 9.10728 ms transfer events. Post-run heap was 463930472 B under -Xmx1G. Initialization includes backend startup and gzip output; these quantities are not interchangeable with kernel time. They exclude Minecraft chunks, driver/process peak RSS and final regional/glacial/content work.

Detailed exports include 8-block river/lake and 16-block mountain sampling. Maximum sampled adjacent differences are 10/22/56 blocks at those respective spacings; these are local measurements, not a universal slope/seam guarantee. The first detailed lake map revealed coastal terracing caused by integer quantization. Continental distance now has 64-fold precision and coastal-noise interpolation uses 16-bit fractions on both backends. Maps were inspected before and after correction. Fine lake containment, regional erosion, mountain morphology and Minecraft fluids remain open M4/M6 work. No fresh Minecraft gameplay smoke was claimed for these standalone changes.

The current algorithm 6 snapshot was reopened in the extracted Java-only tool on CPU under -Xmx1G. Reload took 271.5693 ms and export 13237.3457 ms. All **14 PNGs match the GPU-generated exports byte-for-byte**, including sampled detailed terrain. These CPU exports resample exact base terrain for over a million detailed/global preview points; the measured export time is not a chunk throughput benchmark. Evidence: evidence/milestone4-final-standalone-cpu.txt and evidence/milestone4/export-parity.txt.

## Milestone 4 final checkpoint — regional erosion and curved geography

Geographic algorithm 7, landscape format 2 and regional format 2 pass the geographic M4 acceptance gates on the tested Windows/RDNA3 host. Final Java 21 build succeeds with **41 unit tests, zero failures/errors**. The new coverage includes actual nonzero regional erosion, negative-coordinate shared edges and every block interpolation position along them, independent exploration order, cache eviction/reload, corruption/setting mismatch failures, retained lake fill datum, profile bounds, curve junctions/water monotonicity and inverse curved-boundary coordinates. Evidence: evidence/milestone4-final-bounds-build.txt and evidence/milestone4-final/TEST-*.xml.

Strict OpenCL geographic comparison passes **1014000 values** (CPU host 1038.726 ms, selected host 29.447 ms, kernel events 13.941 ms). Climate passes **524288 values** (58.480 / 26.735 / 13.849 ms respectively). Resident-buffer thermal erosion passes **150156 values** across three seeds and 1/2/8/17 passes, with exact material conservation. A later final run recorded CPU 53.843 ms, GPU host 20.082 ms, kernel 1.834 ms, transfer 0.415 ms and peak explicit device buffers 200208 B. These aggregate observations are not statistical speed or gameplay guarantees. Source logs retain their own exact run values.

| Seed | Highest sampled blocks above +48 | Longest connected terrain above sea +900 | Mountain components spanning >=20km | Runoff / outlet sum |
| --- | ---: | ---: | ---: | --- |
| 1313165396 | 1886 | 69120 blocks | 5 | 1105799 / 1105799 |
| 0 | 1950 | 65024 blocks | 6 | 1039498 / 1039498 |
| -1 | 1950 | 49920 blocks | 4 | 1239319 / 1239319 |

Three full 956484-cell drainage graphs pass acyclicity, adjacency, downstream spill/water/accumulation monotonicity and runoff conservation. Ocean/continental gates also pass after curve changes. Per seed, regional quality compares 50700 persisted values and 975 shared GPU/GPU or GPU/new-CPU edge values around peaks, lakes and rivers. Actual changed vertices occur in every seed. Exact shared-edge interpolation is additionally tested at each block along unit-test tile borders. Evidence: evidence/milestone4-acceptance.txt, milestone4-curved-framework.txt, milestone4-curved-rivers.txt and milestone4-final-checkpoint.txt.

The default standalone atlas generated the global snapshot in 2376.1448 ms and exported terrain, climate/drainage, three detailed regions, three erosion maps, CSVs and HTML in 2397.4618 ms. Global payload is 38259360 B; its conservative working estimate is 139207168 B; snapshot size is 4814782 B. The three fine regions generated **131 regional tiles**, with resident payload 2213900 B, peak working reservation 1898692 B, disk footprint 26960 B and peak explicit device buffers 596248 B. Regional aggregate host/kernel/transfer measurements are 316.0896 / 113.32088 / 27.67564 ms. Regional passes keep intermediate buffers on-device, with one upload/readback per erosion request.

The extracted Java-only CPU tool reopened the global snapshot and all 131 regional tiles, generated zero replacements, and exported all **17 PNGs byte-identically**. CPU reload took 269.3896 ms and export 14790.6883 ms. Post-run heap was 69824744 B under -Xmx1G; it is not peak process/system RSS. The GPU run post-export heap was 345946512 B. Detailed/global preview work is not a chunk-throughput benchmark. Evidence: evidence/milestone4-final-tools-cpu.txt and evidence/milestone4-final/export-parity.txt.

Maps were inspected. Rounded river junctions replaced the conspicuous D8 right-angle corners, and curved boundary-space placement keeps arcs with their trenches. Retaining a dry bank's lake datum corrected erosion-induced missing water; the regression remains. The final detailed lake still shows 20 dry-neighbor edges with at most a 3-block sampled drop at 8-block spacing, and the mountain detail shows 24 with at most 7 blocks at 16-block spacing. These are diagnostics, not a proof of sealed block-level lakes. Natural Minecraft fluid updates and their performance remain mandatory M6/M9 tests. The 488-block overview's shoreline differences are too coarse to interpret as adjacent-block leaks.

M4 completion covers coherent geographic ridges/valleys, globally consistent drainage, local refinement and exact regional tile boundaries. It does not claim geographic Minecraft chunk integration, glaciers, content, actual final-world fluids or gameplay performance. Those requirements remain in their specified milestones.

## Milestone 5 — building-block and deep-snow intermediate checkpoint

M5 is in progress; glaciers, glacial erosion/crevasses, geological formation sampling and natural placement remain unfinished. This checkpoint adds **53 actual registered blocks/items**: selected limestone, marble, shale and slate variants; gneiss, schist, quartzite, travertine and scoria; deep snow, black volcanic sand and volcanic ash. There are no new ores or tools. All variants have generated blockstates/models/item definitions, original 16x16 textures, English names, loot, mining/shape tags and appropriate recipes. Natural geological stones join vanilla stone-tool/crafting material tags for survival accessibility.

The Java 21 build passes **43 independent unit tests** with zero failures/errors. Two new tests check all selected blocks' asset/model/texture/loot/translation/recipe/advancement references and powder/deep-snow brightness/pattern distinction. The portable Java source generator uses the same content catalog as registration, produces 32 original Neptune texture images plus a separate original powder-snow override, and does not require image services, Python or paid tools. Build/tool logs are evidence/milestone5-block-assets-build.txt and milestone5-assets-generation.txt; XML snapshots are under evidence/milestone5-blocks.

An actual Minecraft 1.21.10 client/integrated-server run passed with all **53 block IDs/items, mining tags, loaded loot tables and 84 crafting/stonecutting/smelting recipes**. Ordinary wooden pickaxe suitability was checked for geological blocks. The diagnostic world displayed all block models/textures; its screenshot was visually inspected, with no missing-texture/model pattern. Every placed catalog block survived saving and disk reopen. The existing full-height markers, network synchronization, lighting, fluids, structures, inventory and vanilla Nether/End regression also passed again. Evidence: evidence/milestone5-block-client-smoke.txt and evidence/milestone5-blocks/building-palette.png.

Deep snow has full-block collision. An actual engine movement-method probe on a LivingEntity returned the same 0.4 multiplier as vanilla soul sand when bare or wearing iron boots, and 1.0 with leather boots. A spawned probe remained at its solid top and had zero frozen ticks, including after reload. The narrow redirect changes only deep-snow block multipliers; ordinary powder-snow/bucket/freezing logic is untouched. Powder-snow natural rarity/crevasse distribution is not implemented yet.

The remapped all-in-one JAR also initialized all 53 blocks through the production Fabric server launcher with Fabric API/LWJGL nested beneath Neptune and no separate production API JAR. It intentionally stopped with eula=false; no live dedicated world or legal acceptance is claimed. Evidence: evidence/milestone5-block-production-smoke.txt.

This is a diagnostic flat world, not the geographic Minecraft generator. Client view distance 2 / simulation distance 5 remain the test settings. A **2948 ms / 58-tick stall** occurred during deliberate setup/forced saving. The build/client task took 1m11s and the production initialization smoke 22s; these durations are not gameplay benchmarks. No 20 TPS/60 FPS claim is made. Remaining rendering/gameplay, natural placement, ore/cave/survival, glacial and final performance gates remain active.

A final asset-generation/build regression restored and now protects the existing human-readable technical-preset translation, which the first whole-file generator had replaced. The latest source passes all 43 tests after regeneration; evidence/milestone5-block-checkpoint.txt. This localization correction does not repeat or broaden the earlier actual-world physics claims.

## Milestone 5 — geological sampler intermediate checkpoint

The Java 21 build passes **47 unit tests**, zero failures/errors. New geological tests exercise thick sedimentary beds across negative Y, material/metamorphic relationships, bounded volcanic depth and real wet/dry spring conditions, full-height chunk-volume bounds and immutable inputs, valid block roster IDs and graceful CPU retry of the actual operation. These checks do not replace future Minecraft natural-generation tests. Final build, strict GPU gate and tool packaging took **37 seconds**; evidence/milestone5-geology-final.txt records the run.

The strict four-seed test compared **4710656 material IDs** between CPU and the actual **OpenCL gfx1101** device with **zero mismatches**. It includes complete 16×16×4064 absolute volumes and heterogeneous surface-relative volumes, with negative/high-bit seeds and varied plate, climate, water, mountain and volcanic contexts. Aggregate CPU host time was **113.949 ms**, selected OpenCL host time **21.548 ms**, device kernel time **0.633 ms**, upload/readback time **3.236 ms**. Both backends prepare immutable column context on CPU; selected host time includes that work. This single run is correctness/profiling evidence, not a statistically stable speedup claim or chunk-throughput result.

The actual-world geological preview reused the seed-1313165396 algorithm-7/landscape-2 snapshot at sea level +48. It exported two 512×512 sparse world maps and three 1024×508 sections (16-block horizontal and 8-block vertical sampling), with local regional refinement on sections. It compared **2084864 actual material IDs** to CPU; all matched. Each section was also recomputed in reversed 16-column batches, comparing **1560576 further values** exactly. Geological output was inspected: finite volcanic cover replaced an initially whole-crust basalt column, folds were rounded, and the sedimentary selection was corrected to exclude volcanic sites. These corrections remain covered by subsequent exact checks.

The final OpenCL export took **2323.1495 ms total**, including snapshot reopen, sampling, reference comparison, reverse-order checks and file output. Selected sampling host time across verified main batches was **734.6371 ms**, aggregate geography/geology kernel time **34.86348 ms**, transfers **10.88461 ms**, peak explicit device buffers **2129920 B**. CPU reference material classification alone took **84.7796 ms**; it excludes geographic sampling, regional refinement and export, so must not be compared directly to the selected sampling host total. Post-run Java heap was **130062664 B**, not total process/driver peak memory.

The extracted Java-only tools then independently reopened the same landscape, generated their own CPU regional data and exported all **five PNGs and three compressed raw section snapshots byte-identically**. CPU total was **11443.083 ms**, selected sampling host **10453.9216 ms**, post-run heap **130781392 B** under -Xmx1G. Evidence: evidence/milestone5-geology-standalone-cpu.txt, milestone5-geology-export-parity.txt and milestone5-geology/benchmark-opencl.json / benchmark-cpu.json. Section snapshots record raw context and material IDs; they do not represent a Minecraft world save. M5 remains in progress, and Minecraft geology/cave/ore/survival integration and release TPS/FPS remain unverified.

The final budget-regression build also passes all 47 tests and the actual remapped production Fabric initialization smoke, loading all 53 blocks and bundled dependencies before deliberately stopping at the unaccepted EULA gate. This took **36 seconds** including build/package work; evidence/milestone5-geology-checkpoint.txt. No dedicated world was opened. Geological volume requests now reject an over-budget direct call before cloning its context, in addition to the sampler's earlier allocation guard.

## Milestone 5 — initial glacial mass-routing component

Build and **51 total unit tests** pass. New tests verify cold accumulation feeding a warm ablation tongue, marine calving and closed-cirque retention, exact flux equality under an independent descending-elevation processing order, strictly downhill adjacent receivers, warm/dry exclusion, immutable outputs after input mutation and allocation rejection. The three-world diagnostic/build task took **43 seconds**. Evidence: evidence/milestone5-ice-flow-initial.txt and milestone5-ice-flow/.

Each actual landscape contains **956484 coarse cells**. Six network fields repeated exactly at every cell in all three worlds: **17216712 values**, zero mismatches. Source-free ice tongues occur in every seed. Each receiver descends the real terrain. Whole-world model mass balances are exact:

| Seed | Snowfall mass | Melted | Calved at sea | Retained in closed basins | Icy cells | Source-free tongue cells | CPU network time |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1313165396 | 12786646 | 300393 | 6090848 | 6395405 | 48020 | 4336 | 81.1607 ms |
| 0 | 7611986 | 262201 | 3872446 | 3477339 | 34977 | 5424 | 26.1122 ms |
| -1 | 5363911 | 100638 | 2822240 | 2441033 | 24818 | 4039 | 41.0350 ms |

Units are model mass, not tonnes or annual precipitation measurements. Maximum suggested thickness is 192 blocks; the conservative per-network working estimate is **93295936 B**. Upstream geographic/climate data was generated with OpenCL gfx1101; **ice graph routing itself is CPU work**. No glacier-kernel speed or complete ice terrain claim is made. Coverage/flow maps were inspected: their coarse D8 cells require continuous curved geometry and fine shaping in the next M5 work. Closed-basin retention is explicit and substantial; pressure-driven overflow is not modeled in this initial pass. Actual ice placement, sealed lakes, glacial erosion and gameplay performance remain unverified.

## Milestone 5 — curved glacial terrain and persistence intermediate checkpoint

The current Java 21 build passes **58 unit tests**, zero failures/errors. New tests exercise parabolic valley cross-sections, curved flow vectors, row-batch equality, smooth accumulation-cover output, unchanged empty regions, immutable inputs, profile/budget bounds and correct CPU retry for an unsupported glacier kernel. Store tests verify field/curve reload, seed rejection, truncated gzip rejection, unknown-version rejection and semantically invalid geometry rejection even with valid compression/CRC. This is standalone model verification; no Minecraft natural-generation claim is made.

Current versions are **glacial geometry 3**, **terrain/reference 2**, **flow 1**, with geographic algorithm 7 and landscape 2. Initial render inspection caught repeated scallops caused by overlapping coarse caps. Smooth accumulation cover, narrower valley paths and shared coordinate displacement replaced that approach; the final ablation-valley maps were inspected. Large-scale paths still inherit the coarse graph, and actual Minecraft appearance remains a required later check. Earlier prototype logs/maps are retained under their original names and are not relabeled as final results.

The final strict OpenCL gfx1101 comparison passes **1597536 fields**, zero mismatches, across four seeds and three coordinate regions including approximately ±30 million. It exercises intersecting/curved/tapered paths, a degenerate cap and variable background cover. Aggregate CPU host was **92.106 ms**, selected OpenCL host **14.025 ms**, kernel **0.495 ms**, transfer **3.657 ms**, peak explicit glacier device buffers **865620 B**. These are one correctness run's timings, not a statistically stable speedup or chunk-throughput claim. The build, packaged tools, strict GPU gate and remapped production Fabric initialization smoke took **36 seconds**; the smoke loaded all 53 blocks/dependencies and deliberately stopped at eula=false. Evidence: evidence/milestone5-glacial-final-checkpoint.txt.

The refined 8 km / 512×512 actual-world region and a 1024-column full-height section compare **2105344 output fields** with CPU, all equal. Six single rows recomputed at different batch extents compare **24576** further fields exactly. The region contains **87990 icy pixels** and **136779 eroded pixels**; maximum sampled erosion is **135 blocks**, maximum ice thickness **211 blocks**, within explicit 256/384 limits. The immutable global geometry payload is **30607488 B**, compressed to **4143631 B** in the primary snapshot. Fine terrain generated 89 regional tiles, with 1504100 B resident payload, 1898692 B peak working reservation and 596248 B peak explicit regional device buffers.

Primary OpenCL initialization/snapshot creation took **2640.4774 ms**, total preview/reference/seam/export work **4748.5839 ms**. Across verified main batches, glacial CPU reference classification took **357.1077 ms**, selected glacial host **32.9571 ms**, kernel **6.03156 ms**, transfer **5.98301 ms**, peak glacier buffers **481088 B**. Total geographic/regional/glacial sampling host was **1476.9959 ms**, which must not be compared directly to the glacial-only reference time. Post-run heap was **366640800 B**, not peak RSS. Evidence: evidence/milestone5-glacial-valleys-v3.txt and milestone5-glacial/benchmark-opencl.json.

The extracted Java-only tool then reopened the full glacier snapshot on CPU and independently regenerated the detailed regional data. **All five PNGs and the raw section CSV match byte-for-byte**. CPU snapshot reload took **1021.9713 ms**; total export/check work **15501.4199 ms**; total sampling host **13802.5366 ms**; post-run heap **341052872 B** under -Xmx1G. Evidence: milestone5-glacial-standalone-cpu.txt, milestone5-glacial-export-parity.txt and milestone5-glacial/benchmark-cpu.json. Snapshot compressed byte counts can differ between independently initialized runs because their retained diagnostic timing metadata differs; terrain fields, rather than diagnostic timestamps, are the persistence equality gate.

Three complete world snapshots also pass explicit reload and regional checks:

| Seed | Persisted fields compared | Non-ascending icy graph edges | CPU/GPU regional fields | Reversed shared-batch fields | Sampled ice / eroded pixels | Snapshot bytes |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1313165396 | 7651872 | 47445 | 33800 | 34848 | 1019 / 2027 | 4143621 |
| 0 | 7651872 | 34540 | 33800 | 34848 | 2331 / 3137 | 4055771 |
| -1 | 7651872 | 24470 | 33800 | 34848 | 2295 / 3603 | 4002417 |

Totals: **22955616 persisted fields**, **106455 non-ascending icy edges**, **101400 CPU/GPU fields**, **104544 reversed shared-batch fields**, zero mismatches. The three-world build/quality run took **37 seconds**. Evidence: evidence/milestone5-glacial-quality.txt and milestone5-glacial/quality-three-worlds.json. Graph-edge monotonicity is at the coarse nodes; it does not prove physical flow over every blended ice-cover block. Pressure overflow, crevasses/seracs/icefalls, moraines/lake/fjord refinement, natural snow/material placement and actual Minecraft integration remain unfinished. M5 is still in progress, and no 20 TPS/60 FPS or final-world fluid claim is made.

## First geographic Minecraft development checkpoint — M5/M6 remain open

Normal new worlds now use the actual registered Neptune generator and geographic biome source. This early integration was prioritized to obtain a usable Minecraft world and engine feedback while remaining M5 surface features stay open. It does not waive any M5/M6 or V1 acceptance criterion.

The final Java 21 build passes **63 independent unit tests**, zero failures/errors, in **30 seconds**. Four new tests cover configurable 80/15/5 crevasse classes over 100000 stable feature IDs, connected transverse fractures, partial/full powder bridges, longitudinal icefall fractures, sheltered deep snow, ridge exclusion and moraine columns. Those surface rules are **not yet applied to chunks**. A fifth test proves non-compute threads cannot dispatch GPU operations and that device ownership is cleaned up. ThreadBoundBackend uses CPU point work outside owned compute workers; chunk/global GPU work stays on owned threads. Evidence: evidence/milestone6-distribution-build.txt and milestone6-first-world/ test XML files.

The final actual Minecraft 1.21.10 client/integrated-server run passes both the existing extreme-height/content regression and the new **Normal-world geographic test**, including closing and reopening the world. It took **2 minutes** with view distance **3**, simulation distance **5**, a 4 GiB client-process heap, and actual OpenCL gfx1101 computation. The geographic runtime initialized in **3898.5401 ms** and reopened its datasets in **1040.6248 ms**. This timing excludes later Minecraft spawn/chunk/light preparation and is not world-load or chunk-throughput latency. Evidence: evidence/milestone6-distribution-client.txt.

Observed geographic results for seed **1313165396**:

| Check | Actual result |
| --- | --- |
| Normal world preset | Registered NeptuneChunkGenerator / NeptuneBiomeSource, actual seed bound |
| Vertical/sea profile | Min -2032, height 4064, sea +48 |
| Validated land spawn | X 17080, Y 65, Z 20152; real forest/ground, bottom bedrock |
| Mountain sample | X 3256, Z 86456; final WORLD_SURFACE heightmap **1941**, stable after reload |
| Deep ocean sample | X 107448, Z 84664; water block Y +48; OCEAN_FLOOR heightmap **-1901** (solid bed at -1902), stable after reload |
| Player block | Gold marker placed in world and retained across disk reopen |
| Other dimensions | Nether and End retain vanilla generator types |
| Save sample | **23303497 B**, 253 files; Neptune geographic datasets/settings **8987552 B** |

The nine chunks around spawn were sampled at local depths 5–400, before placing the persistence marker. They contained **599 coal**, **1429 iron**, **225 copper**, **100 gold**, **232 redstone**, **56 lapis** and **122 diamond ore blocks**, including native deepslate variants where applicable; emeralds are gated to rough mountain terrain and were absent from this forest sample. The run found **59 log-topped columns**, **1518 cave-air blocks**, and zero water blocks in this underground sample. These are actual availability counts, not final relative-rarity statistics. Larger multi-seed samples, cave forms and survival progression remain required. Earlier same-seed smokes counted 81 tree columns, so strict whole-chunk/vegetation determinism remains an open investigation rather than a passing claim.

Actual screenshots of forest spawn, glacier/alpine terrain and ocean were captured and inspected. An initial high camera was outside the small test render radius; the final capture waits for the real chunk and moves near the measured surface. The first full-height fluid fixture also proved sensitive to vanilla altitude freezing. Exact Biome bytecode confirmed the block-light freezing condition; the fixture now has a glowstone wall to isolate scheduled water flow from freezing. Game freeze mechanics were not changed. A separate earlier run failed in the Fabric test harness network synchronizer; retained logs distinguish this from the final passing run. The final mountain support check caught and fixed an invalid snow-layer-on-packed-ice arrangement by using regular full snow blocks there. Full snow/glacier surface feature placement remains unfinished.

The final run still logged a **2820 ms / 56-tick** diagnostic setup/save stall and a **2025 ms / 40-tick** geographic teleport/chunk-setup stall. Previous successful geographic runs logged up to **3088 ms**. This is a development terrain build, with no ordinary exploration TPS/FPS distribution, aggregate process memory proof or release-performance claim. Full natural fluid/structure behavior, remote dedicated-world networking, Linux and long-distance exploration remain unverified.

The remapped packaged mod then initialized successfully with its **five outer nested dependency JARs** through the production Fabric server launcher in **17 seconds**, stopping intentionally at eula=false. No live dedicated world or legal acceptance is claimed. Distribution inspection verifies exact Minecraft `=1.21.10`, the geographic Normal preset, nested Fabric API/LWJGL/native dependencies and exclusion of the test mod. The first drop-in development artifact is releases/neptune-0.2.0-development-all-in-one.jar, SHA-256 **35427619b7c09564ca3ce106d2661c74e52b3a49f9d6e0e6b7681da109059421**. Evidence: milestone6-distribution-production.txt and milestone6-first-world/distribution-inspection.txt. This is an early playable terrain checkpoint; full V1 and its later content/release gates remain active.

## December 5, 2026 — user crash diagnosis and memory recovery

Actual launcher crash: Java heap space exhaustion, maximum heap 2048 MiB, render distance 32 / simulation distance 12. Active Fabric profile JVM arguments were blank; 24 GiB arguments were on other vanilla profiles. Installed original JAR SHA-256 matched the first terrain release. User seed -8707637396444917108, teleport 3256 / 1953 / 86444; generation profile 4064 high, sea +48, chunk version 1. These are selected diagnostics, not a performance estimate.

| Check | Actual result / retained evidence |
| --- | --- |
| Java 21 build and unit suite | PASS, 65 tests, zero failures/errors; memory-recovery-build.txt and final regression |
| 2 GiB / requested 32/12 / same seed and teleport | PASS; announced 6/5, server view 6, four samples over 120 seconds, save and preference restoration; memory-recovery-2g-client.txt, 3m28s overall |
| Initial 2 GiB samples | Used heap 1581, 1743, 1509, 1673 MiB; committed/max 2048 MiB; sampled Java heap, not peak or process RSS |
| Existing user-world copy | PASS; TestWorld1 reopened, seed and chunk version 1 retained, 30-second hold, save and preference restoration; memory-recovery-existing-save.txt, 2m14s overall |
| Normal regression and packaged dependency smoke | PASS after preflight packet correction; diagnostic extreme blocks save/reopen, normal geographic resources/mountain/ocean/save/reopen, production server initialization with nested dependencies; memory-recovery-regression-network-fix.txt, 2m23s overall |
| Earlier full regression | FAILED with Fabric packet synchronization watchdog during rapid diagnostic-world reopen; memory-recovery-final-regression.txt retained. Corrected by avoiding preflight settings packets through the previous connection; normal regression then passed |
| Original save preservation | Original launcher TestWorld1/level.dat SHA-256 remained 05f23ce69a3a603fe2d4a3dcfd7edff42db5862e7bf10d01340f4e100403235b after copy/tests |

The crash snapshot was copied to the workspace only after checking the source world was unlocked. Original launcher world, installed mod, options and launcher profiles were read only. Test fixture replacement is restricted to generated GameTest directories and workspace sources. No player save is included in Git or the release.

The final post-packet-fix 2 GiB repeat is recorded separately in memory-recovery-final-2g.txt. Larger-heap tiers are conservative heuristics, not measured performance claims. The tests do not establish long exploration stability, total system memory budget, 20 TPS or 60 FPS. Full V1 acceptance remains open.

Final post-packet-fix repeat: PASS in 3m22s, actual max heap 2048 MiB, render 6 / simulation 5, 120-second distant teleport hold, successful save/disconnect and restored 32/12 preferences. Evidence: memory-recovery-final-2g.txt. Final distributable: releases/memory-fix/neptune-0.2.0-development-all-in-one.jar, 4108256 bytes, SHA-256 129aa8165038290ea8d994876aaa8cec0a1d6b6e5c2f1cc39e39c2d63fb80a7b. ZIP inspection confirms exact Minecraft =1.21.10, five nested dependency JARs, Normal preset and no test-mod class.

## December 5 — natural glacier/snow integration, chunk version 2

Java 21 build passes 67 unit tests (zero failures/errors). Restored fixed-radius surface probe tests supplement the existing fracture/cover/snow logic tests. Initial summit-only search found open fractures and powder bridges but no deep snow and failed its acceptance assertion (milestone5-natural-surfaces-first.txt, 2m10s). The expanded search included gentler cold alpine terrain; actual generated blocks, stored-versus-sampled heightmaps and close/reopen checks all passed (milestone5-natural-surfaces-expanded.txt, 2m14s).

| Naturally discovered fixture, seed 1313165396 | Actual block/geometry |
| --- | --- |
| Regular snow, 3160 / 1888 / 86360 | Vanilla snow block on glacier head 1887 |
| Open crevasse, 3228 / 1785 / 86132 | Blue ice floor, air above, original ice surface 1805: 20-block fracture |
| Bridge, 3240 / 1835 / 86224 | Vanilla powder snow over air, fracture floor 1817; partial-cover feature |
| Deep snow, 4528 / 865 / -81640 | Natural Neptune deep-snow deposit in cold alpine terrain |
| Moraine, 8984 / 491 / -73196 | Natural gravel rim next to glacier ice |

The tests never place these surface features. Fixed fixtures replace the expensive discovery scan in subsequent regressions. The discovery run queried roughly 89,000 surface points on the server test callback, so its stalls are artificial test-search cost and are not ordinary gameplay performance measurements. Runtime point/column caches remain bounded. The same pass checks spawn resources, full-height terrain, exceptional mountain, deep ocean and player-block persistence.

A subsequent screenshot/packaging regression failed before geographic tests with Fabric's 10-second network synchronization watchdog on reopening the diagnostic flat world (milestone5-natural-surfaces-final.txt). This recurrence means the earlier preflight change did not establish elimination of the intermittent harness failure. Network synchronization remains enabled. A follow-up tests ten client cleanup ticks between save close and reopen; its evidence is separate. Do not present a green individual run as proof that all reconnect races are resolved.

The fixed-fixture run with ten client cleanup ticks passed in 2m33s: all five natural surface sites, exact sampled/stored heightmaps, close/reopen, full geographic resource/mountain/ocean checks and nested-dependency production entrypoint. Production smoke stopped at the unaccepted EULA; no dedicated world was run. Source/runtime target remains Minecraft 1.21.10 / Java 21 / Fabric 0.20.1. Evidence: milestone5-natural-surfaces-reopen.txt; close-up PNGs and 67-test XML reports under evidence/milestone5-natural-surfaces/. Visual inspection shows open ice channels and visibly brighter patterned powder cover; broader glacier-scale aesthetics remain under review. Current peak heightmap at the recorded mountain is 1940; trench floor remains -1901. These are new chunk-version-2 measurements, not relabeled version-1 results.

The version-2 2 GiB regression also passed in 3m22s (milestone5-natural-surfaces-2g.txt): actual max heap 2048 MiB, same user seed and teleport, 120-second hold, complete save, original 32/12 preferences restored. Initial render 6 / simulation 5 was reduced under sustained heap pressure to render 4 and then 3; simulation stayed 5. This demonstrates pressure recovery, not stable six-chunk performance or acceptable ordinary-distance gameplay. The 2 GiB heap is tight and broader memory optimization remains open.

The 0.2.1-development all-in-one artifact is 4113281 bytes, SHA-256 b40b7472d85053ada2466aa0fded2ce8f46e84c22c9b522ec1bf41db393b1337. ZIP inspection confirms Minecraft =1.21.10, five nested dependency JARs, the Normal preset and excluded test classes. It requires new chunk-version-2 worlds. The compatible 0.2.0-memory-fix artifact remains available separately. No installed mods, launcher profiles or original user saves were modified.

Version-2 2 GiB sampled used-heap values were 1802, 1631, 1766 and 1509 MiB; committed/max were 2048 MiB. These are four Java heap samples, not process RSS, peak memory or a guarantee against later exhaustion.

## December 5 — M6 bounded vertical assembly and failing order acceptance

Version 0.2.2-development keeps Minecraft 1.21.10, chunk algorithm 2, sea +48 and all 4064 dimension layers. It omits geological classifications above the highest bed and skips empty upper sections. The extended reference-volume unit check verifies that every retained classification equals its full-height prefix and every omitted classification is air. The complete unit suite remains 67 tests, zero failures/errors; retained XML reports are under evidence/milestone6-bounded-assembly/.

| Actual check | Result |
| --- | --- |
| Baseline forward/reverse forest order | FAIL, 299 vs 319 log blocks; all nine inner chunk hashes differ; milestone6-order-baseline.txt, 2m08s |
| Exact block diagnosis | FAIL, 301 vs 343 logs, 6868 differing states, none below bed minus five; milestone6-order-diagnosis.txt, 2m07s |
| Feature indexing plus bounded assembly | FAIL order acceptance, 297 vs 332 logs, 6221 differing states, none below bed minus five; feature index lists match; milestone6-order-index-and-bounds.txt, 2m21s |
| Normal engine/save/reload plus packaged entrypoint | PASS, 2m44s; milestone6-bounded-assembly-regression.txt; production smoke stops at unaccepted EULA |
| Exact natural surface fixtures | PASS: regular snow, open fracture, powder bridge, deep snow, moraine; heightmaps and disk reload |
| Spawn resources after clipping | Coal599, copper225, diamond122, gold100, iron1429, lapis56, redstone232; cave-air1518, water0 in the existing nine-chunk/depth5..400 sample; these ore/air counts match the earlier full-interval run |
| Mountain/trench after clipping | Recorded mountain top1940, trench floor-1901; unchanged from the algorithm-2 natural surface checkpoint |

Order tests request a 5x5 region in two opposite orders, complete neighboring feature dependencies, disable random block growth, wait20ticks and hash every block state in nine inner full-height chunks: 9363456 states per world. The first snapshot is retained in memory for exact difference classification. Feature-index inspection is test-only and excluded from the distributable. This diagnoses a genuine outstanding requirement; it does not satisfy whole-chunk determinism, and no vegetation was removed to make it pass.

Observed assembly counters in the optimized order run: 250 chunks, 135139840 emitted geology voxels versus 260096000 full-height reference voxels (48.04% omitted); 135618560 visited section voxels. Maximum buffers for a single geology batch: 2208768bytes. The reverse run recorded 135090944 geology voxels / 135532544 visited voxels for250chunks. Forced 25-chunk request durations were1557.983ms and1380.4893ms. These are single setup observations, not steady-state throughput or statistically controlled speedups.

The broader normal regression (spawn, mountain, natural snow/fractures, deep ocean) recorded 1,233 assembled chunks, 848,155,136 geology voxels versus 1,282,793,472 full-height reference voxels (33.88% omitted), 962,297,856 visited voxels and 4,075,520 maximum single-batch device bytes. Counters are read while the engine can complete neighboring jobs; they are profiling observations rather than an atomic process-wide budget. GPU figures exclude graphics memory, driver allocations and other compute workloads. No RSS, frame-time,20TPS or60FPS claim is made.

Distributable ZIP inspection: 0.2.2-development, exact Minecraft =1.21.10, five nested dependency JARs, Normal preset, no GenerationOrderTest class. Artifact size 4,115,205 bytes, SHA-256 2fcaf6e59e252e4c74e2dc98adf2112901e7bbfed49617bf5edce0ff54a61032. Low-memory reproduction is recorded separately in milestone6-bounded-assembly-2g.txt.

Final bounded-assembly 2 GiB test: PASS in 3m21s, same user seed/teleport, 120-second hold, successful save/disconnect and restored original 32/12 preferences. Heap pressure still reduced render 6 to4 to3 while simulation stayed5. This does not establish a lower steady-state Java heap or ordinary-distance performance; the measured improvement is omitted compute/allocation work. Evidence: milestone6-bounded-assembly-2g.txt. The original launcher, installed mod and user save were not modified.

The final 2 GiB run sampled used Java heap at 1509, 1641, 1766 and 1522 MiB (committed/max 2048 MiB). Assembly counters: 871 chunks, 473043456 geology voxels and 479719424 visited section voxels versus a 906174464 full-height reference; maximum one-batch geology device buffers 2292736 bytes. Samples are not peak/process RSS measurements, and render pressure recovery still reached distance 3.

## December 5 — native vegetation planning / algorithm3

The original forest order failure is corrected for the recorded seed/region while retaining native biome placed features, configured tree shapes and decorators. The planner uses immutable terrain plus one owner's writes, then merges overlaps using material and relative chunk priorities persisted in a Fabric chunk attachment. Structure boxes are protected. This is chunk algorithm3 / mod0.3.0; previous generation formats are intentionally rejected.

| Check | Actual result |
| --- | --- |
| Initial planning attempt | Framework packet watchdog interrupted the second-world join; no order pass claimed; milestone6-vegetation-planning-first.txt, 2m30s |
| Forward/reverse forest comparison | PASS, zero differences across9,363,456 states per world,362 log blocks in each, identical nine-chunk hashes; milestone6-vegetation-planning-order.txt, 2m25s |
| Mid-generation save/reopen | PASS: save after12 requests, exact priorities retained in23 real chunks, resumed forward result equals uninterrupted reverse; natural plant support valid; milestone6-vegetation-interrupted.txt, 2m36s |
| Normal world plus production JAR | PASS, 2m54s; full-height diagnostic, normal geographic terrain/resources, natural surface fixtures, player block and exact terrain-height reload, vanilla Nether/End generators; milestone6-vegetation-regression.txt. Production entrypoint stops at the unaccepted EULA |
| Final interrupted order repeat | PASS, 2m38s, same hashes and persisted priorities; milestone6-vegetation-final-order.txt. Includes the final configurable write budget and shared reference geology helper |
| Unit suite | Final 71 tests, zero failures/errors: randomized merge schedules, persistence roundtrip/corruption rejection, configurable write-budget validation plus existing suite. XML retained under evidence/milestone6-vegetation/ |

The order fixture requests5x5chunks and compares the inner3x3through all4064layers. Random block growth is disabled only in the test. The support check evaluates actual PlantBlock states in the sampled region. No tree, grass or flower feature is removed to obtain the result. The normal forest screenshot was inspected and retains native oak/birch trees, leaves, grass and litter. Original failed algorithm2 logs remain intact as historical evidence.

These tests cover one forest seed/region. They do not establish all-biome/structure/cave interactions, arbitrary feature overlap, natural bee lifecycle, entity/NBT determinism, abrupt-process interruption, Linux behavior, steady-state TPS/FPS or aggregate process memory. The planner's reference terrain does not yet model all non-vegetation mutations/underground interactions. The first attempt's packet watchdog remains an open harness-repeatability issue; synchronization was never disabled. The 2 GiB reproduction is recorded separately in milestone6-vegetation-2g.txt.

Final 2 GiB regression: PASS in 3m 22s, same user seed/teleport,120-second hold, successful save/disconnect and original32/12preferences restored. Sampled used Java heap1533,1659,1787,1469MiB (committed/max2048MiB); render6 was reduced to4 under sustained pressure, simulation5. These are samples, not peak/process RSS; no comfortable ordinary-distance or long-session claim follows. Assembly counters:793chunks,429233408geologyvoxels,435744768visitedvoxels,825024512full-height referencevoxels,2292736maximum one-batch geology device bytes.

Final distributable: releases/neptune-0.3.0-development-all-in-one.jar,4129805bytes, SHA-256 b0e65847b9614a216f28cb17b707cc1a203049b3dbae8f8121e574e36177640b. ZIP inspection confirms exact Minecraft=1.21.10, five nested dependency JARs, Normal preset, planning mixin and excluded test classes. Normal regression preserved the existing ore sample (coal599,copper225,diamond122,gold100,iron1429,lapis56,redstone232), cave-air1518 and recorded mountain1940/trench-1901 heights. It observed61tree columns at spawn; the remote order fixture uses a distinct full log-block count of362. Generation version3 is recorded in retained world-settings.json. The original launcher/user world was not modified.

## December 5 — compatible saving-game hang repair

The real launcher log identifies a chunk-generation exception in original0.3.0: VegetationPlanWorld followed a neighbor structure reference outside Minecraft's current generation dependency area. A preceding report records a watchdog during client shutdown. The captured failing run had28672MiB maximum heap; the current Fabric profile is confirmed -Xmx24G. This is distinct from the earlier2GiB OutOfMemoryError. Original launcher settings, mods and save were not modified.

| Check | Actual observation |
| --- | --- |
| User-save snapshot | TestWorld1, seed-8475683815244478873, chunk3/settings2,215files/20750752bytes, copied only into workspace; source level.dat SHA-256 acfe66072bb08ead15a6d3b65b97e2b4ba104a768febe4840343152779cc859a remained unchanged |
| Baseline test attempts | First hit the test packet barrier; second held16/8 for60seconds but failed all-chunks-render wait. Neither reproduces the native structure exception; the real user log is the direct evidence |
| First compatible copied-save test | PASS2m40s: actual16GiB, render16/simulation8; reopen user save, hold1200clientticks, save/close, all dimensions saved without forced exit. Unavailable-origin reconstruction exercised once. A6.827-second catch-up warning was observed; this is not a20TPS pass |
| Raw boundary comparison | Failed3m8s in saving-hang-final-copy.txt: jungle temple at chunk[-681,1102] had moved vertically during native placement. The check exposed an incomplete protection strategy; it was retained and corrected rather than ignored |
| Build/unit/production startup | Build succeeded;71unit tests, zero failures/errors. Remapped production mod and nested dependencies loaded; dedicated startup stopped at the unaccepted EULA. No dedicated live-world claim |

The optional largeViewSmoke/asyncStreaming profile disables only Fabric GameTest's artificial packet synchronizer. Normal Minecraft networking remains active. The stress check no longer waits for every render mesh: it tests connected hold, save, close and reopen. Standard client regressions retain synchronization. The stress heap is16GiB, not the user's24GiB; no peak/RSS, full-distance-render completion, steady frame-time or ordinary-distance performance claim follows.

The correction uses the same native structure layout generator without requesting unavailable chunks. Fixed structures retain native3D protection boxes; vanilla pieces that shift vertically use the same full-height horizontal-footprint mask whether read from native starts or reconstructed. The new comparison checks those masks against actual persisted structures. Chunk algorithm remains3 and does not rewrite existing blocks. Newly generated vegetation can differ above those movable structure footprints. Full V1 remains incomplete.

Final shifted-structure repair: PASS in3m2s (saving-hang-shifted-structures.txt), including build,71unit tests, packaged EULA-gated startup and real copied-world integration. The copy reopened at actual render16/simulation8, held1200clientticks (about65seconds wall time), explicitly saved and closed; all three dimensions reported all chunks saved. Eight actual native protection masks exactly matched reconstructed masks, including the relocated jungle temple. Nine unique reconstructed/cached boxes were recorded after that comparison (one had already been exercised by the unavailable-reference path). Catch-up warning6.612seconds; no steady performance claim.

Artifact: releases/saving-fix/neptune-0.3.0-development-all-in-one.jar, internal0.3.0-hang-fix,4133622bytes, SHA-2568661a2cd61fb58555008f07546892ef4b9fa13e09a2319228ac2c1d6bbc336bf. Five nested dependency JARs; test classes excluded. Full vertical range, sea+48, geographic algorithms and chunk/settings3/2 retained. This artifact replaces the original0.3.0 file; do not install both.

Standard client regression: PASS in 2m29s (saving-hang-normal-regression.txt), with Fabric packet synchronization enabled. Full-height boundary/physics/asset smoke, normal geographic terrain/resources, natural glacier/snow fixtures, player block persistence, terrain-height reload and vanilla Nether/End generator checks completed. Mountain top1940 and trench floor-1901 were retained. This is scoped engine correctness evidence, not steady performance.

Interrupted exploration-order regression: PASS in 2m13s (saving-hang-order-regression.txt), synchronization enabled. Exact zero differences over9363456block states in nine full-height chunks,362log blocks each way;23actual chunk ownership arrays retained exactly across interrupted save/reopen. This preserves the recorded forest acceptance fixture; it does not establish all-biome/structure determinism.

## December5 — underground reference and biome calibration, before1.21.11 port

The pre-port source restores the shared cave/ore placement pass for vegetation reference queries, with a configurable sparse LRU (vegetation.referenceCacheMiB, default8, range1..128). Actual engine parity passed on914688sampled states across nine pre-decoration chunks:110cave-air and1895ore blocks, zero differences. Restored test completed1m50s (milestone6-reference-restored.txt); the original expanded baseline had2005differences. Cache metrics are estimated bytes/hits/misses/evictions, not process RSS; final instrumented rerun is still required.

Strict OpenCL full-size coverage baseline used seeds1313165396,0,-1 with956484cells each. All had zero DESERT cells. The >21C/<300mm combination had no coverage: warm-land minimum rainfall was above300mm, while dry-land maximum temperatures were below21C. Lowering only the desert temperature threshold to>12C (keeping<300mm and cold/alpine precedence) produced3273,945,2411desert cells, with jungle3080/2004/3507 and taiga18502/15928/18452. Drainage locality/acyclicity/runoff and mountain-scale gates still passed. Files: milestone6-biome-coverage-baseline.txt and milestone6-biome-coverage-fixed.txt. Landscape format3 explicitly versions the classification change; development chunk version4 also isolates the reference/placement revision. These are intermediate classifier calibration results, not compliance with the new final PET/soft-suitability requirement.

The broader actual habitat test found jungle support defects: first run39unsupported vines among2588plants/877logs. Unioning overlapping vine attachment faces reduced this to31 but did not pass the support gate; both failures are retained in milestone6-habitat-desert-restored.txt and milestone6-habitat-vine-union.txt. A separate vine material priority has been added to avoid rank-interleaving loss; its actual support/order acceptance remains unverified. No habitat-order pass or cubic readiness is claimed. The three other named habitats remain required, not removed from the test.

The user then supplied the full world/geography/mob amendment and explicitly approved Minecraft1.21.11. Historical1.21.10 evidence does not establish1.21.11 compatibility or cubic behavior. The original attachment is archived with matching SHA-256 in REQUIREMENTS_UPDATE.md. Final independent cubes/new terrain extremes/expanded content remain required and unimplemented.

## Minecraft 1.21.11 world-generation repair — December 5

The target change was explicitly approved by the user. Pinned dependencies are Minecraft1.21.11, Yarn1.21.11+build.6, Fabric API0.141.7+1.21.11, Loader0.20.1, Loom1.14.10 and Gradle9.2.1 on JDK21. The wrapper checksum and dependency locks are retained. Early compile/API and stale-runtime-lock failures are preserved as diagnostic evidence; these occurred during porting and must not be called successful game launches.

Actual integrated-client tests enabled native structures explicitly (Fabric's test-world builder otherwise disables them). User seed -8475683815244478873 produced a natural trial chamber at chunk[-463,1159], bounding box X-7468..-7350/Y-182..-81/Z18526..18636, below minimum rock bed-57. All17 natural trial spawners were counted; a spawner survived disk reload. Native jungle temple chunk[-681,1102] has finite bounds Y190..199; native/reconstructed masks agree before and after reload. This is scoped structure evidence, not proof of every vanilla structure family.

The rendered client matched294912 server terrain/vegetation states across nine already loaded chunks. A separate synthetic late-write fixture omitted publication intentionally and failed waiting for block/light delivery. With publication restored, both glowstone/light15 and subsequent air/light0 reached the already tracking client. That fixture is explicitly synthetic; it does not substitute for natural terrain screenshots.

A natural coastal screenshot still exposed rectangular terraces after the first structure/client fixes. A new analytic sloping-plane regression reproduced premature axis rounding: the old interpolator returned0 where the plane was1.5 (integer result1). The corrected implementation rounds once after combining both axes. Shared CPU/OpenCL noise now uses16 fractional bits instead of10, avoiding16-block coordinate steps for scale16384. Geography algorithm8, landscape4 and chunk5 explicitly reject incompatible previous datasets/worlds.

The corrected source passed74 unit tests. Strict Radeon gfx1101 OpenCL comparisons recorded zero differences for1014000 geography values,524288 climate values,4710656 geological values and1597536 glacial values. Three full-size seeds passed acyclic drainage, downstream-water/accumulation, runoff-conservation, habitat-presence and mountain-span gates. These are compute correctness/quality checks, not gameplay FPS/TPS results. See evidence/minecraft-1.21.11-precision-runtime-locks.txt. Final visual acceptance and release status are recorded in the subsequent entry after inspection.

The precision-only compound run completed successfully in3m5s, including actual Minecraft rendering and disk reload, but its coastal screenshot still showed rectangular contours. Visual acceptance therefore failed despite automated tests passing. Retained image: evidence/worldgen-1.21.11/coast-precision-only.png. A workspace-only component probe localized the remaining pattern to base geography rather than regional erosion (thermal/regional deltas were zero at the sampled coast). The next revision adds bounded continuous relief at64/192/512-block wavelengths before climate/drainage/regional erosion, preserving large-scale geography. It uses geography algorithm9/chunk6; the final visual and acceptance results follow below. No20TPS/60FPS claim is supported: the focused client emitted catch-up warnings during forced region generation.


December6 continuation: the continuous-contour revision completed its compound run in3m15s, but exact-camera inspection still showed excessively regular shelves. The user-seed GPU regression was expanded to block resolution:2515575 values matched with zero differences across five seeds. The first actual-coast diagnostic failed441/16384 columns because its highest-solid scan counted native trees; saved-world NBT inspection confirmed an oak_log at the first reported high point (-9845,65,18048). This is a measurement defect, not evidence that the reference terrain or native trees should be removed. The corrected diagnostic excludes LOGS/LEAVES and retains every genuine terrain mismatch as a failure. Its initial failure and Fabric abort are retained in evidence/minecraft-1.21.11-coast-block-parity.txt.

The final-height revision combines broad elevation and local detail before flooring, retaining their fractional sum; separately rounded fields form intersecting terraces. Geography11/chunk8 pin this change, with landscape4/settings2. Local relief is bounded to16 blocks; large-scale geographic initialization and on-demand chunks remain in use. Full unit/GPU/landscape/actual-world results follow after the run completes.


December10 revalidation: the geography11/chunk8 final-height build and74 unit tests had passed, as had the strict2515575-value user-seed CPU/GPU comparison and three-seed landscape gates. The actual-coast check then identified6 raised dirt columns after excluding wood/leaves. Saved test-world NBT at(-9820,52..56,18069) shows original sand at52, native dirt at53, then a jungle trunk from54 upward; the retained JSONL records this actual evidence. The terrain diagnostic now accepts a raised dirt block only when its persisted vegetation ownership exists and a continuous dirt pad leads to a native log within4 blocks. Unexplained terrain differences still fail. The rerun is recorded in evidence/minecraft-1.21.11-ground-and-structures.txt; it was delayed before launch by Minecraft asset downloads. A live Gradle stack and newly completed cache files confirmed transfer activity. Remaining cache scan at that point:9 of4593 objects, about5MiB; this is launcher setup time, not geographic generation performance.


The corrected ground-and-structures run passed on December10 (7m57s including asset transfer/setup). All16384 coastal columns across64 chunks matched the immutable terrain after accounting for6 recorded native tree-foundation blocks; native canopy crossed the finite jungle-temple footprint (30 leaves above it). The chamber's full layout lay atY-185..-84 under minimum rock bed-60;17 natural trial spawners were present. Client/server294912-state agreement, late block/light updates, and disk reload passed. Exact-camera image: evidence/worldgen-1.21.11/coast-current-fixed-camera.png; temple image: finite-temple-canopy.png. The shoreline has curved/local relief, while wide shallow slopes still have visible ordinary block steps; broader aesthetic calibration remains part of terrain acceptance.

A new direct JUnit dimension-codec check failed during untransformed Minecraft registry initialization (IllegalAccessError in SimpleRegistry/RegistryEntry.Reference), before any height assertion. The ten boundary cases were moved to the actual Fabric client test, using the production JSON and loaded registry operations, preserving atmosphere/timeline fields. This exercises the real runtime transformations and strengthens the resource check; it does not suppress an engine height failure. The failed attempt is retained in evidence/minecraft-1.21.11-broad-regression.txt. The historical tools/Test-Height.ps1 remains explicitly labeled1.21.10; current height verification runs through DimensionHeightChecks in runClientGameTest.


The broader offline pass completed the74 unit tests, all three ocean depth/trench gates, both unavailable-GPU fallback checks, and packaged entrypoint startup at the unaccepted EULA gate. Its actual height codec accepted/rejected all ten boundary cases correctly, then a diagnostic assertion failed because the two Yarn constant labels were reversed in the assertion: MAX_HEIGHT is4064 (span), MAX_COLUMN_HEIGHT is2031 (highest Y), and MIN_HEIGHT is-2032. The assertion now follows those measured values; the requested numerical range was unchanged. That failed diagnostic remains in evidence/minecraft-1.21.11-broad-runtime-height.txt. Complete fluid/entity/block/render/save/load results are recorded by the subsequent height-and-worlds run.


The normal/full-height run completed successfully on December10 in2m43s (evidence/minecraft-1.21.11-natural-surface-regression.txt). Ten native1.21.11 codec boundary cases, native nautilus registration, extreme placement/networking/fluid/entity/inventory/template checks, and disk reopen passed. Normal geography retained dry spawn, vanilla Nether/End generators, bedrock, natural mountains/oceans, actual caves and vanilla ore samples. All five naturally discovered snow/glacier features matched actual blocks/heightmaps and survived disk reload. Their exact seed/versions/positions are recorded in evidence/minecraft-1.21.11-natural-fixtures.json. The prior fixed-Y fixture failure is retained in minecraft-1.21.11-height-and-worlds.txt; bounded metadata discovery located new natural features instead of placing substitutes. The widest fixture search was560 blocks for a powder bridge.

Reviewed development artifact: releases/1.21.11/neptune-0.4.0-development-all-in-one.jar,4199949 bytes, SHA256 8a5cbd054d7b581cab3d952b64676869c8c44b9b93ecb69a7461b5c313447cd5. Inspection confirms exact1.21.11/API metadata, five nested dependency JARs, the client entrypoint and no own test classes. This is an intermediate development checkpoint; whole-world determinism, full V1 content, cube migration, Linux gameplay and ordinary-distance TPS/FPS remain unproven. No actual user save/profile was modified.


The0.4.0 four-habitat test failed28 jungle vines, with960 logs/2873 vines (evidence/minecraft-1.21.11-habitat-order.txt). The first0.4.1 attachment-only repair retained the exact counts and reduced invalid vines to6; it did not pass the gate (minecraft-1.21.11-vine-connections.txt). Native feature tracing identifies trees_jungle removing previously placed vine top segments beneath actual leaves, leaving descendants disconnected (minecraft-1.21.11-native-vine-trace.txt). Reattaching a segment only when native canPlaceAt accepts it, and preserving merged face flags, produces a forward jungle result of960 logs,2897 vines,3047 plants,0 invalid. Desert produces77 plants,0 invalid. The run then failed the positive taiga vegetation check; it is not an order pass (minecraft-1.21.11-vine-topology.txt).

An independent CPU probe measured the taiga site at(27576,44472): elevation869, temperature67, rainfall631, roughness318, no ice; surrounding probes have roughness310..329. The current material rule exposes rock above roughness300, so native spruce soil placement correctly fails there. Raw values are retained in minecraft-1.21.11-taiga-terrain-probe.txt. The revised test retains that rock site as an explicit negative planting control and selects actual soil-bearing taiga/jungle reference columns for positive forests, without loading/generating candidate chunks. Trees, real plants, support and full-height opposite-order equality remain mandatory. Wider soil/habitat and backward-reopen validation is still pending.


December10 0.4.1 candidate integration: offline Java21 build, 86 JUnit tests, and GameTest compilation passed (32s; evidence/minecraft-1.21.11-atomic-plants-build.txt). The expanded native-light fixtures matched all ten stored SKY probes before and after real disk reopen, including leaves at Y2031; extreme-height M0 checks passed in the ongoing normal-world regression. Raw output: evidence/minecraft-1.21.11-generation-lighting.txt. These deliberately placed diagnostic roofs are synthetic, not natural terrain evidence. A process-counter sample during this run observed Minecraft working set2740.8MiB / process peak2741.0MiB at that instant; this is not final whole-run peak or total system/GPU memory.

The complete initial0.4.1 height/normal-world/natural-surface run passed in2m51s. It retained the ten codec boundary cases, actual1.21.11 nautilus registry, full-range markers/networking/lighting/fluids/entities/inventory/template checks, five recorded natural snow/glacier sites and real disk reopen. This run includes both ten-probe lighting validations and the native geography pass. Forced mountain teleports caused a recorded11.209-second catch-up warning; this is not gameplay20TPS/60FPS acceptance.

The first atomic-proposal habitat run failed after2m01s at a concrete deep-ocean support assertion, not an OpenCL error (evidence/minecraft-1.21.11-atomic-habitat-order.txt). Forward results per9 full-height chunks: jungle960 logs/3047 plants including2897 vines, invalid0; desert77 plants, invalid0; taiga388 logs/119 plants including84 large-fern halves and one healthy mushroom, invalid0. Taiga retained46 complete fern proposals,4 suppressed by canopy without orphan halves. Deep ocean had942 counted plants, invalid1: kelp body at(-96,-254,-51) above a seagrass base atY-255. Its same-owner original kelp base remains in the catalog, proving the unresolved variable-height merge conflict. The classifier also omitted kelp heads (AbstractPlantStemBlock); the follow-up must validate AbstractPlantPartBlock so both bodies and heads are counted. No reverse-order pass was reached.

All36 nonempty inner-chunk catalogs passed native named-state codec and compressed NBT roundtrip:16809 retained candidates,2897521 uncompressed encoded bytes and98819 gzip bytes total. These measure the candidate payloads, not total region files or object heap. The read-only two-second process sample observed peak-working-set counter4852.62MiB before test exit; last private-memory sample5231.02MiB. CSV: evidence/minecraft-1.21.11-atomic-habitat-memory.csv. It excludes driver VRAM, other processes and any unobserved final interval.


December11 complete kelp-column follow-up compiles and passes92 unit tests. The real forward habitat pass now includes heads and bodies: deep ocean1003 plants, zero invalid,62 kelp heads/336 bodies/61 seagrass/544 tall-seagrass halves. It retains63 complete kelp-column proposals and resolves the recorded one seagrass conflict without suspended segments. Jungle/desert/taiga counts and all candidate payload roundtrips remain unchanged from the prior forward run. The run then failed before reverse-world login, after spawn generation, at Fabric Client GameTest's10-second NetworkSynchronizer watchdog. It is not a reverse-order pass. Evidence: minecraft-1.21.11-complete-kelp-habitat-order.txt; sampled peak-working-set counter4826.79MiB, last private5221.38MiB in complete-kelp-habitat-memory.csv. The same intermittent harness failure was already known on older diagnostic reopen tests; no network synchronization flag was disabled in this run or its recheck.


The unchanged standard recheck PASSED on December11 in2m43s with Fabric network synchronization enabled (minecraft-1.21.11-complete-kelp-habitat-recheck.txt). Each of four habitats compares9363456 real block states,37453824 total forward-vs-reverse comparisons, zero differences, zero invalid plants in either order. Exact retained candidate snapshots also match in all36 inner chunks; native codec/gzip roundtrips and all fern/canopy/kelp/seagrass conflict assertions pass. Both orders retain the same jungle960 logs/2897 vines; desert77 plants; taiga388 logs/119 plants; deep ocean1003 plants, including62 kelp heads/336 bodies. The original bare-rock taiga remains a passing negative planting control. This proves the named seed/four fixtures, not whole-world determinism or performance targets. The previous packet-watchdog failure remains unresolved test-harness reliability evidence until its separate controlled regression is verified.

The isolated actual-Fabric lost-wakeup negative control failed exactly its already-drained two-second gate (34s overall startup); the test-only locked-predicate correction passed the same forced race in0.7052ms. Full four-habitat/block/catalog checks then passed again in2m41s with packet synchronization enabled. The targeted harness wrapper is excluded from production artifacts. Details/source-level mechanism and commands: evidence/fabric-network-barrier-race.md; raw controls: minecraft-1.21.11-network-race-baseline.txt and minecraft-1.21.11-network-race-fixed-habitats.txt. This reproduces/fixes the tested lost-wakeup route; it does not claim every possible harness failure is eliminated.

The interrupted-generation acceptance also PASSED on December11 in2m22s (minecraft-1.21.11-atomic-catalog-reload.txt). Before resuming,24 real disk-loaded chunks retained all7952 candidate records and exact ownership arrays, including native state/flags/depth/rank/owner. The completed forward and fresh reverse worlds then matched all9363456 block states and4064 retained candidate records across their nine inner chunks, with natural tree/support checks intact. This proves the tested interrupted forest fixture, not arbitrary in-game editing or every biome.

Final0.4.1 build/packaged-entrypoint/structure regression PASSED in2m42s (minecraft-1.21.11-0.4.1-final-structures.txt). Production initialization registered53 blocks and stopped at the unaccepted EULA gate. The natural chamber retained17 spawners withinY-185..-84 beneath rock bed-60; the finite temple mask retained30 overhead leaves. Coastal16384-surface parity,294912 client/server states, late block/light publication and actual structure disk reload all pass. Forced setup/reload still records catch-up warnings, including3.235s on the final reopen; steady gameplay targets remain unverified.

Published development checkpoint: releases/1.21.11/neptune-0.4.1-development-all-in-one.jar,4232877bytes, SHA2567bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a. Inspection verifies five bundled dependency JARs, exact1.21.11/client/common entrypoints and exclusion of own gametest classes/config, including the Fabric barrier wrapper.0.4.0 remains immutable for its chunk8 worlds. The new build requires a new Normal world, chunk9; no original user save/profile or user-deleted JAR was modified.


December11 cubic storage foundation: initial7 new filesystem/coordinate tests passed (26s Gradle); a subsequent damaged-empty-record accounting/recovery case brings the total suite to100 passing JUnit tests. The final build/native Fabric storage diagnostic passed57s overall (evidence/cubic-native-palette-storage-final.txt). Its measured storage operation176.8296ms in the first run and126.8428ms in the final run includes native palette snapshots, six writes, two reopens and boundary edits; these are diagnostic elapsed times, not terrain generation throughput.

Each comparison pass verifies24576 native block states and384 biome entries over six cubes. The signed-coordinate keys correctly separateY9048 andY-10952; actual native packed-BlockPos controls alias them to856/1336. Initial encoded payloads total10349bytes; six compressed records plus manifest/lock measure1965logical bytes,1998after edits. Conservative filesystem allocation/metadata accounting is61440bytes. Uniform air/water NBT payloads are153/180bytes with native zero-bit palettes. Only six requested cube records exist; no intervening vertical records are generated. Corrupt/oversized/trailing/version/coordinate payload checks and native snapshot copy isolation pass. See cubic-store-unit-tests.txt, cubic-native-palette-storage.txt and the final log.

This does not establish gameplay cubes,9km/11km generated terrain, independent view/simulation distances, production lighting/ticks/entities/networking, ordinary FPS/TPS or power-cut recovery. Normal generation and the published0.4.1 artifact remain unchanged.


December11 native query/residency slice: first build/112 unit tests/native diagnostic passed1m32s (cubic-native-view-residency.txt). Source review then identified and fixed the admitted-before-dispatch shutdown race. The final build passes113 unit tests, including128 acquisition/close races, plus the actual Minecraft storage/view/repository diagnostic in1m1s overall (cubic-native-view-residency-final.txt). The earlier compile observation was interrupted after startup with no completed result; cubic-view-residency-compile.txt is retained as incomplete evidence, not a passing or failing compile.

Final native view diagnostic uses five independent resident cubes,29 callback lookups and real collision/raycast queries at9048/-10952. Cross-boundary water height is1 with water above and native own height0.8888889 after air replacement; missing upper residency fails explicitly. View diagnostic elapsed7.2692ms. Async native repository generated exactly two requested cubes, shared duplicate requests, protected leases, evicted/reloaded from disk and reopened without regeneration; elapsed45.261ms. Final cache charge8384bytes, peak resident+reservation2097152bytes, peak working reservation67108864bytes, pending/active claims zero after release. Its two record files+manifest/lock total598logical bytes and28672conservative accounted disk bytes. These are tiny diagnostic fixtures and budget counters, not throughput/RSS/TPS/FPS results.

Both cube query and repository tests access the diagnostic world only for frozen registries; they do not install cube-world ticking, render meshes, packets or rescaled geography. Public0.4.1 remains unchanged.


December11 durable cube edit gate PASSED: build,123 JUnit tests and the complete actual-Minecraft cube diagnostic in1m (evidence/cubic-native-durable-edits.txt). Ten new mutation tests cover FIFO/latest committed versions, immutable prior snapshots, mutation/size/commit failures, resident/working budget reservations, queue/admission rejection, cancelled result plus released user lease, callback guards, graceful drain, interrupted shutdown and128 update/close races. Existing128 acquire/close races remain.

The native edit fixture commits six palette transactions across three explicitly requested cubes at9048/-10952 and adjacent vertical faces. The last accepted write completes despite user-lease release and immediate repository close; reopening restores its iron marker, blue ice at the negative extreme, and both face markers without regeneration. Native edit elapsed96.5382ms includes the budget-failure fixture and reopens; peak resident+reservation1159664bytes, peak working reservation33554432bytes, all claims/reservations zero after close, six committed writes.

A native store opened at its exact20480-byte conservative accounted disk budget rejects an old+pending replacement. The old resident state and saved palette remain intact, all reservations refund, and a subsequent reopen with sufficient budget permits a successful retry. These are palette data/IO fixtures, not gameplay world edits, neighbor/tick behavior, generation throughput or frame-time benchmarks.


December11 independent cube networking gate PASSED: build and147 JUnit tests, followed by actual Minecraft1.21.11 integrated-client transport. Final expanded run completed43s overall; diagnostic world creation, protocol checks, transfers, admission replacement, native player replacement, disconnect/save/cleanup measured14418ms together. See evidence/cubic-native-network-respawn.txt. Earlier successful pre-respawn run:44s overall,14241ms diagnostic (cubic-native-network-final.txt). These are tiny diagnostic timings, not sustained throughput, generation time or FPS/TPS.

The initial transport phase compares24576 native block states/properties and384 named biome entries across six snapshot comparisons. Two requested cubes at Y+9048/-10952 remain independently addressed; replacement changes the intended cube, Forget unloads only its key, End clears the scene, a new session cannot be mutated by stale Forget, and an old captured view cannot read the new scene. At that phase there are8 actual application receipts,991 compressed cube-body bytes submitted,0 outstanding deliveries and0 charged pending bytes. The wire counter excludes envelopes, TCP/Netty framing and retransmissions.

A synchronous owning-server callback admits exactly8 unacknowledged messages, rejects the ninth, and replaces the session before pending deliveries can publish. All8 abandoned futures fail explicitly. The new stream receives its cube and pending accounting drains to0. A native living-player respawn creates a replacement ServerPlayerEntity on the existing handler/UUID; the same cube stream transfers another extreme cube and receives its acknowledgment through the new player. Final metrics:1 ready connection,11 acknowledged messages,1495 compressed cube-body bytes,0 outstanding messages and0 charged pending bytes. These later checks add12288 block-state and192 biome comparisons, bringing the full run to36864 states and576 named biome entries. Disconnect clears client residency and the diagnostic server shuts down normally.

Four envelope codecs roundtrip byte exactly. Unknown protocol/operation, oversized compressed length before body allocation, truncated signed coordinates and inner/outer cube identity mismatch are rejected. Unit tests cover bounded compression/decompression, truncation/CRC, declared size mismatch, independent gzip bomb/concatenation, scene order/session/bounds/count/byte invariants and configuration overflow/precision. The first compile/test run had1 stale configuration serialization assertion out of145 tests; corrected exact-byte/nanosecond expectations and added tests yield147 passing tests. The first native run failed a server/client RegistryEntry object-identity comparison; named RegistryKey comparison fixes the fixture without changing transferred data. Keep cubic-network-build.txt and cubic-native-network.txt as failed historical evidence.

This proves play-protocol delivery over the integrated connection, plus separately executed byte-codec checks. It does not prove remote dedicated TCP/multiplayer behavior, adversarial acknowledgment injection, timeout stress, cubic rendering/player simulation, broad frame-time behavior, actual aggregate heap/RSS, or final geometry at the target elevations. The public0.4.1 SHA256 remains7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a.

Packaging follow-up PASSED: build plus standalone geography distribution completed11s (cubic-network-packaging.txt). The standalone JAR includes only the pure CubeStreamLimits dependency from the networking package and loads NeptuneConfig under Java21 without Minecraft on its classpath (cubic-network-standalone.txt). Archive inspection confirms the mod contains both streaming entrypoint classes and excludes its own test classes/mixin configuration. No new public JAR was published.


December11 independent cube interest gate PASSED: final build/171 JUnit tests and actual1.21.11 client/server/repository movement lifecycle completed1m6s overall; the diagnostic from world creation through save/disconnect measured18165ms (evidence/cubic-native-interest-final.txt). New tests comprise8 finite-window,14 controlled actor ownership/admission/failure and2 configuration tests, plus the existing147 suite. The earlier168-test compile passed34s (cubic-interest-build.txt). The first native attempt with170 tests failed the fixture on a same-sized9-to9 move: count-only settlement returned the old window before ticking. Current-key visibleDesiredCubes plus a regression test fix the progress measurement; all exact key/palette assertions remain.

The real interest pump switches highY9048 H1/V0 (9 horizontal cubes), H0/V1 (3 vertical cubes), lowY-10952 H1/V0 (9) and revisits the first9 after eviction. Exactly20 union records are generated; the revisit performs9 disk loads and no regeneration. At that phase:29 completed acquisitions/applied cubes,20 Forget receipts,9 live leases,333360 client estimated bytes,18 cached palettes/666720 charged bytes, peak cache+load reservation2726832 bytes and peak working reservation67108864 bytes. Each of30 snapshot comparisons checks4096 exact block states/properties and64 named biomes:122880 states/1920 biomes. No intermediate vertical cubes reach the generator. These centers are scene interest positions; the player has not traversed a gameplay cubic world at these elevations.

Actual live controller replacement and native Nether/Overworld TeleportTarget travel preserve the connection, release old cube pins/readiness, clear the old client scene and renegotiate support on return. Two additional exact single-cube comparisons bring the full fixture to131072 states/2048 biome entries. Final transport:56 application acknowledgments,5897 compressed cube-body bytes submitted,0 outstanding messages/charged pending bytes. Graceful close leaves0 interest entries, completion/load/transfer claims and repository leases, and an inactive empty client scene. The20 records measure4770 logical bytes and176128 conservative allocation/metadata-accounted disk bytes. Nether generation remains vanilla. A2613ms/52-tick catch-up warning occurred during forced dimension travel; steady20TPS, frame times, large-distance movement and freedom from freezes are not established.

Review corrected two native lifecycle faults before final acceptance: expected replacement/world travel was previously treated as fatal disconnection, and healthy encoder queue saturation was not classified as retryable capacity. Final live replacement/dimension travel exercises the first repair. Queue-saturation classification is code-reviewed; adversarial multi-client saturation and actual generator-IO-failure-to-End are not stress-tested. Controlled pure tests cover stale accepted loads, move during Data/Forget, pins, inline callbacks, count/byte/tick admission, credits, deferred operations, failures, graceful drain and late worker cleanup.

Standalone distribution/build passed9s (cubic-interest-packaging.txt). Java21 loads complete NeptuneConfig and independent interest defaults from the standalone JAR with no Minecraft classpath (cubic-interest-standalone.txt); archive inspection excludes Minecraft adapters from that package and own gametests/mixins from the mod. Public0.4.1 remains unchanged. These are independent data ownership/transport fixtures, not cubic rendering, world authority, player interactions, native simulation or final geography acceptance.


December11 native independent rendering PASSED: initial build/173 JUnit tests and actual Minecraft native meshing/GPU draw at both saved elevations passed1m12s (cubic-native-render.txt). The expanded UV/boundary/budget/reload gate passed1m13s (cubic-native-render-final.txt). Final actual Forget-driven GPU lifecycle run passed56s (cubic-native-render-lifecycle.txt); the same173-test suite remains green. Two new pure tests cover nonblocking budget reuse/idempotent release and overflow-safe failed admission. Final mod/standalone distribution build passed8s (cubic-render-packaging.txt), and Java21 standalone configuration loading remains valid without Minecraft classes (cubic-render-standalone.txt).

The server generates exactly150 requested native records across two75-cube support windows around cubeY565/-685 (blockY9040..9055 and-10960..-10945, including targets9048/-10952). At each elevation two adjacent meshes draw actual native stone, slabs, grass, leaves, logs, glass and cross-boundary water. Center:3208 vertices/4812 indices/102656 vertex bytes,281 modeled blocks and31 fluid blocks across3 layers. Neighbor:888 vertices/1332 indices/28416 vertex bytes,80 modeled blocks and9 fluid blocks across2 layers. The pair has4096 vertices/6144 indices,131072 vertex bytes and143360 owned GPU vertex+index bytes. A deliberately held extra caller-owned mesh during reload increases peak accounted GPU bytes to255640 within a16MiB fixture cap. All owned claims reach0 after actual network unload; no process-wide VRAM/RSS measurement is implied.

Native checks validate32-byte vertex layout, cube-local finite positions and atlas UV ranges; shared submerged water faces at the cube boundary are culled. Missing halo refuses meshing. Captured data stays immutable after source-map mutation. A4KiB native build budget rejects the larger mesh and a one-byte GPU budget rejects before resource admission. Persistent buffers actually draw across frames and camera movement rebuilds transparent index ordering. Actual resource reload closes scene buffers; held pre-reload GPU publication and obsolete region meshing reject, then caller disposal refunds its own claim. Actual Forget packets reduce the still-active scene to1 cube and dispose both affected neighboring GPU meshes before End. Final server interests, pins and stream charges drain normally.

Final screenshot cameras are atY9065.62/-10934.38, viewing the actual saved geometry locations rather than relocated low-height copies. Preserved images: [high native geometry](evidence/screenshots/cubic-native-model-high.png), [low native geometry](evidence/screenshots/cubic-native-model-low.png). These deliberately small rendering fixtures are not Neptune world generation or a finished playable world. Lighting is explicit reference sky15/block0 above zero and sky7/block3 below zero, not dynamic propagation. The first run records a spectator falling out of the old native world after the low-altitude capture: direct evidence that gameplay bounds/authority remain unfinished. Later fixtures return to safe native height immediately after capture; no gameplay-limit change is hidden.

Final cumulative capture/build/upload measurements are171.3461ms for the first high mesh and181.431ms through the pair; low measurements50.2791ms and54.9446ms through the pair. These include render-region probes, budget-rejection checks, model tessellation and upload, and are not isolated kernel times or sustained throughput. They exceed frame budgets and justify asynchronous/bounded scheduling next. Transparency against other native translucent terrain, biome blend radius, dynamic/block-entity rendering, large-cache churn and ordinary gameplay FPS/TPS remain unverified. Public0.4.1 SHA256 remains7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a; no new public JAR is released from this geometry slice.


December11 bounded asynchronous native meshing PASSED: initial build/180 JUnit tests and actual worker/cache fixture passed1m9s (cubic-native-async-mesh.txt). Expanded cache-replacement/hot-reload test passed1m5s (cubic-native-async-mesh-final.txt). Final overlay-aware upload gate also passed1m5s (cubic-native-async-mesh-overlay.txt), with180 tests retained green. Seven new pure settings tests cover exact properties, reservation/layer/GPU limits, worker/job/upload caps and malformed/overflow values. The worker-context compile checkpoint passed34s (cubic-async-mesh-build.txt). Existing actual high/low native geometry/UV/water/reload/Forget gate remains green after the refactor,54s (cubic-native-render-async-regression.txt).

The async fixture streams only75 independently saved support cubes and asks for9 render centers. A controlled native view/light capture blocks one real mesh worker; at least5 client ticks advance. The view is changed, the cache is stopped and replaced while that build remains blocked. Its physical claim and CPU reservation remain charged to the shared pool until released; the retired cache's stale completion assertion passes without requiring another owner tick. The new cache publishes exactly2 nonempty native GPU meshes and caches7 empty cubes. The observer confirms no client tick publishes more than1 GPU mesh. Screenshot [asynchronous native geometry](evidence/screenshots/cubic-native-async-high.png) was inspected visually.

Final shared peak:2 outstanding jobs and101021280 accounted build bytes (about96.34MiB) under a128MiB build pool; both return to0. Cached VBO/IBOs total143360 logical owned bytes. Hot resource reload advances the resource epoch and rebuilds9 centers incrementally:18 submissions,4 nonempty publications and14 empty results over the new cache's lifetime. Stale work belongs to the retired cache and is checked there, so the replacement cache's own stale counter is0. Native Forget reduces the active session to1 palette, dirty/missing support defers all9 centers, and cached meshes/build claims/own GPU bytes reach0 before End. The fixture generates exactly75 cube records and releases all server pins.

Final overlay-aware maximum successful worker capture/build time38053300ns (38.0533ms); maximum owner-thread index preparation/GPU upload8797200ns (8.7972ms). Earlier runs measured10.7948ms/7.1489ms and37.2381ms/7.8569ms. The intentionally blocked discarded job is not a valid build-time sample. These tiny native fixtures prove ownership and absence of an owner wait, not60FPS,20TPS, broad exploration latency or an apples-to-apples speedup over earlier diagnostic calls containing extra probes. One upload can exceed the2ms soft budget; retained sort state/scratch, total process memory and physical GPU retirement remain unmeasured.

Standalone distribution build passed8s and Java21 loads CubeMeshingSettings from the tools JAR without Minecraft (cubic-async-mesh-packaging.txt and cubic-async-mesh-standalone.txt). Archive inspection verifies client scheduler only in the mod, pure settings in standalone, and no own gametests/mixins in production. No new public JAR was published; public0.4.1 is immutable. Reference illumination and explicit cube-session activation remain diagnostic. Actual cube World authority/collision/movement and all broader generation/content/performance gates are still open.

## December11 native cube World reads and survival physics (unreleased0.4.2)

Exact Minecraft1.21.11/Yarn1.21.11+build.6/FabricAPI0.141.7+1.21.11/Loader0.20.1, Java21, same local Windows environment. Commands: `gradlew.bat --no-daemon --console=plain --offline build runClientGameTest -PcubePhysicsSmoke`. Final evidence: [cubic-native-physics-final.txt](evidence/cubic-native-physics-final.txt). Gradle reports BUILD SUCCESSFUL in1m54s, including build/client startup/fixture/shutdown; this is not a generation-throughput, frame-time or TPS measurement. JUnit reports188 tests, zero failures/errors; the eight new tests cover conservative movement support, signed/extreme coordinates, integer/volume overflow, epsilon, finite-input rejection and immutable ordering.

Actual normal-gravity survival actors (no no-clip, flying or invulnerability) stand and walk atY9048/-10952. Native collision rejects a downward move through the palette floor; a swept80-block move into unavailable support stays in place. A real C2S position packet aimed80 blocks away triggers one authority network hold and the ordinary native teleport handshake per site. Native void damage still applies when the server actor is briefly moved below dataset minimum minus64 and attemptTickInVoid executes; it is restored safely inside the same owner task. No global void cancellation is installed.

| Native observation | High site | Low site |
| --- | ---: | ---: |
| Starting supported player Y | 9048 | -10952 |
| Slab-ramp end Y after real forward input | 9057 | -10943 |
| Ramp end X | 17.396538683301923 | 17.396538683301923 |
| Direct World block/fluid/collision-view reads | 3000 | 3000 |
| Added native getChunk requests during those reads | 0 | 0 |
| Added native loader admissions during those reads | 0 | 0 |
| Native column holders observed | 961 | 961 |
| Maximum height supplied to constructed native column containers, sections | 254 | 254 |
| Cumulative native containers at collision observation (includes client) | 1173 | 1235 |
| Cumulative native getChunk calls at collision observation | 23138 | 59731 |
| Cumulative create=true calls at collision observation | 22400 | 57668 |
| Cumulative loader admissions at collision observation | 187 | 207 |

The direct-read comparisons run synchronously on the server owner. Request and loader counters do not advance. The wider cumulative observations explicitly show that ordinary player tracking still uses native columns, even though cube reads bypass them. Constructor counts are column-container constructions, not individually allocated ChunkSection counts; supplied arrays may be reused. These counters do not establish a column-free engine. No24576-height/1536-section native column is constructed; native World metadata stays4064/-2032.

Each final site uses125 independent support cubes (H2/V2), a27-center async native mesh window (H1/V1), explicit bounded physics pins and fixed reference light. Both axes cross16-block boundaries during slab stepping. Client and server detect actual standing-water contact at the original full Y. Visual interest then shrinks to one remote cube; the player remains supported for20 ticks and client World still reads the floor from its separate physics pins. Direct owner close removes client hooks; server detach releases physics leases. Final visual End drains all server repository leases, the repository closes and the integrated world saves/exits cleanly. Nether/End have no authority attached. Screenshots [high](evidence/screenshots/neptune-cube-physics-high.png) and [low](evidence/screenshots/neptune-cube-physics-low.png) were inspected: original slab/block/fluid geometry is visible beneath a survival HUD. These are synthetic bounded fixtures, not natural terrain quality or final lighting acceptance.

Historical scoped runs are retained: [initial compile error](evidence/cubic-native-physics-initial.txt) identified the1.21.11 getEntityPos naming; [first runtime](evidence/cubic-native-physics-runtime.txt) passed basic75-cube physics; [boundary/counters](evidence/cubic-native-physics-boundaries.txt) passed stepped movement but revealed screenshots pointed into sky with no upper render center; [expanded visual/fluid run](evidence/cubic-native-physics-visual-fluid.txt) passed after supplying125 support cubes and27 render centers. Final run additionally verifies direct-close cleanup. No gameplay performance target or full cubic milestone is declared complete.

The built, unpublished neptune-0.4.2-cubic-foundation.jar SHA256 is `01d6be1ef4d90e88b8739016cd0f4aa8da54565d8ca2328be72a22261d67c1e3`. Archive inspection confirms five bundled dependency JARs and production authority classes, with no CubePhysicsGameTest/CubeColumnProbe test classes. The public0.4.1 all-in-one remains unchanged at SHA256 `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`.
Post-integration inactive-authority regression: `gradlew.bat --no-daemon --console=plain --offline runClientGameTest -PcubeInterestSmoke` passed in43s; [log](evidence/cubic-authority-inactive-travel-regression.txt). Actual bounded interest movement/disk revisit, live replacement, vanilla Nether/Overworld travel/readiness renegotiation and final zero-credit/lease drain still pass with all new required mixins loaded but no authority installed. The fixture took18272ms and wrote20 independent cube records. It also logged a2535ms/50-tick catch-up warning around Nether travel; this is retained negative performance evidence, not a20TPS pass. Broad ordinary-world generation regression, removal of carrier columns, total RSS/VRAM/Linux/multiplayer and long-distance exploration remain unverified for this authority change.
## December11 independent visual/physics stream ownership (protocol2)

Final command: `gradlew.bat --no-daemon --console=plain --offline build runClientGameTest -PcubePhysicsSmoke -PcubeNetworkSmoke`. [Final combined lifecycle log](evidence/cubic-role-lifecycle-final.txt): BUILD SUCCESSFUL in1m49s;201 JUnit tests, zero failures/errors. Same exact1.21.11 dependencies/JDK21/local Windows environment as the previous checkpoint. These timings include compilation, startup, two separate test worlds, native tests and saving/shutdown, not gameplay throughput.

Protocol2 carries explicit VISUAL/PHYSICS tags through one ordered session. Six native envelopes roundtrip exactly. Unknown roles, null-role records, unknown versions/operations, truncated metadata and mismatched signed positions reject. The compressed-length negative check includes the correct role byte and asserts the actual65537/65536 limit error; it cannot pass merely because metadata was truncated. Real transport retains the prior burst admission/cancellation, live session replacement, same-world player respawn and stale-session checks. Physics Data receives its application receipt, visual Forget removes only visual ownership, and physics Forget removes only physics ownership. Role delivery alone leaves both server/client World authority inactive.

The native survival fixture now uses independently received PHYSICS palettes and server ACK-gated values rather than a second manual physics snapshot copy. At each site, visual interest shrinks from125 to1 while physics stays125. Actual owner metrics after settlement:

| Measured value | High | Low |
| --- | ---: | ---: |
| Client visual memberships | 1 | 1 |
| Client physics memberships | 125 | 125 |
| Combined client memberships | 126 | 126 |
| Visual estimated palette bytes | 4192 | 4192 |
| Physics estimated palette bytes | 622640 | 622640 |
| Combined estimated client palette bytes | 626832 | 626832 |
| Server active repository leases | 126 | 126 |
| Cumulative resident independent cubes | 125 | 250 |
| Cumulative repository resident bytes | 622640 | 1245280 |
| Peak resident plus reserved bytes | 2707216 | 3329856 |
| Peak loader working reservation | 67108864 | 67108864 |
| Cumulative visual admission deferrals | 0 | 47 |
| Cumulative physics admission deferrals | 0 | 45 |
| Cumulative durable version-probe writes | 2 | 4 |

Reservations in this fixture are256 memberships/16MiB per role within the negotiated aggregate; repository request/lease/write capacity remains256. The high-to-low transition actually exercises backpressure and recovers without expanding that cap. Managed palette/working charges do not measure total JVM/native/RSS/GPU or961 underlying native column holders. Those columns remain an unresolved final-engine prerequisite.

At both9048/-10952, real survival walking/slab stepping/native water contact, held unavailable movement, void-damage control and visual-unload floor retention pass. A separate durable floor-removal probe changes the stored repository palette to air without publishing it. Server World physics and client World physics both continue reading the acknowledged grass floor, then the stored floor is restored. This proves version isolation, not completed live gameplay edit refresh. Requests to retire current support, close the physics manager or replace the session while the actor depends on it reject before mutation. After safe relocation and authority close, both role actors drain, all repository leases release and both worlds save/exit cleanly.

Historical failures are retained: [initial shared-pool exhaustion](evidence/cubic-role-physics-initial.txt), repaired by retrying only refused LOAD admission rather than increasing budgets; [successful pressure run](evidence/cubic-role-physics-backpressure.txt); [role network run with disconnect cleanup failure](evidence/cubic-role-network-final.txt), then [successful world/connection-loss cleanup](evidence/cubic-role-network-cleanup.txt). The latter observes37248 retained estimated bytes and clears them on the owner tick after the world disappears. [Earlier combined run](evidence/cubic-role-combined-final.txt) also passes, before final version/retirement hardening. Pure tests specifically keep accepted-PUT failure fatal, check ACK-before-owner-pump lookup, per-role/aggregate budgets, overflow and stale/non-mutating paths.

Current code also rechecks physics Forget admission against live support, defers a client Forget still needed by its predicted actor and performs controlled fatal teardown/disconnect. Dedicated peer-disagreement, timeout and injected physics-failure native tests remain unverified. Automatic interest/domain following, staged teleport/session handoff, live edit publication, column replacement, full simulation/content and performance acceptance remain open; this checkpoint does not complete the cubic milestone.

Built unpublished0.4.2 JAR SHA256: `6522ca982331ddf8a6910cb190f79db6154eaecd6ce7d6e2bf5b9ac14c38050a`. Public0.4.1 still hashes to `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`; no replacement release or save conversion occurred.
## December11 exact dynamic domains and automatic normal movement

Final command `gradlew.bat --no-daemon --console=plain --offline build runClientGameTest -PcubePhysicsSmoke -PcubeNetworkSmoke` passes: [cubic-dynamic-follow-final.txt](evidence/cubic-dynamic-follow-final.txt), BUILD SUCCESSFUL in2m33s.211 JUnit tests, zero failures/errors; eight new exact-domain tests and two demand/ownership tests cover gaps, exclusive faces, signed/int-extreme coordinates, bounded/immutable snapshots, nonrectangular demand order, invalid-request atomicity and owner-thread guards. Same exact1.21.11/JDK21/Windows environment. Timing includes compilation, startup, two worlds and shutdown; it is not aTPS/FPS benchmark.

After explicit support preparation, native survival input climbs the slab ramp, continues beyondX65 (outside the former fixed domain), reverses and returns at both elevations. Server physics/visual demand and client mesh center follow the actual player automatically. No test call manually advances the streaming center during these walks. The server confirms the return atX17.69315374878715, Z13.5 and Y9057/-10943, on ground and alive. Both role windows settle at125. The same fixture retains actual water contact, native void damage, invalid movement hold, ACKed-version isolation, current-support withdrawal rejection and visual-only shrink while125 physics memberships remain.

Final measured manager/storage observations:

| Value | High site after walk/return | Low site cumulative |
| --- | ---: | ---: |
| Physics/visual completed acquisitions per role | 320 | 640 |
| Physics/visual applied palettes per role | 320 | 640 |
| Physics retirements | 195 | 515 |
| Visual retirements after shrink | 319 | 639 |
| Physics admission deferrals | 54 | 58 |
| Visual admission deferrals | 74 | 92 |
| Unique repository cubes loaded/resident | 245 | 490 |
| Repository estimated resident bytes | 1289680 | 2579360 |
| Peak resident plus reserved bytes | 3374256 | 4663936 |
| Peak loader working reservation | 67108864 | 67108864 |
| Active leases after visual shrink | 126 | 126 |
| Client visual/physics memberships after shrink | 1 /125 | 1 /125 |
| Client combined estimated palette bytes | 692432 | 692432 |

Repository request/lease/write capacity remains256. Reacquisition counts exceed unique loaded cubes because the return walk requests retained cached data again; this does not prove disk eviction/reload. All claims/leases drain at shutdown. Managed charges exclude native columns, full process/native allocation and driver memory. Direct3000-query/site cube reads still add zero native column requests/loader admissions, but ordinary native player column activity remains; no column-free or20TPS/60FPS claim is made.

The final test compares tracked positions with the published native authority domain on1644 server ticks, checking both additions and retirements. Source refresh now occurs after the interest owner pump, preventing one-world-tick domain/source skew. [Initial dynamic run](evidence/cubic-dynamic-follow-initial.txt) also passed the full walk (2m27s) before the stronger continuous publication assertion. The final network fixture still passes role codec/ownership, replacement, respawn, teardown and combined accounting. Synthetic route screenshots are diagnostic geometry, not geographic aesthetics or final lighting validation.

Bootstrap/teleport feasibility evidence is separately recorded in [cubic-session-bootstrap-audit.md](evidence/cubic-session-bootstrap-audit.md). That bytecode audit proves saved positioning and native column tickets precede onPlayerConnect, and pending teleports do not suspend both server actor-tick paths. It does not prove implemented safe save bootstrap; that coordinator and native column removal remain required. The published0.4.1 JAR is unchanged. Built unpublished0.4.2 SHA256: `b1fc9ca8fdf57115174560decc30287e37c289eed2c839faad770be914c4efbc`.
## Prepared actor session: measured native runtime results

Command `gradlew.bat --no-daemon --console=plain --offline build runClientGameTest -PcubeSessionSmoke -PcubeNetworkSmoke` passed in1m25s: [cubic-actor-session-validation.txt](evidence/cubic-actor-session-validation.txt).220 JUnit tests, zero failures/errors, on the existing exact1.21.11/JDK21 Windows setup. This duration includes build, two diagnostic worlds and shutdown; it is not a gameplay performance benchmark.

The paired hold test deliberately blocks one required cube on a worker. During20 client test ticks the server advances20 ticks while actor age stays20. Server hold counters are23 outer world dispatches and23 playerTick calls. The client receives18 physics memberships/141104 estimated palette bytes and skips21 local actor ticks while held. The client/server remain alive in survival with no invulnerability, flying or noClip changes. Both native extreme destinations become grounded after HOLD/data/BIND/native-teleport-confirmation/RELEASE; the second handoff spans20000 vertical blocks. Final server hold counters for that transition are125/125. Explicit return to ordinary support, detach, acknowledged unload and End drain leases and pending wire claims; actual world saving/shutdown completes.

Negative gates prove an insufficient physics-role count rejects before hold/demand/generation mutation, and HOLD->RELEASE rejects at the client before side effects on the second transition despite an existing ready authority. Ten exact protocol3 envelope roundtrips and malformed action/identity/coordinate/length/truncation cases pass; existing transport replacement/role ownership and native player replacement without a coordinator pass.

Retained negative evidence: [initial hold failure](evidence/cubic-actor-session-initial.txt) found age increments outside the player tick override; the added outer world dispatch gates fix it. [World-gated run](evidence/cubic-actor-session-world-gates.txt) proved the holds but exposed an immediate server-ground assertion racing the incoming native movement packet. The final fixture waits boundedly for actual server ground state. [Earlier complete fence pass](evidence/cubic-actor-session-fences.txt) passed before the additional atomic admission and client phase negative gates. No full-process RAM/VRAM, TPS/FPS, saved bootstrap, respawn restart, real lighting or column-free claim follows from these fixtures.

The separate ordinary survival regression `build runClientGameTest -PcubePhysicsSmoke` also passes after installing the new hold mixins/protocol3: [cubic-actor-normal-regression.txt](evidence/cubic-actor-normal-regression.txt),2m57s. Both sites retain walking pastX65/return, slab stepping, static water contact, missing-support safeguards and cleanup.1615 native owner-tick comparisons verify domain publication. Ordinary native columns remain961 in the observed fixture; no column-elimination claim. Packaged unpublished JAR has five bundled dependency JARs and the environment-scoped client mixin resource, with no own test classes. Public0.4.1 SHA256 remains `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`.

### Timeout and actual disconnect cleanup

`build runClientGameTest -PcubeSessionFailureSmoke` passes in1m5s: [cubic-actor-timeout-cleanup.txt](evidence/cubic-actor-timeout-cleanup.txt). This opt-in diagnostic uses asynchronous packet delivery; ordinary cubeSessionSmoke/cubeNetworkSmoke retain Fabric packet synchronization. A required central cube is held on a worker beyond the3-second transition deadline. The actual completion fails with the timeout, the connection disconnects once with the original cause retained in the log, the world saves and the SERVER_STOPPED event fires. Accepted worker claims remain charged until the fixture releases that physical worker. Repository close then reports zero resident/reserved bytes, pending loads/requests/writes and active leases. Observed peak resident-plus-reserved charge2442928bytes, loader working reservation67108864bytes and60 loaded cubes; these exclude native columns/process/driver memory. The fixture separately asserts client palette/hold and server hold cleanup.

Retained failure evidence: [first timeout extension](evidence/cubic-actor-timeout-validation.txt) exposed a test observation racing the server HOLD receipt; it now waits boundedly for LOADING without weakening the assertion. [Synchronized disconnect attempt](evidence/cubic-actor-timeout-fences.txt) failed at Fabric's artificial network barrier (one in-flight packet, zero queued handlers), then disconnected/saved after the barrier watchdog. The separate asynchronous failure gate follows the harness's instruction to disable that barrier for this scenario; it does not establish synchronized-harness disconnect compatibility. [First asynchronous attempt](evidence/cubic-actor-timeout-asynchronous.txt) disconnected and saved but failed because AutoCloseable test-world close rejects an already disconnected world. The final fixture instead explicitly waits for the stopped-server event, returns to the title screen, and verifies physical cleanup. No production packet synchronization or gameplay assertion is disabled. Storage-fault injection and saved bootstrap/respawn remain unverified.

Final ordinary synchronized regression after the failure-path fix: `build runClientGameTest -PcubeSessionSmoke -PcubeNetworkSmoke` passes in1m, [cubic-actor-session-final.txt](evidence/cubic-actor-session-final.txt). This uses Fabric packet synchronization, with the opt-in failure scenario disabled. Exact protocol3 envelopes, roles, replacement/transport respawn, paired holds, atomic admission, premature-release rejection, both native teleport fences and graceful detach/End cleanup pass. The final unpublished JAR and220-test/package audit are recorded in [cubic-actor-checkpoint.json](evidence/cubic-actor-checkpoint.json): SHA256 `57cbaa8beeefaa102cb8939efd4608f94bd328933261a9ca9653e3b406b23b34`. No new public artifact or save conversion is produced.

## Native saved-player cubic bootstrap

First complete command `build runClientGameTest -PcubeBootstrapSmoke` passes in1m7s: [cubic-saved-bootstrap-quiescent-save.txt](evidence/cubic-saved-bootstrap-quiescent-save.txt). Exact Minecraft1.21.11/JDK21/Windows environment retained. Fabric packet synchronization stays enabled. The test creates one fresh Technical Foundation diagnostic world, persists complete125-cube windows at each site, closes the native world, explicitly selects the existing dataset, then actually reopens the saved player first at+9048 and later at-10952. It does not modify original launcher saves or present its synthetic floor as Neptune geography.

For each reopen, a gametest-only disk-read gate holds the required central cube. Native server admission age and local client age both remain0; observed server world/player hold counters are27/27 and client held-tick count20. Configuration, world ticks and the receiver continue while player simulation is held. Both reopens preserve actual saved velocity(0.015,-0.03,0.02), fall distance2.25, target position and survival abilities. The fixture deliberately freezes the exact save snapshot on both sides, waits for native teleport confirmation and terrain receipts, and then uses actual native saving; it does not edit player NBT. After admission, actual native World queries find the persisted floor and the client resumes alive on received physics.

At the readiness checkpoint each reopen reports22 disk-loaded cubes, zero regenerated cubes,190864 estimated resident bytes and2279632 peak resident-plus-reserved bytes; maximum loader working reservation is67108864bytes. These observations precede settling the full following windows and do not claim22 is the total view demand. Native cube repository claims/requests/leases drain to zero at shutdown. Normal native columns, rendering/lighting and total process/driver memory are not included. NoTPS/FPS or column-free claim follows.

Five metadata tests verify explicit publication/readback, refusal to replace a marker, invalid/oversized/unknown formats and sources, under-reserved profiles, manifest identity mismatch and concurrent-publisher exclusion. The suite now totals225 JUnit tests. Native configuration codec checks cover exact registry-independent UUID/token/definition and invalid/truncated input. The review found disconnect cleanup keyed to a replaced entity object; cleanup now matches admitted UUID and exact connection. A native reconnect-after-rejected-respawn fixture remains unverified.

Retained negative evidence: [initial build](evidence/cubic-saved-bootstrap-initial.txt) rejected an unavailable client configuration getter; the corrected code uses Fabric PacketSender.disconnect. [First native attempt](evidence/cubic-saved-bootstrap-first-native.txt) proved the high reopen/age0 gate, then correctly rejected an absent low-site record because the setup had persisted only immediate support. The fixture now waits for both full125-cube windows; the loader still refuses missing data. [Complete dataset attempt](evidence/cubic-saved-bootstrap-complete-dataset.txt) reached the high reopen but closed with active delivery/native teleport work, hitting Fabric's retained in-flight packet barrier failure. The passing fixture settles all deliveries, holds its exact save snapshot, waits for native confirmation and gives the closed connection cleanup ticks before reopening. It retains the barrier and every gameplay assertion. These are narrow diagnostic results; broader bootstrap fault injection, respawn, mounted/sleeping actors, Nether/End return and full saved components remain required.

Final combined command `build runClientGameTest -PcubeBootstrapSmoke -PcubeNetworkSmoke` passes in1m38s: [cubic-saved-bootstrap-final.txt](evidence/cubic-saved-bootstrap-final.txt).225 JUnit tests, zero failures/errors; Fabric packet synchronization remains enabled. The ordinary no-selector network world still passes transport, capacity/replacement, native player replacement, role ownership and disconnect checks. Both saved cubic reopens pass again. At the final high checkpoint,28 disk loads/216016 resident bytes/2304784 peak resident-plus-reserved bytes were observed; the low checkpoint remains22/190864/2279632. Both have zero regeneration and retain20 client held ticks at age0; server hold counters are28/28 high and27/27 low. Different checkpoint load counts reflect asynchronous progress at observation, not a fixed whole-window allocation. Shutdown assertions still drain all requests/leases/reservations.

The package audit is [cubic-saved-bootstrap-checkpoint.json](evidence/cubic-saved-bootstrap-checkpoint.json): unpublished JAR4517681bytes, SHA256 `c9bede02edb3286332d1d78f4f7fd3ac9feeea749edb69ba3901e69fa4569fc5`, five bundled dependency JARs, client-only mixin resource present, no own test classes. Public0.4.1 remains SHA256 `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. There is no new public release or save conversion.

## Same-world death and respawn

First complete native command `build runClientGameTest -PcubeRespawnSmoke` passes in1m33s: [cubic-respawn-before-hold-death.txt](evidence/cubic-respawn-before-hold-death.txt). Same pinned Minecraft1.21.11/JDK21/Windows environment; Fabric packet synchronization stays enabled. This is a fresh flat diagnostic world with independently requested cube floors, not final geography or a performance benchmark.225 JUnit tests remain passing; native fence codec coverage is separate from that count.

Three actual-death scenarios run: one high target with two native PERFORM_RESPAWN handler requests issued in the same owner call that constructs the session, then ordinary client request packets at high and low targets. The early requests are coalesced into one deferred admission before any replacement; closing is rejected before mutation, and the unfinished initial preparation completes exceptionally when the native replacement supersedes it. Distinct forced destinations X104/200/296 lie outside the old interest window and use native target resolution, including its Y+0.1 clearance. A required new cube is deliberately blocked on a loader for20 client test ticks. Each replacement remains age0 on both sides while the server advances20 ticks. Observed server outer/player hold counters are21/21 for the early high case and22/22 for both later cases. Client held counters reach at least20; ordinary survival abilities remain unchanged. A directly injected prior-token RELEASE is consumed without freeing the replacement.

After releasing the worker, each case completes data/BIND/native teleport confirmation/RELEASE and waits for actual server grounded state as well as the client. The same stream session1 survives all three replacements; stale controls do not reset its ordered receipts or source. The final real death uses a forced vanilla Nether destination. The new actor remains alive and connected there with no cube authority/hold, while old leases drain; the native world closes/saves cleanly and final repository pending requests/loads, leases and reserved bytes are zero. This proves outgoing Nether teardown, not cubic reentry from Nether/End or all respawn target mechanics.

Exact hook/caller facts and current limits are in [cubic-respawn-hook-audit.md](evidence/cubic-respawn-hook-audit.md). Source review caught a pre-Begin fence overtaking race and the alive-branch flag mutation; the death request now waits for application ACK at the native death callsite only. Stale identity is discarded before checking deadline; stop clears retained work, and close rejects a queued native request rather than dropping it. Direct synchronous PlayerManager calls before Begin, remote/retiring beds/anchors and crossworld cubic reentry remain unverified.

Retained negative evidence: [initial compile](evidence/cubic-respawn-build.txt) caught a client-class naming typo. [First native run](evidence/cubic-respawn-first-native.txt) caught the test expecting integerY instead of native forced-point Y+0.1. [Native-target run](evidence/cubic-respawn-native-target.txt) proved the age0 delayed hold but raced server ground reception. The fixture now waits boundedly for actual server ground without weakening that assertion. [Early admission run](evidence/cubic-respawn-admission-fences.txt) and [native grace run](evidence/cubic-respawn-native-grace.txt) tried to damage an actor after installing its hold; native ServerPlayerEntity.isInvulnerableTo consults canInteractWithGame, so the held actor correctly rejected it. The passing setup performs real damage/death first, then installs loading preparation and makes the immediate respawn request. No immunity/ability flag or damage behavior was changed to pass the test.

Final combined command `build runClientGameTest -PcubeRespawnSmoke -PcubeBootstrapSmoke -PcubeNetworkSmoke` passes in2m22s: [cubic-respawn-final.txt](evidence/cubic-respawn-final.txt).225 JUnit tests, zero failures/errors, ordinary Fabric packet synchronization enabled. The data-only normal transport/replacement world and both saved high/low reopens still pass under protocol4. Native fence codec checks prove exact32-byte session/token/UUID roundtrips plus malformed identity/truncated-field rejection. Same-world session8 survives all three prepared respawns; each delayed replacement stays age0 while the server advances20 ticks. Three deliberately injected old RELEASE controls are discarded without releasing the replacement.

Settled observations (cumulative within this fresh native respawn fixture):

| Observation | Early high | Client-request high | Client-request low |
| --- | ---: | ---: | ---: |
| Repository resident/loaded cubes |127|375|625|
| Estimated repository resident bytes |1385184|4032000|6720000|
| Peak resident plus reserved bytes |3469760|6116576|8808768|
| Peak loader working reservation |67108864|67108864|67108864|
| Active leases after settlement |250|250|250|
| Physics/visual visible desired memberships |125/125|125/125|125/125|
| Client combined estimated palette bytes |2688000|2688000|2688000|
| Pending transport messages/charged bytes |0/0|0/0|0/0|
| Cumulative acknowledged messages |254|1260|2266|
| Cumulative sent payload bytes |34076|102174|171060|

The first127 include two superseded initial acquisitions; these cache observations do not prove eviction or disk reload. Logical repository limit stays16MiB, maximum per-cube reservation1MiB, two32MiB loader claims and256 request/lease capacity; no budget was raised to mask transition pressure. Native columns, process/native/driver allocation, graphics memory and native packet overhead are excluded. Nether departure and final repository close drain all physical work/leases/reservations.

The final package audit is [cubic-respawn-checkpoint.json](evidence/cubic-respawn-checkpoint.json): unpublished JAR4525077bytes, SHA256 `e6630c92446b4bca593705cfd417925583645b37fb8458e021785cf54752dac5`, five bundled dependency JARs, client-only mixin resource, no own test classes. Public0.4.1 still hashes to `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`; no release/save conversion occurred. Full engine/content/performance acceptance remains open.

## December14 independent spawn preparation component (unreleased)

`build` passed in30s, followed by `build runClientGameTest -PcubeBootstrapSmoke` in1m42s; JUnit remains225 tests with zero failures/errors. Evidence: `evidence/cubic-spawn-preparation-build.txt` and `evidence/cubic-spawn-preparation-native.txt`. Minecraft1.21.11 actually instantiated the three new entity access/unload mixins. The component prepared exactly125 independent cube palettes plus49 native entity columns, and the test verified overlapping entity ownership, idempotent close and zero palette leases before runtime creation. The existing actual high/low player save/reopen, saved motion/fall state, pre-first-tick paired holds and final repository drain gate also passed. No source regeneration occurred on either reopen.

This is component validation, not configuration-stage ticket elimination: all initialTicketBypasses/refreshTicketBypasses/preservedEntityWaits counters are zero, and native spawn still loads49 terrain columns. Review corrected final-HIDDEN entity cleanup and failure/late-load terminal cleanup. Dedicated hidden-entity eviction, fault injection, exact startup binding and session lease transfer remain unverified. No final FPS/TPS/RSS/VRAM claim or new public release is made.

## December14 configuration-stage saved cube spawn (unreleased)

Final command: `build runClientGameTest -PcubeBootstrapSmoke -PcubeRespawnSmoke -PcubeNetworkSmoke`; passed in2m59s with225 JUnit tests, zero failures/errors. Full output is [cubic-spawn-configuration-final.txt](evidence/cubic-spawn-configuration-final.txt). The earlier focused configuration run passed in1m48s; its evidence is cubic-spawn-configuration-network-pump.txt. Both launch actual pinned Minecraft1.21.11/JDK21. These elapsed durations include build/game/fixture work, not geographic initialization or final TPS/FPS benchmarks.

| Saved reopen observation | Y +9048 | Y -10952 |
| --- | ---: | ---: |
| Pre-actor owner network pumps under controlled disk delay |20|20|
| Requested and eventually prepared independent palettes |125/125|125/125|
| Separately restored native entity columns |49|49|
| Initial native terrain-ticket call bypasses |1|1|
| Waiting-stage refresh call bypasses |1|1|
| Preserved native entity readiness wait |1|1|
| Actual native PLAYER_SPAWN load/refresh calls |0/0|0/0|
| Initial disk cube loads / regenerated cubes |125/0|125/0|
| Resident palette byte estimate at first live observation |655440|655440|
| Peak resident plus reserved bytes at that observation |2740016|2740016|
| Peak loader working reservation |67108864|67108864|
| Post-join controlled local hold ticks before runtime start |20|20|
| Server world/player held-tick counters at that point |21/21|22/22|
| Configuration identity maps and preparation owners after handoff |0/0/0/0|0/0/0/0|

A real saved native armor stand at ordinary Y52 is found by UUID in the native entity manager before player construction, then retains UUID/name/position after handoff. This proves preservation of a native saved entity through the49-column compatibility wait; it does not prove independent cubic entity persistence or extreme-Y nonplayer saving. Saved actor motion/fall state and age0 holds also remain exact. Hidden native entity reads retain HIDDEN tracking status, overlapping leases survive first close, and final hidden release is actually processed by native unload. Metadata cases cover missing/new-player positioning, Nether/End native-path preservation, absent rotation, wake-up SleepTimer, malformed/oversized/nonfinite/out-of-bounds coordinates and unsupported vehicle/sleep/pearl dependencies without NBT mutation. These classifier cases are not actual rejected-connection fault tests.

The initial unselected diagnostic world retains native spawn loading. A selected task-local flag is tested after map cleanup: a stale task fails closed instead of taking the native path. Configuration pins remain after native connection-map consumption and close only after the existing actor support/client ACK/native teleport/release handshake. First live runtime palette interests can still be streaming beyond required body/step support;22/26 active role leases at the first observations are not claimed as complete125-cube runtime windows. The test later waits for125 visible memberships in each role and final server shutdown drains all physical requests/reservations/leases. Native runtime columns/packets remain and native entity allocation, Java process/native/driver memory and VRAM are excluded from these logical palette charges.

Retained failures: cubic-spawn-integration-build.txt records two exact-API compilation corrections (handler has no getServer and manager.getWorld returns World). cubic-spawn-configuration-first.txt records a test-only overloaded addTicket injector mistake, corrected with its full descriptor. cubic-spawn-configuration-overloads.txt reached the real selected cube wait but its release observer used world ticks; the integrated server was paused and only network IO advanced, so the artificial20s disk gate expired and Minecraft controlled-disconnected. The game stopped and the harness subsequently timed out opening that failed world. The corrected fixture observes owner network pumps and keeps its separate post-admission20-tick paired hold gate. Production simulation/networking does not contain these gates and ordinary Fabric synchronization stays enabled. Real clock-expired configuration timeout, disk corruption/failure, intermediate disconnect and shutdown-race injection remain unverified.

Bytecode evidence cubic-load-stage-bytecode.txt, cubic-player-stage-bytecode.txt and cubic-configuration-bytecode.txt was regenerated from the exact pinned1.21.11+build.6 named common JAR, SHA256 `cfceb20ecd64cb3628c51efee36de8ec7d44e7bf0ef1d4904d2e3d0bcc4b291e`. A first-match cache lookup initially selected the older1.21.10 JAR; that evidence lookup was corrected. Actual build/game compatibility is proven by the pinned1.21.11 launches above.

Package audit [cubic-spawn-configuration-package.json](evidence/cubic-spawn-configuration-package.json): unpublished0.4.2 JAR4553636bytes, SHA256 `0705559aa1a22b47525b6dde1165dbdc23172022fe1497c469b5ec30510caa86`, five bundled dependency JARs and no own gametest classes/resources. Public0.4.1 still hashes to `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. No user save/profile, release artifact or deleted JAR was changed. All broader full-engine/content/performance acceptance remains open.

## December14 startup fault recovery and packet close ownership (unreleased)

Final exact1.21.11/JDK21 commands pass: `build runClientGameTest -PcubeBootstrapSmoke -PcubeRespawnSmoke -PcubeNetworkSmoke` in5m18s ([synchronized output](evidence/cubic-packet-close-entity-publication.txt)), then `build runClientGameTest -PcubeBootstrapFailureSmoke` in1m20s ([fault output](evidence/cubic-bootstrap-failures-final.txt)). Existing JUnit reports total225 tests, zero failures/errors, with up-to-date tasks reused where applicable. Failure mode alone explicitly disables Fabric packet synchronization for expected disconnect; the ordinary regression preserves it. The preceding repaired fault run also passed in2m8s (cubic-bootstrap-failures-network-owner.txt).

Each fault uses a fresh workspace-only copy of a synthetic world with125 persisted palettes and an actual saved player at Y9048. It starts the native loader, allows only the same experimental/backup prompts as Fabric's normal world helper, and expects disconnect without constructing a ServerPlayerEntity. The complete level.dat Data.Player compound must equal its saved original after failure and before retry. Owner-thread disconnect observations assert the preparation is closed, completed leases and entity pins are released, and all identity/preparation counts are zero before repository shutdown. Client disconnect captures accepted physical claims before releasing the test latch; late work then drains before SERVER_STOPPED. All three same-root retries reach LIVE survival with their real cube floor.

| Final fault observation | Read IOException | Real10s configuration timeout | Explicit pending-read cancellation |
| --- | ---: | ---: | ---: |
| Observed owner network pumps after read entry |2|200|21|
| Still-pending physical loads at client disconnect |0|2|2|
| Still-reserved resident bytes before latch release |0|2097152|2097152|
| Active leases after disconnect owner cleanup |0|0|0|
| Final physical pending loads/requests/leases/reservations |0/0/0/0|0/0/0/0|0/0/0/0|
| Configuring/accepted/task/preparation owners after cleanup |0/0/0/0|0/0/0/0|0/0/0/0|
| Constructed actors during failed start |0|0|0|
| Entire saved player NBT unchanged |yes|yes|yes|
| Native spawn terrain ticket calls |0/0|0/0|0/0|
| Pending transport messages at recovered-world rapid close |4|4|4|
| Charged transport bytes at that close |283008|315840|315840|
| Visible physics cubes at close, out of125 desired |13|16|16|
| Transport connections/messages/charged bytes after close |0/0/0|0/0/0|0/0/0|

The timeout reason is exactly Neptune cube configuration timed out; the test measures elapsed time from the configuration event, not the later disk-read entry. IOException is deliberately injected into actual CubeFileStore.read so native repository/future/configuration error propagation runs; this is not a disk-corruption test. Cancellation is server-side disconnect during accepted IO. Final shutdown, player data and subsequent world startup are actual native observations. Reservation figures are logical enforcement values, not Java process/native/driver memory or VRAM measurements.

The rapid-close test found a real production bug: native ClientConnection.send queues packets if already closed, retaining packet/listener without completion. The original recovery succeeded, but opening the next world crashed the startup guard with Previous cube encoding reservations have not been released (cubic-bootstrap-failures-prompts.txt). The repair submits on the actual channel event loop with an in-loop open/cancel check, retains queued/in-flight physical ownership through discard/native callback, and adds a bounded five-second genuine charge-drain wait after encoder shutdown. The guard remains and no charge is reset to fake completion. See [native ownership audit](evidence/cubic-packet-ownership-audit.md).

Retained unsuccessful attempts: cubic-bootstrap-failures-first.txt accidentally ran default height/geography gates because the new opt-in flag was absent from their skip lists, then its direct loader waited at an experimental-world prompt. That run did pass the old4064-height/native content and geographic checks, selecting OpenCL gfx1101 with recorded geographic initialization4185.6176ms; cold exploration reported10075ms and4406ms behind warnings. It is not expanded-cube performance evidence. Prompt handling and test selection were corrected. cubic-bootstrap-failures-prompts.txt subsequently passed read-error preservation/recovery, then exposed the genuine packet-charge bug above. cubic-packet-close-regression.txt passed networking and pre-actor restore but asserted world.getEntity immediately after actor release; the entity had restored into native storage before construction while tracking remained HIDDEN. The final test waits boundedly for actual tracking and retains exact UUID/type/name/Y checks. It observes initial loaded UUID/HIDDEN/pending-unload state and exact tracking publication after51 ticks at+9048 and89 ticks at-10952. This is a native tracking-timing distinction, not permission to ignore a missing entity.

The final synchronized run includes12 native running-behind warnings, up to3720ms behind, plus encoder admission deferrals, and is slower than the earlier2m59s checkpoint. The warning reports accumulated lateness, not a sampled per-tick duration; its exact cause is not isolated by this run. It does not establish20TPS/60FPS or absence of stalls. Native runtime columns, independent entity saves, automatic meshing and actual lighting, full geographic cube generation, unsupported saved components, ready-stage/partial-play shutdown fault injection and all remaining amended content/performance/release gates stay open. The new tests are separate from the unchanged prototype's manual fixture geometry.

Package audit [cubic-packet-close-package.json](evidence/cubic-packet-close-package.json): unpublished JAR4555645bytes, SHA256 `c78131cb221f1efcac0f33ef9eb8be940c722b925da8755c00d22b602edc28c2`, five bundled dependencies, channel accessor present and no own gametest classes/resources. Public0.4.1 remains SHA256 `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. No original launcher saves/profiles or release JARs were modified; four user-deleted release artifacts remain unstaged/unrestored. No full milestone/product completion or new public release is claimed.

## December14 bounded independent lighting (unreleased0.4.2)

Final gate: Java21/offline Gradle `build geographyToolsJar runClientGameTest -PcubeLightSmoke`, ordinary Fabric synchronization retained. [Final native log](evidence/cubic-light-final.txt) reports BUILD SUCCESSFUL in1m12s.235 JUnit tests pass with zero failures/errors, including10 CubeLightEngine cases. Unit coverage includes full signed coordinates/alias rejection, water attenuation, opaque emission, exact paired face masks, finite roof side lighting, immutable input/removal versions, queue/admission bounds, exterior validation, bottom-face direct-sky cutoff and opposite-order neighboring fields against a common known exterior. These tests do not establish dynamic whole-world seam acceptance.

The native fixture places actual roofs, leaves, glass, contained water, complementary stone slabs, torch and opaque glowstone. A48x48x48 region contains110592 cells. Every actual stored SKY and BLOCK value matches the new independent solver:221184 comparisons. Removing glowstone also changes its opacity; after native light settles, a fresh version4 solve passes another221184 stored-light comparisons. The earlier source1 field remains unchanged. Exact1.21.11 named Minecraft optics were used; no packed long block key or native light storage is used for expanded-Y fields.

| Final native observation | Measured value |
|---|---:|
| Native optics capture on owner |984.6452ms|
| Initial reference numeric solve |37.7966ms|
| +9048 immutable fixture preparation/capture |95.6310ms|
| +9048 numeric solve |14.1781ms|
| -10952 immutable fixture preparation/capture |44.9953ms|
| -10952 numeric solve |11.1543ms|
| After emitter/opacity removal numeric solve |3.9455ms|
| Logical working reservation per solve |1141760bytes|
| Initial reference peak queue |107593 cells|

Independent125-cube palette fixtures at each extreme translate the same test geometry, using native reference exterior values translated into their signed coordinates. Both fields match the complete reference. Each then feeds the actual native render-region halo and native CPU block/fluid mesh:3 layers,3248 vertices,4872 indices,103936 vertex bytes,267 model blocks and150 fluid blocks. Actual UV2 sky values span144..240, with maximum block light240, at both elevations. These are real block/water vertex lightmap checks, not GPU draw/screenshot or final generated-landscape acceptance. The old geometry renderer has separate GPU evidence; this gate does not combine it with automatic gameplay activation.

Standalone [headless result](evidence/cubic-light-headless.json): `java -Xmx64m -cp build/libs/neptune-geography-tools-0.4.2-cubic-foundation.jar dev.neptune.benchmark.CubeLightBenchmark evidence/cubic-light-headless.json` succeeds without Minecraft. A synthetic known-boundary roof/water/opaque-emitter case uses110592 cells per solve at9048/-10952;3 warmups per elevation,10 measured solves total. Minimum5.163900ms, mean10.066080ms, maximum14.442200ms; logical working1141760bytes, estimated output residency225280bytes, peak78848 queued cells, repeat/height checksum23442413. Actual maximum heap67108864bytes. This measures numeric solve only, excluding caller data capture, Minecraft/world residency, persistence, streams, meshes and GPU. It establishes no game memory/FPS/TPS target.

Retained earlier successful runs: [first build](evidence/cubic-light-build-first.txt),32s with the first8 light tests/233 total; [initial native gate](evidence/cubic-light-native-first.txt),1m16s before the second water fixture/vertex assertions; [vertex gate](evidence/cubic-light-native-vertices.txt),1m7s with water geometry and actual UV2 assertions before the final edit-recompute test. Their timings differ; final values above come from the final gate, not selected best samples. The final native log includes a3431ms running-behind warning during setup. Its accumulated lateness is not an isolated per-tick or light capture measurement. The capture costs require amortization/frozen optics before live integration.

[Package audit](evidence/cubic-light-package.json): unpublished source JAR4574827bytes, SHA256 `aeda619e84e21155e1bfc5d8450fb2c0f0c9e533ef523192a292436825a0bbfd`, five bundled Fabric API/LWJGL/native/OpenCL dependencies, engine/native optics classes present, no own gametest classes/resources. Public0.4.1 remains SHA256 `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. No release JAR, original launcher save or profile was changed; four user-deleted release files remain unstaged/unrestored.

Remaining: automatic light source/boundaries, versioned bounded publication/cache, cross-region invalidation, light persistence/network/gameplay hooks, automatic mesh activation, native runtime column replacement, amended geography and all broader V1 simulation/content/performance/release gates. No milestone or product completion is claimed.

## December14 frozen optics and computed-light GPU path

[First worker gate](evidence/cubic-light-worker-first.txt): offline Java21 `build runClientGameTest -PcubeLightSmoke` passes1m15s with235 unit tests. NativeCubeLightInput.prepare captures required immutable palette references and explicit boundary values; expensive native optics and numeric solve run on the bounded worker. At each extreme, a controlled worker latch remains pending while actual native world time advances. Preparation also rejects missing support, mismatched snapshot keys and a working budget one byte below its full charge. Clearing/mutating the original source map after preparation does not change the solved result. The snapshot source itself is immutable by contract.

[Final combined gate](evidence/cubic-light-worker-mesh.txt): `build runClientGameTest -PcubeLightSmoke -PcubeAsyncMeshSmoke` succeeds1m38s with235 JUnit tests, zero failures/errors, ordinary Fabric synchronization retained. The exact native stored-light initial/edit-removal checks still pass442368 SKY/BLOCK comparisons in total. Signed high/low optics match that oracle and actual native CPU block/fluid vertex lightmap values still pass.

| Final48-cubed observation | +9048 | -10952 |
|---|---:|---:|
| Owner reference preparation only |0.0958ms|0.0829ms|
| Worker native optics extraction |18.4387ms|19.0430ms|
| Worker numeric solve |8.1189ms|4.1787ms|
| Total logical numeric+snapshot/map charge |1882912bytes|1882912bytes|
| Retained support cubes |125|125|
| Fixture construction/known boundary/preparation/negative checks combined |21.5563ms|51.0813ms|

The fixture-total row includes synthetic construction and native oracle boundary reads; it is deliberately separate from fast preparation of already available independent palettes. The live-World reference capture still costs935.8591ms and remains owner-only; it is used for validation, not placed in the production mesh worker. Initial reference solve15.2011ms; removal recompute4.5511ms. The first worker gate had preparation1.0842/0.1579ms and worker capture55.5469/21.6904ms; timings vary with warm state, and those earlier values are retained rather than omitted.

The async renderer fixture first holds its original reference-light job to verify heartbeat/cancellation/retired ownership. Its replacement uses activateComputed: the owner supplies explicit known synthetic boundary values, while existing mesh workers extract optics, solve18-cubed light and mesh actual native block/fluid geometry. Before boundaries become known, a real missing-exterior case has0 submitted/cached/GPU meshes and0 retained CPU bytes after the old job drains. It safely defers. This does not infer exterior values from unknown terrain.

| Computed-light renderer observation | Final measured value |
|---|---:|
| Initial published/empty computed meshes |2/7|
| Computed builds after native resource reload |18|
| Peak global jobs |2|
| Peak logical build reservations |101021280bytes|
| Owned logical GPU buffers while visible |143360bytes|
| Maximum18-cubed optics capture |26.5350ms|
| Maximum18-cubed numeric solve |11.5582ms|
| Maximum combined worker build |48.5131ms|
| Maximum single GPU upload |7.1008ms|
| Build/GPU bytes after Forget |0/0|
| Pending jobs/ready/global claims after Forget |0/0/0|

Native resource reload reconstructs the same two nonempty GPU meshes and seven empty entries, preserving configured upload count per tick. Actual Forget removes geometry and releases input/build/GPU ownership while the session remains active; missing palettes defer with no air fallback. A saved [computed-light native GPU screenshot](evidence/screenshots/cubic-light-worker-async-high.png) was visually inspected: it shows only the deliberately tiny stone/water/vegetation fixture at high Y. It is not geographic terrain, a final lighting appearance review or a whole-world preview. The computed-GPU fixture is high-Y; both signed extremes are independently covered by the full optics/CPU vertex fixture. No new low-Y GPU claim is made here.

[Exact worker API audit](evidence/cubic-light-worker-audit.md) confirms this specific immutable native palette/cached optics path avoids mutable lazy VoxelShape.getFace caches and live World access. Review found no new admission/release or stale-publication defect. Existing session/key/resource epochs fence results, but exterior changes still require explicit candidate invalidation; no independent boundary epoch is implemented. Logical charges exclude process RSS, JVM/native shape scratch and fence-retained driver memory. The7.1008ms upload exceeds the2ms soft target; capture relocation does not establish20TPS/60FPS. The native run contains two accumulated running-behind warnings2133/2252ms during setup; their causes are not isolated as per-task latency.

[Standalone tools rebuild](evidence/cubic-light-worker-tools.txt) passes10s. Its fresh64MiB-heap [numeric benchmark](evidence/cubic-light-worker-headless.json) passes with10 measured solves, min3.849800ms/mean5.398080ms/max8.622200ms, checksum23442413, logical working1141760bytes and estimated output225280bytes. This is the same numeric-only case with unchanged algorithm; it is not evidence of a solver speedup from moving capture or a complete game memory target.

[Package audit](evidence/cubic-light-worker-package.json): source JAR4582225bytes, SHA256 `1791c493450d4ddea97bb6c784085d6621a8183c0c4d0edc43f45b9085ba5457`, Prepared/computed mesh API classes present, five bundled dependencies, no own gametests. Public0.4.1 SHA256 remains `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. No original launcher world/profile, public release or user-deleted JAR was changed.

This completes the frozen optics path and explicit computed-light renderer integration. Automatic world-owned activation, geographic/direct-sky/exterior source, dynamic light persistence/stream/cache/gameplay hooks, amended geographic cube generation, runtime column replacement and all remaining V1 requirements remain open. No complete milestone/product or release readiness is claimed.

## December15 expanded cubic geography — algorithm12, relief revision3

The final [revision3 log](evidence/cubic-geography-revision3.txt) records offline Java21 `build geographyToolsJar geographyCorrectness cubicGeographyBenchmark geographyPreview` passing1m7s on actual OpenCL gfx1101.241 JUnit tests pass with zero failures/errors, including6 new profile/regression tests. This is a separately versioned geographic model for independent cubes; Normal worlds still use the4064 column engine. No Minecraft version change or automatic save conversion is introduced.

Before editing, the compiled prior tools JAR produced [legacy fingerprints/sample hashes](evidence/cubic-geography-legacy-before.json). The final tools JAR reproduces [the identical evidence](evidence/cubic-geography-legacy-after.json):3 seeds,16605 full15-field samples each,49,815 samples/747225 integer values in total, including a retained coast transect. Tests retain those literal hashes/fingerprints. This is sampled legacy equivalence, not exhaustive whole-world equality. The actual legacy GPU gate also passes5 seeds/2515575 values, zero mismatches, and selected-backend tile persistence reopened on CPU with an exact adjoining tile edge. Final legacy CPU host2366.151ms, selected host47.710ms, kernel23.122ms; these totals are bounded geographic compute, not chunk throughput.

The expanded [revision3 result](evidence/cubic-geography-revision3.json) passes12790626 exact integer comparisons. For each of3 seeds it compares the full489x489 geographic grid at512-block spacing, a legacy kernel branch, every field of a246x246 climate/thermal/drainage lattice at1024 spacing, and two16x16x16 geological volumes atY9040 and-10960. Explicit opencl mode requires an actual device and fails if the backend falls back. All observed computations stayed on gfx1101. Global plan construction is CPU; geography/climate/geology use the selected backend; drainage and coarse ice flow remain CPU.

| Seed | Sampled floor Y | Sampled peak Y | Ocean area | CPU global host | Selected global host | GPU kernel | Transfer |
|---|---:|---:|---:|---:|---:|---:|---:|
|1313165396|-10215|8712|74.6354%|3566.6756ms|18.3362ms|9.03724ms|2.28892ms|
|177|-10661|8761|74.6446%|3407.5629ms|17.7866ms|9.17288ms|2.98064ms|
|-123456789012345|-10877|8602|74.7124%|3406.5421ms|14.3239ms|8.84816ms|2.46252ms|

These are coarse sampled extrema; configured sea48/peak ceiling9048/floor limit-10952 and storage bounds-12288..12287 remain the targets. None of the sampled points hits the upper terrain ceiling. Per-global-batch device buffers are14355052..14355196bytes, excluding program/driver/graphics residency. The coarse landscape payload is2420640bytes with conservative working estimate24523264bytes; runoff equals outlet runoff for all3 seeds. Coarse glacier routing passes its mass-budget invariant, with4453..8560 icy cells and estimated working21618496bytes. These datasets do not allocate block-resolution world arrays or all Minecraft cubes.

The six new unit tests cover explicit profile bounds/seed retention, legacy Gson without the new flag, immutable captured legacy hashes, opposite-order expanded samples and continental/plate identity, expanded climate/drainage/glacier snapshot reopen, cubic-versus-column geographic manifest rejection without replacement, adjoining tile edges, and4096-element geology requests at both extremes. Regional erosion's profile ceiling is checked against an8500-block sample so the old sea+1950 clamp cannot silently return. Glacier sorting uses the configured vertical range rather than a4064-entry fixed array. The geology test proves bounded numeric requests; it does not assemble native cubes.

Visual/measurement feedback changed the implementation. [Initial build](evidence/cubic-geography-build-first.txt) passed1m9s. [Initial GPU data](evidence/cubic-geography-gpu.json)/[log](evidence/cubic-geography-gpu.txt) passed1m with70.16..72.94% ocean, but the [before-coast image](evidence/screenshots/cubic-geography-before-coast.png) showed broad detail-noise island speckling. Mountain support had also widened other boundary effects. Cubic-only sign preservation, separate mountain support and a reduced ridge severity bias corrected that. The earlier invocation [cubic-geography-gpu-first.txt](evidence/cubic-geography-gpu-first.txt) failed at Gradle argument parsing (`Task '.json' not found`); quoting the property fixed it, with no compilation/GPU work in that failed invocation.

The next [coast-corrected draft](evidence/cubic-geography-final.json)/[log](evidence/cubic-geography-final.txt) passed1m7s but retained oversteep coastal scaling. Widening the coast transition then triggered the unchanged coverage gate: [wide-coast failure](evidence/cubic-geography-wide-coast.txt),1m2s, third seed167244 ocean samples out of239121 (below70%). The old interpolation spread dry volcanoes across shallow foundations. Revision3 replaces it with depth/radius cone geometry, preserving continuous underwater foundations and integer precision, and includes a relief revision in fingerprints so draft data cannot be silently mixed. No coverage assertion was weakened.

The final [atlas ZIP](evidence/cubic-geography-revision3-atlas.zip),1299563bytes, includes all geographic PNG layers, interactive local HTML, both transects/CSVs and measured preview JSON; it excludes dataset caches. The [elevation map](evidence/screenshots/cubic-geography-revision3-elevation.png) and [central transect](evidence/screenshots/cubic-geography-revision3-cross-section.png) were visually inspected. [Independent CSV slope calculation](evidence/cubic-geography-coast-slopes.json) reduces the maximum adjacent rise touching land on that one transect from5.2612:1 to1.0879:1. Its remaining overall maximum3.3429:1 is submerged trench terrain. This is one512-sample transect, not whole-world slope or visual acceptance; the plot also uses different horizontal/vertical scales. [Final CSV](evidence/cubic-geography-revision3-cross-section.csv) retains actual block coordinates/heights.

[Final preview measurement](evidence/cubic-geography-preview-revision3.json): plan456.2476ms, geographic tile initialization256.7862ms, image export521.442ms.16 tiles generated,15975360 peak resident bytes,24356256 peak logical work,3992803 stored bytes,1006360 peak per-tile device buffer bytes. Post-run JVM heap254947560bytes with1073741824-byte maximum is a snapshot, not peak RSS or total system memory. The atlas shows base geographic fields; regional erosion, drainage, glaciers and complete biome/habitat overlays are not rendered there.

A separate [actual Minecraft regression](evidence/cubic-geography-native-regression.txt) passes3m8s: exact1.21.11 dimension codecs still accept4064 and reject invalid ranges; extreme blocks/networking/entities/contained fluids/inventory/template saves and reopen pass; actual Normal geographic terrain and natural snow/crevasse/moraine fixtures survive reopen. It also checks existing53 blocks/84 recipes and underground resource/reference fixtures. This run preceded cubic-only coast tuning; final legacy hashes and GPU parity remain unchanged. It is intermediate column-world evidence, not expanded Minecraft cube acceptance. Four accumulated behind warnings reach3148/2811/8787/5916ms during the run; no stable20TPS/60FPS claim follows.

[Package audit](evidence/cubic-geography-package.json): unpublished source JAR4590899bytes, SHA256 `4b99d5a00d10c1612a68b03b19727553e121b556d6b4a18eabceacf9a0fda829`, five bundled dependencies, no own gametests. Public0.4.1 remains SHA256 `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. No original launcher save/profile, public release or user-deleted JAR was changed.

Remaining product work: real native geographic cube assembly with bounded vertical requests, production exterior/direct-sky source and automatic world-owned meshing, runtime column replacement, complete edits/components/entity/tick/fluid/light persistence/simulation, amended climate/PET/volumetric habitats and all revised mobs/content/structures/weather/performance/release requirements. No full milestone or product completion is claimed from these maps or compute gates.
The9040..9055 geology probes lie above these sampled peaks, so they also exercise known-empty upper sky. They are not evidence of non-air native peak blocks at9048. Actual high terrain/biome/surface assembly and its geology coverage remain required in the native cube-source gate.
## December15 real geographic native base-cube source

[Final build](evidence/cubic-geographic-source-final-build.txt): offline Java21 `build geographyToolsJar` passes35s,243 unit tests with zero failures/errors. [Focused native source gate](evidence/cubic-geographic-source-native-regional.txt): `build runClientGameTest -PcubeGeographySmoke` passes1m8s with ordinary Fabric synchronization. The test opens an isolated technical world for native registries and generates independent geographic palette records outside its native columns. It is not a playable-world activation or renderer acceptance test.

Source discovery uses immutable actual expanded geography, not hand-placed floors. Selected high XZ[-6240,88992] has refined elevation8642, glacial bed8584 and ice surface8665; selected deep XZ[-24672,-13408] has seabed-10002 and sea48. The model uses a512-block coarse global lattice plus16-block regional erosion and block-scale geographic/surface sampling; spacing is included in cube identity.13 requested cubes cover both real surfaces and adjacent/vertical neighbors,9048/-10952 intervals, uniform ocean water, bottom and upper headroom. [Actual definition](evidence/cubic-geographic-source-definition.json) retains250000-square dimensions, min-12288/height24576/sea48 and a backend-independent geographic-base-v1 fingerprint.

| Native source result | Measured value |
|---|---:|
| Requested/generated cubes per backend |13|
| Exact block states compared CPU/selected |53248|
| Exact native biome entries compared |832|
| Solid/water/air states across those palettes |26357/13323/13568|
| Mud states in this steep-site fixture |0|
| Geology voxels per source call |4096|
| Selected backend |OpenCL: gfx1101|
| Maximum selected geology device buffers |28672bytes|
| Maximum selected generator call |99.9116ms|
| Maximum CPU reference generator call |196.4229ms|
| Cached columns/surfaces/footprints after gate |2752/1024/4|
| Default logical terrain-cache limit |7340032bytes|
| Selected regional tiles generated |2|
| Selected regional peak resident/work/device bytes |33800/1898692/595960|

All selected requests are admitted before their futures are collected, exercising the repository's two-worker execution. The reference repository requests the same keys serially in reverse order, with separate CPU regional storage and caches. Every resulting block state and biome entry matches. Two actual reopen cycles load persisted records with zero generator calls; the second retains a durable diamond-block test marker, and the prior immutable generation snapshot remains unchanged. Only the13 requested cubes are persisted. This is bounded native palette generation/save/edit acceptance, not entities/BEs/ticks/light/full-world save acceptance.

[Storage measurement](evidence/cubic-geographic-source-storage.json):13 native records total3588bytes after edit/reopen; the real uniform-water record is190bytes and the top-sky record168bytes, including their record envelopes. These figures exclude geographic models, manifests/locks, filesystem allocation, other components and whole-save size. Native palettes supply compact uniform storage without allocating the full vertical world. The thirteen-cube generation timings have different request orders/cache warm states/concurrency; they are maxima, not a controlled CPU/GPU speedup benchmark or proof of20TPS/60FPS.

The pure GeographicTerrain test uses a retained actual revision3 mountain site, compares cold point sampling with bulk/overlapping regions, changes cache limits, forces eviction and verifies copied context immutability. A new erosion test conserves mass over an explicit9048..-10952 request while retaining the old constructor's rejection of that range. Limits.forBudget keeps valid smaller geography cache configurations usable; the final build tests the1MiB derived limit. Existing default limits remain7MiB. These are logical cache reservations, not JVM/native RSS measurements.

The [first combined native attempt](evidence/cubic-geographic-source-native-first.txt),3m22s, passes the standard height/content/fluid/entity/inventory/template/network save/reopen and Normal geography/natural-surface reload gates, then fails source preparation with `Erosion heights outside supported range`. Regional erosion had retained a hidden +/-4096 validator; it now receives explicit cubic bounds, preserving the seven-argument legacy validation unchanged. CPU/OpenCL thermal arithmetic itself did not change. [Initial build](evidence/cubic-geographic-source-build-first.txt) had passed57s before the new native path reached that validator. [Next build](evidence/cubic-geographic-source-native-erosion.txt),36s, correctly stops at a new unit test using a stale pre-revision3 mountain coordinate. The test now uses the recorded revision3 location[19896,-64072], aligned to a16-square footprint, keeping its height assertion. No failing assertion was removed or weakened. The successful focused flag skips standard legacy worlds only for that diagnostic; ordinary tests remain enabled.

[Legacy habitat regression](evidence/cubic-geographic-source-habitat-regression.txt): standalone tools packaging plus `runClientGameTest -PhabitatSmoke` passes2m42s after the shared sampler/block-rule refactor. Jungle/desert/taiga/deep-ocean each compare9363456 full-height block states in reverse against forward generation,37453824 comparisons total, with identical atomic candidate catalogs and zero invalid plants. Retained log counts: jungle960 logs/3047 plants (2897 vines), desert77 plants, taiga388 logs/119 plants, deep ocean1003 aquatic plants. The rocky-taiga negative planting control remains. This is the existing column engine regression, not cubic feature placement; the new source still lacks those feature passes. Accumulated running-behind warnings reach10631/8623ms during the habitat test, and8217ms in the earlier combined standard run. These do not establish frame/tick targets or an isolated per-task cause.

[Package audit](evidence/cubic-geographic-source-package.json): unpublished source JAR4608512bytes, SHA256 `1a4b1ca1291709268df3ca1f698dbb822d1b563753c2480b2bb2e838dfe70a48`, real geographic generator/shared sampler present, five bundled dependencies, no own gametest classes/resources. Public0.4.1 remains SHA256 `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. No original launcher save/profile, public release or four user-deleted JARs were changed.

The source is base geography/geology/snow/ice/water only. Cubic cave/ore, vegetation and structure passes, volumetric habitats, automatic world-owned light/render/physics/source activation, complete component simulation/persistence and all revised content/performance/release requirements remain required. The user reviewed the atlas during this work; more varied continental geometry and irregular boundary/trench paths are recorded in SPECIFICATION.md/REQUIREMENTS_UPDATE.md as the next geography revision. Current morphology is not accepted by the compute/storage results. No full milestone or product completion is claimed.

## December15 continental morphology13/relief5 (unreleased source checkpoint)

[Final build/reference/device/preview log](evidence/cubic-morphology13-r5-verified.txt): build and245 JUnit tests pass, zero failures/errors; tools packaging, strict OpenCL cubic benchmark, legacy geographic correctness and global atlas pass in1m33s. Actual device is gfx1101. The revised boundary test samples inverse-mapped paths and checks actual classified boundary distance<=4 blocks, with kilometre-scale bending;6000 signed-coordinate samples verify exact continental/plate inverses. Existing literal legacy fingerprints/sample hashes remain unchanged. [Raw three-seed measurements](evidence/cubic-morphology13-r5.json) contain12790626 exact expanded/legacy/landscape/geology value comparisons with zero mismatches. Separate legacy correctness compares2515575 values, zero mismatches, including persisted backend switching and adjacent-tile edges.

The global geographic sample grid is489x489 at512-block spacing. Component analysis uses four-neighbour connectivity; major land means>=64 cells, enclosed water>=4 cells. It operates on resulting elevations, independently of the continental control construction. Counts include large volcanic islands and are not configured continent counts. Moment-axis ratios are raster covariance ratios, not guaranteed coastline realism.

| Seed | Ocean fraction | Sample elevation range | Major sampled land components | Four largest areas (square km) | Four largest moment-axis ratios | Enclosed water components |
| --- | --- | --- | --- | --- | --- | --- |
|1313165396|0.747747|-10952..8802|4|5194.9 /5106.8 /4937.2 /402.4|1.77 /2.65 /1.45 /2.26|2|
|177|0.747120|-10898..8857|4|8355.1 /3214.4 /2415.1 /1642.9|2.09 /1.34 /2.58 /3.98|4|
|-123456789012345|0.746739|-10539..8804|3|11150.6 /3823.1 /654.6|1.70 /2.82 /6.77|4|

Each seed has one sampled component carrying multiple continental memberships alongside separate landmasses. This proves measured examples of connectivity and differing proportions, not a calibrated global frequency or full visual acceptance. Sampled enclosed water ranges include a3594-cell basin in the first seed and8988-cell basin in the negative seed, approximately942 and2356 square km at this grid spacing. Some continents intersect the finite border. No resolution-independent component/neck-size claim follows.

Global CPU reference host times are4792.549..5273.781ms; selected backend host19.379..21.997ms; GPU kernel13.167..14.150ms; combined transfers2.455..2.711ms; recorded device buffers14354816..14355848bytes. CPU plan construction is2576.208..2634.484ms. These are single geographic batch measurements with their actual warm states, not a controlled gameplay speedup, complete initialization, total RSS/VRAM, chunk throughput or TPS/FPS claim.

[Final actual Minecraft gate](evidence/cubic-morphology13-r5-native.txt): build and focused cubeGeographySmoke pass49s with ordinary Fabric packet synchronization. The isolated technical world supplies native registries; the actual revised source generates12 distinct independent cubes and compares49152 native states/768 biome entries against reverse-order CPU, including concurrent selected requests, two real disk reopen cycles and a durable edited marker with zero regeneration on reload. The existing13 requested sites deduplicate to12 keys because the discovered deep surface shares an explicit extreme-Y cube. High site[-48224,74656] has refined elevation8649, rock bed8494 and ice8671; deep site[121760,-63584] has bed-10949. It also requests9048/-10952 intervals and storage bottom/headroom. Solids18030/water10512/air20610; mud0, so positive mud placement remains unverified. Maximum selected call95.352ms/reference211.456ms are different scheduling/cache states, not a CPU/GPU speedup measurement. Every source call still requests4096 geology voxels. Cache limit7340032 logical bytes; maximum geology device buffer28672bytes. Source definition metadata and record-size audit are retained separately.

Draft evidence is deliberately retained: [first draft](evidence/cubic-morphology13-first.txt) remained too rounded; [revision2](evidence/cubic-morphology13-r2.json) merged all five continental groups into a central component in sampled seeds; [revision3](evidence/cubic-morphology13-r3.json) spread nuclei but exposed disconnected control-lobe islands. Revision4 joins the controls continuously; its [first strict GPU run](evidence/cubic-morphology13-r4-checks.txt) fails honestly because `local` is an OpenCL reserved word. Capability handling fell back to CPU, and strict benchmark mode rejected that fallback. Renaming the variable passes [actual device checks](evidence/cubic-morphology13-r4-verified.txt). Revision4 atlas review then found too many long thin masses; revision5 broadens the aspect distribution. Failed/intermediate records are not final acceptance evidence.

These are a reviewed geographic/data and base-palette checkpoint. Automatic cubic world/controller/render/light integration, complete cubic cave/ore/vegetation/structures/habitats/simulation/persistence, full amended content and release performance remain required. Normal/public0.4.1 terrain and original saves/profiles are unchanged; this is not a new public playable release or a completed V1 milestone.

[Additional atlas exports](evidence/cubic-morphology13-r5-preview177.txt), [negative seed](evidence/cubic-morphology13-r5-preview-negative.txt) and [regional zoom](evidence/cubic-morphology13-r5-preview-zoom.txt) pass13s/12s/14s respectively. The regional export covers[-25000,-75000] through[49999,-1] at128-block field spacing; global exports use512-block spacing. Inspected retained images: [default elevation](evidence/screenshots/cubic-morphology13-r5-elevation.png), [seed177](evidence/screenshots/cubic-morphology13-r5-seed177.png), [negative seed](evidence/screenshots/cubic-morphology13-r5-seed-negative.png), [plates](evidence/screenshots/cubic-morphology13-r5-plates.png), [trench influence](evidence/screenshots/cubic-morphology13-r5-trenches.png) and [regional elevation](evidence/screenshots/cubic-morphology13-r5-zoom.png). They show the new branching/connected geometry and simplified basin/tip limitations; they do not show final native player-world terrain.

[Final native record audit](evidence/cubic-morphology13-r5-storage.json):12 requested records total3070bytes after edit/reopen, excluding geographic models, other components, filesystem allocation and whole-save size. [Final source package audit](evidence/cubic-morphology13-r5-package.json):4618994bytes, SHA256 `48602755bc17818f00ffcf444b1bcc848da21432d94a93c808269a7d77c3f98a`, revised morphology class present, five nested dependencies, no own gametest entries. This source artifact is unpublished. Public0.4.1 remains SHA256 `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. Four user-deleted JARs remain deleted and unstaged.

The former cubic test expected continental/plate IDs to match the legacy model. That assertion is intentionally superseded by this required geometry revision, with explicit algorithm identity, repeat packed-data/fingerprint equality, valid memberships and opposite-order equality of every field. All three literal legacy sample-hash fixtures remain. The shared sampler test now discovers its high site from immutable landscape data instead of retaining a coordinate made stale by the new model; its actual ground>6000, cache/overlap/reference and immutability assertions remain.

## December15 certified light interiors and mesh integration

[Initial focused tests](evidence/cubic-light-envelope-first.txt) pass15s. [Native light/async GPU gate](evidence/cubic-light-envelope-native-first.txt) passes1m48s; [final full unit/build/tools plus geographic light gate](evidence/cubic-light-envelope-geographic.txt) passes1m24s. Final252 JUnit tests have zero failures/errors. Seven new tests cover unknown direct sky, known-top/unknown-side certification, full water attenuation, inadequate halos, immutable/versioned cropping, shape/interval/budget rejection and24 arbitrary actual-boundary scenarios contained in the declared intervals. Both certifiable and unresolved scenarios must occur; certified values match a separate solve using the actual intermediate boundaries.

The native gate retains442368 stored SKY/BLOCK comparisons across initial/removal states, plus full signed-coordinate palette/reference checks. Its new certified comparison covers11664 channel values per signed scene,23328 total. The vanilla stored-light oracle is at the original fixture's native Y64..111; immutable copies of that exact geometry are addressed at+9048 and-10952. This does not claim vanilla World supports the expanded span. Each certified solve uses46-cubed optics,27 frozen native palettes and an18-cubed core. Only the actual oracle's top exterior face is constrained; the other five faces retain0..15 uncertainty. Both signed cores certify with zero uncertain SKY/BLOCK cells. Actual native block/fluid meshes consume the cropped certified fields; their vertex UV2 sky range is144..240 and maximum block light240. Native geometry includes roofs/leaves/glass/water/complementary slabs/opaque emitters. The previous exact-boundary solve and edit/removal proof remain.

Signed oracle worker capture times are19.3804ms/18.8066ms, certification11.4483ms/9.6034ms, numeric charge3053600bytes. These are one-run timings with actual fixture/JIT state. Field.metrics retains each full97336-cell solve's measurements even though the cropped publication contains5832 cells. No full-domain light field is retained by the publication. They are logical primitive-array/palette charges, not whole-process RSS.

The actual async scheduler first defers9 candidates with unknown top sky. All reservations release, no GPU mesh appears and submitted work stays unchanged during ten further owner ticks. After explicit input invalidation with a known synthetic fixture top, all9 certify:2 nonempty GPU meshes and7 empty results, zero remaining deferred/jobs/claims. The same pipeline retains prior stale-worker cancellation, resource reload, upload-count cap, missing-halo/Forget and clean End behavior. Certified mode peak build charge101021280bytes stays within128MiB; its maximum build68.3736ms, optics22.3997ms, interval solve47.4373ms and upload0.6466ms are measured. The earlier exact phase still has9.8467ms maximum upload, above the soft2ms goal. A fast later upload does not resolve that performance issue or prove stable FPS/TPS. Known synthetic top in this fixture is not a production sky source.

The geographic gate additionally opens a separate actual27-cube repository around real seabed cube[7610,-685,-3974], after its existing12-cube CPU/OpenCL/reload/edit proof. It samples110592 native states:33922 water,76670 geological solids, no air. Captured numeric bounds are46 cubed; the18-cubed signed core certifies all11664 channel values as0 with all six exterior faces entirely unknown. No native-world light lookup or geographic sky assumption supplies a boundary. Worker capture66.4159ms, certification42.4871ms, total logical prepared charge4065136bytes. This proves actual geographic palette-to-light integration for that seabed, not all habitats or a completed gameplay-light lifecycle. [Record audit](evidence/cubic-light-envelope-storage.json):27 support records total6307bytes, excluding geographic models, other components, manifests and filesystem allocation.

[Source package audit](evidence/cubic-light-envelope-package.json): unpublished JAR4629979bytes, SHA256 `1448eef8dbfa99143103b4804f8e8c06c4a00dc7dc53f5f52c9a60a31ca64c6f`; envelope and client scheduler present, five nested dependencies, no own gametest entries. Public0.4.1 remains SHA256 `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. No original save/profile, public release or four user-deleted JARs changed.

World-owned direct-sky/edited-column certificates and invalidation, automatic geographic source/light/render activation, persistent/network light components and native gameplay-light hooks remain required. Source terrain fingerprints are unchanged because this does not change generated blocks or persisted terrain semantics. No full C1/V1 milestone or gameplay performance acceptance is claimed.

## December15 durable geographic sky-column authority

[Final build/tools/native geographic gate](evidence/cubic-sky-columns-native-final.txt) passes1m26s with252 JUnit tests and zero failures/errors. The existing real base-cube CPU/OpenCL/order/save/edit proof and27-cube deep-light proof remain. New sky tests execute on the bounded neptune-geographic-cube-proof worker, using actual generated palettes and persisted overrides. Ordinary Fabric synchronization remains enabled. The source is native/CPU ray inspection over the retained GPU-capable geographic model; no GPU-light acceleration or final gameplay performance is claimed.

At actual geographic sample[-48224,8696,74656], native-derived ray certificates give SKY15 with no synthetic exterior. A durable stone roof atY11000,2304 blocks above that sample and far outside the46-cubed optical halo, changes certified sample sky to14 while the local palettes remain unchanged. The original frozen field retains15. The roof survives disk reopen; removing it restores15 and survives another reopen. Old certificates/boundary snapshots reject changed revisions, mixed before/after footprints and a reopened repository instance. A scoped test-only physical write gate confirms that retained/new proofs are unavailable while the write is actually pending. An injected commit IOException releases write admission and preserves prior geometry. A deliberately corrupted closed workspace record produces an IOException, never a base fallback; its exact bytes are restored and reopen succeeds.

A second case removes generated light-blocking material fromY8640..8671 across two independent cubes. The formerly opaque probe atY8655 receives certified direct SKY15. Restoring all32 original native states restores the exact blockerY8671 and retires the open-shaft proof. This exercises removal of generated blockers rather than merely placing/removing a roof above the base model. The explicit horizontal void case certifies sky15 below the finite world floor using zero material snapshots; nonexistent exterior footprint data is not fabricated for inside-world rays.

The final center-footprint baseline scan probes228 record paths, decodes3 records, transiently samples2 base cubes and inspects73881 voxel/edge samples in31.9358ms. The roof version decodes4 records, transiently samples2 cubes, inspects77522 samples and takes19.8717ms; after removal13.8844ms. Each scan requires a conservative32MiB caller-owned working reservation. These are individual warm/cold states, not a controlled throughput comparison or the total nine-footprint group cost. Shadow certification after optics takes23.8723ms, and the shaft's numeric certification9.218ms; those figures exclude native optics extraction. There is no persistent ray cache yet. Repeated scans and a conservative global epoch are remaining production performance concerns.

[Storage audit](evidence/cubic-sky-columns-storage.json): the final sky fixture has55 records/14193bytes, consisting of the explicitly requested two27-cube support neighborhoods plus one distant roof record. The initial phase asserts only28 records/28 generated cubes before the shaft's support requests. Transient base cubes sampled by the sky scan are not persisted. Sizes exclude geographic datasets, manifests/locks, filesystem allocation and full component saves. Terrain definition remains `geographic-base-v1:88289356bccaf62759957e238547b76842086b2d79e5621bd49a742cb194b0c4`.

[Saved-bootstrap regression](evidence/cubic-sky-columns-bootstrap-regression.txt) passes1m56s after repository write tracking changed. Actual high/low saved spawns retain paired age0 holds through delayed preparation,125 disk loads per reopen with zero regeneration, zero substituted native spawn terrain tickets and runtime handoff. It still uses synthetic saved palettes and retains other native columns; this is a regression gate, not automatic geographic-world activation. Disconnect residency messages print before reset and must not be represented as post-cleanup measurements.

Retained intermediate evidence: [first compile](evidence/cubic-sky-columns-native-first.txt) stops11s because the new upper-bound method omitted declared sampling IO exceptions; it now propagates IOException. [Corrected native pass](evidence/cubic-sky-columns-native-io.txt),1m28s, proves roof/reopen/removal. [Physical IO/fault pass](evidence/cubic-sky-columns-native-faults.txt),53s, adds pending-write/commit/corruption checks; [shaft pass](evidence/cubic-sky-columns-native-shaft.txt),49s, adds generated-material removal. The final run additionally covers finite horizontal void and the bounded footprint correction. No error is suppressed to make builds pass. The physical gate lives only in gametest code via the existing test FileStore mixin.

[Package audit](evidence/cubic-sky-columns-package.json): unpublished JAR4640147bytes, SHA256 `93beab5ec75eb3ea937c0760d0487d09e3dbdc86801e90fc88e462e664fd41e9`; sky source present, five bundled dependencies, no own gametest entries. Public0.4.1 remains `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. No original launcher/profile/save or public artifact changes; four user-deleted JARs remain unstaged.

The source guard covers durable palette revisions and is globally conservative. A bounded shared certificate cache, selective invalidation, ordered sky/palette metadata transport and automatic world-owned activation remain required. Pending scans must be drained before borrowed repositories/models close. Native gameplay light hooks, full component persistence/simulation, remaining generation/content and20TPS/60FPS/full-memory release gates remain incomplete. No full C1/V1 milestone completion is claimed.

## December15 selective shared sky caching

[Final build/tools/native geographic plus saved-bootstrap gate](evidence/cubic-sky-cache-native-base-save.txt) passes2m12s;270 JUnit tests have zero failures/errors. Eighteen new tests cover bounded revision retirement, unrelated reads during real concurrent writes, overlapping writers, stale/foreign groups, canceled shared loads, shared stale refresh, IO versus temporary unavailability, retained/resident admission, eviction/pinning, load/refresh shutdown, superseded publication, owner-close rejection and refresh with every resident slot pinned. Existing durable CubeResidency update tests remain. Source terrain fingerprints/formats remain unchanged.

NativeCubeSkyCache's actual geographic test admits eight requests to one footprint and receives one immutable certificate from one physical scan. A warm request and captured exterior remain current while another horizontal footprint's physical write is paused at FileStore.write. That unrelated committed edit causes no rescan. A physically pending write in the cached footprint returns temporary unavailability instead of stale data. After commit, six consumers share one successful refresh. Retained old values remain immutable and stale. The test then fills both resident slots with pinned actual certificates, removes the target roof and refreshes that footprint in place while both slots remain pinned. A third footprint is rejected until an unrelated resident lease releases, then LRU admission succeeds. No cache scan or metadata replacement writes terrain records.

Final native cache metrics before intentionally held consumers release:22 requests,6 scans (three cold metadata loads, one unavailable refresh and two successful refresh scans),3 dispatched refreshes,1 unavailable request. Resident/peak resident-and-reserved10240bytes under a two-row10240byte budget; retained peak40960bytes under163840 configured; working peak33554432bytes under67108864 configured. Two immutable consumer versions are still held at the log line (10240 retained bytes); the following finally/assertions release all consumers to zero and close drains actual workers. These figures are conservative/logical ownership, not process RSS or a guarantee of whole-game memory. The reusable residency metrics correctly report0 durable commits and2 in-memory metadata replacements for this cache. Registry metrics show3 tracked footprints,0 active writes, maximum256 registrations/3 physical writers and4864 estimated active metadata bytes. Registry/data-cache LRU eviction have separate meanings; retirement of a revision identity is fail-closed, while metadata eviction alone does not change physical terrain.

The existing native roofY11000/sampleY8696, save/reopen/removal, generated shaftY8640..8671/probe8655, pending/failed IO and corrupt-record restoration gates all pass under selective revisions. The previous test's global mixed-epoch rejection is intentionally refined: stale data in the affected footprint still rejects a group, while an unchanged older footprint may join a new current affected footprint. The saved-bootstrap high/low age0 holds, native spawn-ticket substitution/entity wait, actual125-record reopen without regeneration and runtime handoff also pass in the combined run. These are independent engine/native fixture checks, not automatic geographic-world activation or final FPS/TPS acceptance.

[Storage audit](evidence/cubic-sky-cache-storage.json): the cache fixture persists three explicitly requested cubes (two roofs and an untouched canonical base save),544bytes after target-roof removal. Ray certificates and transient base samples are not persisted. This excludes model data, manifests/locks, filesystem allocation and full gameplay components.

Intermediate successful evidence remains: [selective revision tests](evidence/cubic-sky-cache-revisions-first.txt),14s; [initial shared-cache tests](evidence/cubic-sky-cache-core-first.txt),12s; [first native cache run](evidence/cubic-sky-cache-native-first.txt),1m29s; [owner-close combined run](evidence/cubic-sky-cache-native-final.txt),2m20s; [detached-lease run](evidence/cubic-sky-cache-native-detached.txt),2m11s; [metadata/headroom core gate](evidence/cubic-sky-cache-metadata-headroom.txt),15s. Earlier cache logs label successful in-memory refreshes with the old generic committedWrites field; the final explicit replaceMetadata path separates those from durable commits. Review identified and fixed private closed-lease graph retention, retirement before invalid owner-close rejection, and unnecessary resident replacement headroom for fixed-size pinned metadata. No actual failure was hidden or weakened to make a build pass.

[Final package audit](evidence/cubic-sky-cache-package.json): unpublished JAR4660150bytes, SHA256 `f435ed41ceb818d15487336e397c9686d90809ccf5629d19767509a2d35af4ab`; bounded revisions/cache/native facade present, five bundled dependencies, no own gametest entries. Public0.4.1 remains SHA256 `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`. Four user-deleted JARs stay unstaged. No original profile/save or public release changed.

Ordered sky/palette transport and edit invalidation, world-owned cache configuration/lifecycle, automatic geographic source/render activation, native-column removal, complete simulation/save/content and all20TPS/60FPS/memory release gates remain open. Cache acquisition revalidates sources; it does not yet push sky changes to active client meshes. Runtime revision IDs are session-local metadata, not generation identity. Registry/window capacity must be configured together; explicit capacity failures remain backpressure. The full amended V1 objective remains active.

The final [immutable-base preservation run](evidence/cubic-sky-cache-native-base-save.txt),2m12s, supersedes the [metadata replacement combined pass](evidence/cubic-sky-cache-native-metadata.txt),2m14s. It additionally pauses an actual same-footprint canonical base save atY10400, reuses the old certificate with no ray scan, and asserts real pending terrain-load ownership while the tracked sky-mutation count is zero. Only a final NativeGeographicCubeGenerator with an exact matching definition receives this optimization; mutable edits and unknown generator types remain fenced. Saving the same base represented by virtual terrain therefore does not cause unnecessary sky invalidation during generation. This is distinct from canceling/zeroing actual IO charges. Final request count is22; scans/refreshes and ownership peaks remain unchanged. The retained source package/storage audits refer to this final run.

## December15 ordered sky transport checkpoint (unreleased)

The corrected [build/native transport run](evidence/cubic-sky-stream-native.txt) passes in1m39s. The expanded [lifecycle and native-light regression](evidence/cubic-sky-stream-lifecycle.txt) passes in1m17s with `build geographyToolsJar runClientGameTest -PcubeGeographySmoke -PcubeNetworkSmoke -PcubeLightSmoke`, Java21 and pinned MC1.21.11, offline.274 unit tests have zero failures/errors; final run reuses the unchanged passing unit outputs. These wall times include the selected diagnostics and are not geographic initialization or gameplay throughput benchmarks.

The actual geographic source sends a direct-sky proof through Fabric after its independent palette. An acknowledged invalidation precedes a durable stone roof atY11000; the replacement proof bounds sky atY10000 by0..14 rather than15 or exact darkness. The old source certificate is rejected before encoding without consuming sequence. Additional real deliveries verify palette-triggered proof removal, explicit cube/sky unload, End cleanup, a newer session and rejected old-session sky packet. Final server metrics:13 application receipts,4402 compressed-cube/fixed-sky body bytes, zero outstanding messages and zero charged pending bytes. The native codec checks12 visual/physics/control/sky envelope roundtrips and reject truncated fixed sky arrays/invalidation fields. Existing extreme-palette, admission/replacement, native same-world respawn/disconnect and native light-oracle/mesh regressions pass in this selected run. The source/cache roof/shaft/fault/reopen tests also remain passing.

The first [build attempt](evidence/cubic-sky-stream-build.txt) failed one new border test: the client requested a partially overlapping16-block footprint despite all requested light coordinates lying outside the finite world. Clipping required coverage to actual in-world coordinates fixes that defect; the same assertion passes in the corrected run. The failed log is retained. No test was removed or weakened.

[Package/test audit](evidence/cubic-sky-stream-package.json): unpublished source JAR4668119bytes, SHA256 `709c66c0b659776438125ae6d30474b91bfe3799337df2aa49ca09eb7eddf0c0`, five nested dependencies and zero own gametest entries. Public0.4.1 SHA remains `7bcc81c28569f79839918bcfe96ce12a6f5982691fc0e9a879ee4bd1c967061a`; the four user-deleted release files remain untouched/unstaged. This does not publish a playable replacement.

Client sky rows charge2048 logical resident bytes each against the combined palette/metadata byte limit and have a separate count cap equal to maximumResidentCubes. Pending sky messages charge4096 bytes. These are ownership estimates, not measured heap/RSS/VRAM. The new all-height invalidation uses existing worker-version and GPU disposal fences; automatic geographic-controller activation and distant gameplay edits using that path still require integrated tests. No claim of20TPS/60FPS, full memory acceptance, complete cubic simulation/saves/content, C1 or V1 completion follows from these gates. The next work is world-owned geographic cache/source/stream/render activation, followed by real singleplayer movement/edit/save/reopen coverage.
