# Neptune architecture

SPECIFICATION.md is authoritative. Milestone 0 implements an executable technical foundation; geographic simulation and content remain in the specified later milestones.

## Project and integration

The project pins Minecraft 1.21.10, Yarn 1.21.10+build.3, Fabric Loader 0.20.1, Fabric API 0.138.4+1.21.10, Loom 1.11.8, Gradle 8.14.3, and Java 21. Resolved project dependencies are locked. Loom splits common/client source sets. Independent compute tests use JUnit 5.11.4. A separate client GameTest mod drives actual Minecraft integration and is excluded from the release. A production server smoke uses Fabric Installer 1.1.0 and the remapped JAR, stopping at the unaccepted EULA gate.

- `dev.neptune.NeptuneMod`: common entrypoint, validated config, status/benchmark commands, bounded compute worker and lifecycle events.
- `dev.neptune.client`: client entrypoint; common code imports no client-only classes.
- `dev.neptune.config`: immutable compute options and properties loading.
- `dev.neptune.compute`: backend contract, CPU reference, LWJGL OpenCL implementation, explicit fallback/recovery.
- `dev.neptune.benchmark`: standalone reproducible correctness/timing runner using the production backends.
- `dev.neptune.world`: initial metadata and finite border for Neptune technical worlds.
- `src/gametest`: real-client/integrated-server height, synchronization, lighting and disk persistence checks.

The compute contract now exposes coordinate hashing and a fifteen-field geographic grid operation. The latter samples a shared immutable continental/tectonic plan. CPU and OpenCL implementations, compressed tiled persistence, LRU caching, memory reservations and an independent preview are implemented; see GEOGRAPHY.md. Hydrology, detailed erosion, glaciers, new content and the final Minecraft generator remain later work.

## Compute

LWJGL 3.3.3 matches Minecraft's bundled version. Core, Windows/Linux core natives, and OpenCL bindings are nested into the mod for dedicated-server availability. The drop-in distribution also nests Fabric API 0.138.4+1.21.10, preserving its own nested modules and metadata. Fabric Loader resolves those dependencies recursively. Fabric Loader itself remains a launcher installation. The system graphics driver supplies the OpenCL ICD/compiler. No CUDA or driver installation is assumed.

Enumeration records device/vendor/version/driver, memory/allocation limits and compiler availability. Properties select auto/opencl/cpu, device index and memory budget. CPU mode does not load OpenCL. Missing native libraries, unsupported drivers, invalid devices, kernel build errors and runtime compute failures report the reason and select/retry CPU. Correctness mismatches fail the benchmark.

The kernel uses uint multiplication and shifts; Java int overflow and unsigned shifts match bit-for-bit. This says nothing about floating-point agreement for future simulations. The benchmark compares every output, with three warmups and seven measured samples. GPU event profiling separates upload, kernel and download from host batch time.

Context/program/kernel resources persist across benchmark batches. Each batch uses two bounded buffers and blocking transfers on the compute worker or standalone thread. The default 64 MiB budget is additionally capped at one eighth of reported global device memory, and each allocation respects the device maximum. Free VRAM is not queried. Persistent multistage datasets and initialization/gameplay budget adaptation remain M1 work.

The in-game command uses one worker with a one-item queue. It performs no GPU dispatch/readback on the server or render thread. Feedback returns through the server executor. Backend access is synchronized and resource handles are released in failure paths.

## World height

The latest user amendment sets sea level to +48 while retaining the centered interval [-2032, 2032), height 4064 and highest block Y 2031. New geographic settings use +48; persisted datasets with other settings are not silently reused. The selectable `neptune:technical_foundation` diagnostic preset retains these vertical bounds and cloud height 192; its plateau now ends at Y 47, with air at datum +48. This flat debug preset is not the final geographic generator. Vanilla flat-generator sea-level reporting is unchanged; the eventual custom generator must report +48. Existing M0 releases and sea-level-0 previews are historical.

Nether/End retain vanilla types, biome sources and generator settings. Neptune technical worlds receive a finite 250000-block square border and seed/bounds/version metadata under `neptune/foundation.json`. Existing metadata is checked on reload rather than overwritten. Independent width/length configuration, all generation budgets, datasets and alternate profiles remain scheduled for M1; the primary height target is unchanged.

The actual 1.21.10 codec accepts at most 4064 blocks and requires 16-block alignment. Codec success alone is insufficient. The integration suite checks the actual world and its saved/reopened state. Broader subsystem coverage and limitations are recorded separately; test scope must never be inflated into complete gameplay validation.

## Retained future commitments

Establish continental and tectonic relationships before chunk sampling. Use immutable versioned multiresolution tiled data, coordinate-derived seeds, deterministic features, bounded caches, memory budgets and on-demand chunk assembly. Never pre-generate the approximately 244 million chunks. Backend changes must not create seams or alter persisted geography silently. Provide a Minecraft-independent preview. These are retained requirements, not M0 features.

## Climate and hydrology integration — M4 intermediate state

Independent climate, hydrology, erosion and landscape packages now implement actual calculations rather than empty modules. ComputeBackend exposes complete-row climate transport alongside geographic sampling. The CPU reference and OpenCL climate kernel use identical integer operations; runtime failure retries the correct climate operation on CPU. Strict benchmark tasks also reject runtime fallback when GPU execution is required.

A bounded global LandscapeDataset derives climate and an acyclic priority-flood drainage graph before local terrain queries. Its versioned snapshot is persisted separately from base geographic tiles and is keyed by the base plan fingerprint plus spacing/version. Local sampling uses shared graph edges and coordinate-derived river deformation, preserving scheduling/exploration independence. Explicit memory estimates reject unbudgeted world-scale detail. CPU drainage handles nonlocal dependencies; GPU batches climate and base elevation. No Minecraft API is called by the standalone pipeline.

This is M4 in progress. Fine hydrology containment, regional refinement and final morphology still require acceptance work. The actual custom Minecraft generator, survival resources, mobs, blocks, structures and atmosphere remain their specified milestones; the diagnostic flat preset is unchanged. See GEOGRAPHY.md for current algorithms and BENCHMARKS.md for measured scope.
