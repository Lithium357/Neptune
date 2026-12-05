# Neptune for Minecraft — V1 development

Neptune targets exactly Minecraft Java Edition 1.21.10 with Fabric and JDK 21. SPECIFICATION.md contains the full authoritative V1.0 requirements and user amendments. Full V1 development is active; the latest amendment sets sea level +48 while keeping the 4064-block span at Y -2032 through +2031.

M0–M4 pass their documented foundation/geographic gates on the Windows/RDNA3 environment. Development includes seeded continents/tectonics/oceans/mountains, CPU/OpenCL climate and erosion, global drainage, curved rivers, bounded persistent regional refinement and a standalone atlas. The custom Minecraft geographic generator and later content are still being implemented. Consult ROADMAP.md for current acceptance status, GEOGRAPHY.md for tool usage, and BENCHMARKS.md / KNOWN_ISSUES.md for evidence and limits.

## Build and test

Install or use a portable Java 21 JDK. Set JAVA_HOME and run from this directory:

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-21'
./gradlew.bat build
./gradlew.bat computeBenchmark
./gradlew.bat computeBenchmark -PcomputeMode=cpu
./gradlew.bat computeBenchmark -PdeviceIndex=9999
./gradlew.bat computeMissingRuntimeBenchmark
./gradlew.bat runClientGameTest
./gradlew.bat productionServerSmoke
./gradlew.bat geographyCorrectness -PcomputeMode=opencl
./gradlew.bat geographyPreview
./gradlew.bat geographyToolsDistribution
```

On Linux use `sh ./gradlew` with a Java 21 JAVA_HOME. Linux execution is not yet verified. The wrapper pins Gradle 8.14.3 and its distribution SHA-256. Initial builds download free dependencies. On this Codex host, the Java ZIP sandbox issue requires automatically reviewed outside-sandbox Gradle execution; see KNOWN_ISSUES.md.

`build` runs the independent unit tests and currently produces `build/libs/neptune-0.2.0-development.jar`. `runClientGameTest` launches actual Minecraft with a test mod, creates the full-height debug world, closes/reopens its save, asserts boundary markers, and captures screenshots. It uses singleplayer and does not accept a dedicated-server EULA. The test mod is excluded from the release.

The historical M0 diagnostic bundle is `releases/neptune-0.1.0-milestone0-all-in-one.jar`, with SHA256SUMS.txt. It bundles Fabric API and the required LWJGL OpenCL/core/native libraries inside Neptune. The shorter `neptune-0.1.0-milestone0.jar` release filename is an identical compatibility copy. Those old files do not contain the new geographic development work; a new playable geographic release has not yet been produced.

`productionServerSmoke` loads only the build's remapped Neptune JAR through Fabric's production server launcher. Fabric API must resolve from inside Neptune; no separate API JAR is provided to the task. It stops at the unaccepted EULA gate and does not test a live dedicated world. Resolved dependencies are pinned in gradle.lockfile; ordinary builds do not rewrite it.

## Historical technical world

For reproducing M0 only, use a Minecraft 1.21.10 launcher profile with Fabric Loader 0.20.1. Fabric API 0.138.4+1.21.10 is bundled inside the diagnostic JAR. Fabric Loader is installed through the launcher/installer and is not a mods-folder dependency. Java 21 and the system graphics driver remain runtime prerequisites; unavailable OpenCL falls back to CPU.

The existing M0 release is a historical diagnostic build. Current development follows the amended sea datum +48 with the vertical interval fixed at [-2032, 2032), highest block Y +2031. The source's **Neptune Technical Foundation (Milestone 0)** flat debug preset now has its surface at +48. Normal vanilla presets, Nether and End are retained. This debug preset remains unsuitable for starting a long-term geography world.

`/neptune status` reports active world bounds and compute mode. Operator command `/neptune benchmark` queues a bounded off-thread correctness benchmark. The console records device/fallback details and timing; command feedback returns on the server thread.

`config/neptune.properties` is created on first initialization:

```properties
compute.mode=auto
compute.deviceIndex=0
compute.memoryBudgetMiB=64
```

Modes are auto, opencl and cpu. Both GPU-requesting modes report unsupported configurations and gracefully use CPU. CPU mode does not initialize OpenCL. The GPU must have a working system OpenCL runtime/compiler; none is installed automatically. Driver/device/kernel failures produce explicit diagnostics. This integer test requires exact CPU/GPU agreement and fails on mismatches.

Use `-Pelements=1048576` for a larger standalone batch, capped at 1048576 elements. Three warmups and seven measured samples report medians, including separate GPU upload/kernel/download events. These are hash microbenchmarks, not Minecraft FPS/TPS or terrain-generation claims.

Project documents: AGENTS.md (persistent instructions), ROADMAP.md (acceptance status), ARCHITECTURE.md (implemented design), BENCHMARKS.md (actual measurements), KNOWN_ISSUES.md (limits). Small evidence captures are retained under `evidence/`. Game jars, test saves and dependency caches are excluded from Git.

The ongoing climate/hydrology implementation also has standalone diagnostics:

```text
gradlew.bat build climateCorrectness landscapeQuality landscapePreview geographyToolsDistribution -PcomputeMode=opencl
```

See GEOGRAPHY.md for running the extracted tool without Minecraft and selecting seed, resolution or a persisted landscape. The full-product goal remains active; M5–M9 content/game integration are unfinished. These diagnostics do not turn ordinary vanilla worlds into Neptune worlds yet.

Current M5 building content is documented in CONTENT.md. To regenerate its original textures/models/data from the shared catalog, run `gradlew.bat generateBlockAssets build`. The checked-in resources are tested for completeness, and the real-client test checks registry/recipe/loot loading, the building palette and deep-snow movement/collision/persistence. Glaciers, geological placement and geographic Minecraft integration remain in progress.

The M5 geological sampler can be inspected without Minecraft: run `gradlew.bat geologyCorrectness -PcomputeMode=opencl` for strict device/reference verification, or `gradlew.bat geologyPreview -PcomputeMode=auto` for actual-world surface/depth maps and full-height sections. `-PgeologyOutput=path` selects the export directory and `-PgeologyLandscape=path` reuses a matching existing landscape snapshot. The extracted geographic tools also include `dev.neptune.preview.GeologyPreview`, invoked with `--output path --dataset path --backend cpu|auto|opencl`. The preview compares all exported materials with the CPU reference and exercises reversed batch order. These are standalone lithologic maps, with Minecraft terrain placement still in development.

For current glacier geometry, `gradlew.bat glacialCorrectness -PcomputeMode=opencl` checks the GPU terrain kernel. `gradlew.bat glacialPreview -PcomputeMode=auto` exports detailed terrain/ice, erosion, thickness, flow and cross-section maps. Use `-PglacialOutput=path` and `-PglacialLandscape=path` for output and a matching landscape snapshot. The extracted Java-only tools expose `dev.neptune.preview.GlacialPreview --output path --dataset landscape.npl.gz --iceDataset glaciers.npi.gz --backend cpu|auto|opencl`; omit `--iceDataset` to initialize it inside the output directory. Snapshot versions/settings are checked, and exports compare against CPU. `glacialQuality` verifies three worlds, snapshot reload and overlapping regions; `-PglacialQualityLandscapes=directory` can reuse matching `landscape-SEED.npl.gz` files from `glacialNetworkQuality`. These tools do not yet install natural glaciers or geography into ordinary Minecraft worlds.
