# Neptune for Minecraft — Milestone 0

Neptune targets exactly Minecraft Java Edition 1.21.10 with Fabric and JDK 21. SPECIFICATION.md contains the full authoritative V1.0 requirements. This checkpoint implements the technical foundation, not the eventual geographic overhaul.

Milestone 0 is complete on the tested Windows/RDNA3 environment: the mod builds, Minecraft launches, the full-height test world survives saving/reopening, and Java OpenCL correctness and graceful fallback pass. Consult ROADMAP.md and BENCHMARKS.md for evidence and KNOWN_ISSUES.md for the limits of this checkpoint.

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
```

On Linux use `sh ./gradlew` with a Java 21 JAVA_HOME. Linux execution is not yet verified. The wrapper pins Gradle 8.14.3 and its distribution SHA-256. Initial builds download free dependencies. On this Codex host, the Java ZIP sandbox issue requires automatically reviewed outside-sandbox Gradle execution; see KNOWN_ISSUES.md.

`build` runs the independent unit tests and produces `build/libs/neptune-0.1.0-milestone0.jar`. `runClientGameTest` launches actual Minecraft with a test mod, creates the full-height world, closes/reopens its save, asserts boundary markers, and captures screenshots. It uses singleplayer and does not accept a dedicated-server EULA. The test mod is excluded from the release.

The recommended drop-in file is `releases/neptune-0.1.0-milestone0-all-in-one.jar`, with SHA256SUMS.txt. It bundles Fabric API and the required LWJGL OpenCL/core/native libraries inside Neptune. The shorter `neptune-0.1.0-milestone0.jar` release filename is an identical compatibility copy. Install one of these files, replacing any earlier Neptune JAR; do not install both.

`productionServerSmoke` loads only the build's remapped Neptune JAR through Fabric's production server launcher. Fabric API must resolve from inside Neptune; no separate API JAR is provided to the task. It stops at the unaccepted EULA gate and does not test a live dedicated world. Resolved dependencies are pinned in gradle.lockfile; ordinary builds do not rewrite it.

## Try the technical world

Use a Minecraft 1.21.10 launcher profile with Fabric Loader 0.20.1 installed, and drag the all-in-one Neptune JAR into `mods`. Fabric API 0.138.4+1.21.10 is already bundled; a separate API download is unnecessary. Fabric Loader is installed through the launcher/installer and is not a mods-folder dependency. Java 21 and the system graphics driver remain runtime prerequisites; unavailable OpenCL falls back to CPU.

In Create World, cycle the world type to **Neptune Technical Foundation (Milestone 0)**. This flat test world spans Y -2032 through 2031, with its ground surface at datum 0. Normal vanilla presets, Nether and End are retained. Do not use this checkpoint to start a long-term geography world.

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
