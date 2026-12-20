# Neptune for Minecraft — V1 development

December20 network update: the development build uses explicit protocol7 and public component payload3, separating client data from private server inventory records. Client/server peers must use the matching build. Native public sign data and container privacy pass directed tests; normal gameplay still selects source7 and component menus/rendering/simulation remain unfinished. World formats1/2, geography and public0.4.1 are unchanged.

December20 native instance work connects explicit component records to actual world block-entity lookup, bounded owner restoration, dirty background saves and unload/reopen. Current gameplay worlds still use source7; usable container menus and native simulation require the remaining controller/transaction integration. Source1–7 saves and the public0.4.1 package remain unchanged. See BENCHMARKS.md and KNOWN_ISSUES.md for measured scope.

December 20 source work adds explicit atomic native block-entity records; gameplay worlds retain source7 and palette-only saves. The component backend passes native production tests, including full signed coordinates, named inventory and large books, malformed data and failed-write recovery. It is not yet exposed as usable gameplay containers. The December 19 packaged-runtime baseline below identifies the earlier tested artifact; current component/regression results and remaining work are in BENCHMARKS.md.

December 19 packaged gameplay baseline: development source **0.4.2-cubic-foundation** for exactly **Minecraft1.21.11 / Java21**, using explicit source7 `geographic-native-trees-v1`. Natural wood, native crafting tables/wooden tools, independent terrain edits/items and cold recovery are connected to the singleplayer cubic preset. The128-block automated input test retains support meshes at all752 grounded samples. Packaged production-mode bootstrap and all six focused world/input/crafting/mining/item/recovery scenarios now pass against the exact distributable on Windows. The standalone title-screen check excludes the test SDK; world scenarios use separately packaged instrumentation. Full simulation/components/containers, all amended content, broad human play and release performance remain unfinished. The published0.4.1 JAR is unchanged. Historical entries below apply to their named checkpoints; GOAL.md preserves the complete V1 objective.

December17 newest source selects explicit format6, `geographic-native-resources-v1`. It supports standard inherited mining behavior for native tools and blocks, including actual grass gathering with a shovel and oriented log placement/mining; sources1–5 retain their saved modes. The new resource path shares durable inventory/block/item ownership and save recovery. Generated forests, caves/ores and complete world simulation/progression are still unfinished, so no new playable release is published. Public0.4.1 remains the download; BENCHMARKS.md and KNOWN_ISSUES.md distinguish tested behavior from remaining work.

December17 latest unreleased source creates explicit format5, `geographic-cube-mining-v1`, adding held survival mining to the independent block/item save lifecycle. Directed native tests pass actual high mountain mining, tool wear and loot rules, failed-write recovery, full-inventory tool escrow through quit/reopen, pickup and a third-open no-duplicate check. This is still a limited engine/gameplay checkpoint: specialized blocks/tools, full callbacks/simulation/content and release performance remain unfinished. Formats1–4 retain their saved modes; no conversion is performed. The published download remains0.4.1. Consult BENCHMARKS.md and KNOWN_ISSUES.md for scope and measured results.

December17 unreleased source update: automatic cubic worlds now use explicit source format4, `geographic-cube-items-v2`. Dropped items have independent cube saves and simulation; native Q-drop/pickup, named stacks, large books and interrupted-write/full-inventory recovery pass directed singleplayer tests. This adds to the existing geographic rendering/collision/placement lifecycle. Survival mining and complete simulation/content/performance acceptance remain unfinished. This is not a new published playable package; public0.4.1 remains the download. See BENCHMARKS.md for exact evidence and KNOWN_ISSUES.md before using development builds. Earlier disposable item-v1 worlds require their matching build; no save conversion is performed.

Latest unreleased source work (December16): automatic cubic world creation, certified rendering/collision and inert full-block edits are connected to the real singleplayer lifecycle. New source format3 adds journaled survival placement costs and inventory recovery; survival mining, complete simulation/content and release performance gates remain unfinished. The published download is still0.4.1. Historical diagnostic descriptions below apply to their named checkpoints and do not replace the full active objective in GOAL.md.

The user explicitly approved **Minecraft Java 1.21.11** on December 5 together with a major world/geography/mob amendment. The final target now requires independent vertical cubes, peaks about9000blocks above sea, seabed about11000below sea, sea Y +48, expanded habitats,15 full mobs and lightweight plankton entities. See SPECIFICATION.md governing amendments and REQUIREMENTS_UPDATE.md. Existing1.21.10 downloads below remain historical intermediate builds; they are not1.21.11-compatible or completed cubic worlds. Keep the saving-fix JAR for existing TestWorld1; no automatic conversion is authorized. The1.21.11 source port is checkpointed; independent cube engine integration is in progress.

Current source targets exactly Minecraft Java Edition 1.21.11 with Fabric and JDK 21. SPECIFICATION.md contains the full authoritative V1.0 requirements and user amendments. Full V1 development is active. The intermediate engine has sea level +48 and a4064-block span at Y-2032 through+2031; the approved final cube engine and new elevation targets remain required.

M0–M4 passed their documented historical foundation/geographic gates on the Windows/RDNA3 environment; the revised final architecture requires further acceptance. The first Minecraft geographic integration now connects those datasets to normal new Overworlds, with actual mountains, deep oceans, geological strata, glaciers, vanilla vegetation, initial caves and surface-relative vanilla ores. M5 surface features and full M6 acceptance remain in progress, along with the later content/performance milestones. Consult ROADMAP.md for current status, GEOGRAPHY.md for standalone tools, and BENCHMARKS.md / KNOWN_ISSUES.md for evidence and limits.

Current source0.4.2-cubic-foundation adds independently addressed native cube palette storage, native collision/raycast/fluid queries, bounded asynchronous residency, ordered durable palette edits and real Fabric transport into a bounded client palette scene. The public tested download below remains0.4.1; the automatic cubic development preset and its current limits are described later in this document. `gradlew.bat build runClientGameTest -PcubeSmoke` tests native palette edits/disk reload. `gradlew.bat build runClientGameTest -PcubeNetworkSmoke` tests actual integrated-client delivery at Y+9048/-10952, exact palettes, replacement/unload/session lifecycle and admission cleanup. These diagnostics do not extend the Normal world height. `gradlew.bat build runClientGameTest -PcubeInterestSmoke` tests independently bounded horizontal/vertical requests through the native repository and client, revisits saved cubes, and verifies replacement/dimension travel/graceful cleanup. `cubes.interest.*` settings control this explicitly activated scene; native world rendering and simulation integration remain in progress. `gradlew.bat build runClientGameTest -PcubeRenderSmoke` builds and actually draws native textured model/fluid GPU meshes at both extreme coordinates, checks halo/UV/water boundaries and reload/network-unload cleanup. The saved geometry fixtures use reference light and explicit mesh installation; they do not establish expanded gameplay bounds or automatic terrain rendering. `gradlew.bat build runClientGameTest -PcubeAsyncMeshSmoke` verifies bounded background native meshing, stale-work disposal across cache replacement, incremental uploads, hot reload and real unload cleanup. After explicit activation with immutable light samples, `CubeMeshScheduler` automatically follows supplied H/V cube-view updates. `cubes.mesh.*` configures build/upload budgets; this does not enable Normal-world cubic authority or final lighting.

## Current Minecraft1.21.11 development checkpoint

[Single drop-in0.4.1 JAR](releases/1.21.11/neptune-0.4.1-development-all-in-one.jar) · [installation and limits](releases/1.21.11/README.md) · [SHA-256](releases/1.21.11/SHA256.txt)

Use Minecraft1.21.11/Fabric Loader0.20.1/Java21 and a **new Normal world**. Fabric API and required compute libraries are bundled. This checkpoint uses geography11/landscape4/chunk9/settings2; older worlds explicitly require their matching earlier builds. The0.4.0 artifact remains available for chunk8 worlds. No automatic conversion is provided.

The0.4.1 checkpoint repairs jungle vine connections, split two-block plants, clipped kelp columns and static vegetation skylight queries. Build/92 unit tests, full four-habitat block/candidate/support comparison across opposite orders, interrupted disk reload, native structures/coastal/client-update checks and packaged entrypoint initialization pass. The full-height/normal-world/synthetic-lighting regression is recorded separately in BENCHMARKS.md.

The engine remains the intermediate4064-block span, sea+48. FullV1, independent cubes, revised extreme geography and later content remain required. Broad terrain aesthetics, all-seed/biome determinism, ordinary-distance TPS/FPS, long exploration and Linux gameplay remain unverified.

## Historical Minecraft 1.21.10 glacier/snow development revision

The historical compatible source version was `0.3.0-hang-fix`, chunk algorithm 3. Its terrain artifact is `releases/saving-fix/neptune-0.3.0-development-all-in-one.jar`. Replace the original0.3.0 JAR with this single file. Existing algorithm3 worlds, including TestWorld1, can reopen without resetting the world. Algorithm1/2 saves still require their matching older builds. Only one Neptune JAR may be installed at a time. Minecraft stays exactly1.21.10, sea +48, full4064-block height, with bundled dependencies and the announced memory guard.

The original0.3.0 could request an unavailable structure chunk during vegetation planning, leading to a generation error and a hang while shutting down. The compatible fix checks generation dependencies and reconstructs protection boundaries without loading those chunks. Increasing Java heap cannot repair this error. The current user launcher profile was confirmed at24GiB; the isolated repair test uses16GiB with render16/simulation8. A copied TestWorld1 opened, held for over a minute, saved and closed normally. This does not establish smooth large-view rendering or steady20TPS/60FPS. See the saving-hang evidence and BENCHMARKS.md.

Natural flow-band crevasses, selected powder bridges, sheltered deep snow and gravel moraine rims now assemble in Minecraft. Actual naturally discovered sites passed block/heightmap and disk-reload checks. In seed `1313165396`, an open fracture is near X3228 / Z86132, with ice surface 1805 and floor 1785; a powder bridge is at X3240 / Y1835 / Z86224; deep snow is near X4528 / Y865 / Z-81640. Commands and spectator mode help inspect these development fixtures. These are seed-specific locations, not generated structures or test-placed blocks.

This advances M5 and early M6. Broader glacier morphology, snow distribution, natural freezing of water, exploration-order determinism and performance remain under validation. The revised mob roster, structure families and atmosphere are still pending. An intermittent Fabric GameTest packet watchdog on diagnostic-world reopen is retained in evidence; a passing run does not establish its elimination.
The 0.2.2 revision computes geology only through each chunk's highest bed and skips empty upper sections; it retains the full dimension and surface rules. One measured engine run emitted 135.1 million geology voxels versus a 260.1-million full-height reference count (48.0% omitted calculations). These counters do not measure system memory, frame rate or steady-state chunk throughput. The source retains generation version 2; no conversion is introduced, and the existing settings checks are unchanged.

The earlier forest determinism failure is corrected in algorithm3 while retaining native vegetation features. `gradlew.bat runClientGameTest -PorderSmoke` now checks exact block-state equality across opposite exploration orders; add `-PorderResume` to save halfway, reopen and finish. The tested seed/forest fixture passes both forms with362 log blocks in either order. Native structure boxes are protected and overlap priorities persist with chunks. The per-pass limit is configurable through `vegetation.maximumPlannedWrites=65536` in neptune.properties. Exceeding the budget fails explicitly, rather than dropping plants.

These are scoped acceptance results. Broader seeds/biomes, cave and non-vegetation interactions, natural bee/block-entity lifecycle, structures and long-session performance remain under validation. M6 and full V1 are unfinished. Use a new Normal world for algorithm3; keep the 0.2.x artifacts to reopen their older generation formats.
## Historical compatible repair for first-generation saves

Use `releases/memory-fix/neptune-0.2.0-development-all-in-one.jar` in the mods folder of a **Minecraft 1.21.10 / Fabric Loader 0.20.1 / Java 21** profile. Internal version: `0.2.0-memory-fix`. Fabric API and required LWJGL/OpenCL native dependencies are nested inside this one JAR. Replace earlier Neptune JARs so only one Neptune version is installed. Loader, Java and the GPU driver remain launcher/system prerequisites.

The December 5 fix preserves chunk algorithm version 1 and can reopen the first terrain build's saves. The filename matches the original terrain JAR for direct replacement. The reported crash was confirmed heap exhaustion: the active Fabric profile had 2 GiB, render distance 32 and simulation distance 12. Larger RAM arguments belonged to a different vanilla profile. Neptune now temporarily caps loading distances according to the actual heap, announces changes in chat and restores previous preferences on disconnect. At 2 GiB the initial caps are render 6 / simulation 5; sustained heap pressure can reduce render distance further. This does not alter launcher RAM allocation or world dimensions. A two-minute same-seed teleport test passed, and a workspace copy of the user's existing save reopened and saved successfully. Broader exploration and total process memory remain unverified.

With commands enabled, `/neptune landmarks` reports mountain and ocean teleport coordinates for the actual world seed. `/neptune status` includes maximum heap. The example coordinates below apply only to their stated seed.

Optional keys in `config/neptune.properties` default to `client.memorySafety=true`, `client.memory.maxRenderDistance=0`, `client.memory.maxSimulationDistance=0`, and `client.memory.pressurePercent=88`. Zero selects automatic caps; explicit distance caps can lower them. Setting memorySafety=false opts out and can reproduce the original crash. Automatic heap tiers are engineering choices, not universal measured guarantees: below 3 GiB uses 6/5, below 5 GiB uses 8/5, below 9 GiB uses 12/6, and larger heaps use 16/8. Existing lower preferences are retained. The guard does not explicitly save the options file.

Run `gradlew.bat runClientGameTest -PmemorySmoke` for the actual 2 GiB / requested 32/12 / two-minute teleport regression. Optional `-PcrashSave=PATH` tests a checked workspace save snapshot instead; it replaces only the generated test fixture inside build/run, never the original launcher world.

Create a **new Normal world**. It now uses Neptune geography automatically; the Technical Foundation preset is still a flat diagnostic world. Existing vanilla worlds are not converted. The primary profile is Y -2032..2031, sea +48. Generation settings and dataset versions are persisted inside each new world. This is a development checkpoint; generation revisions can reject earlier development saves, so use a new test world rather than a long-term save.

For a reproducible check, use seed `1313165396`. The tested land spawn is near X 17080 / Z 20152. In a Creative world with commands, `/gamemode spectator` and `/tp @s 3256 1953 86444 0 35` show a tested alpine/glacial location. A deep-ocean test location is X 107448 / Z 84664, with surface Y +48 and measured floor Y -1901. Those coordinates are seed-specific. The normal spawn can look familiar because vanilla trees, blocks and survival mechanics are retained.

For the version-1 memory-fix build below, actual client tests prove new-world loading, terrain/wood/ore/cave presence, mountain and ocean chunks, player-block persistence, dataset reload and unchanged Nether/End generators on the tested Windows/RDNA3 host. Full V1 is unfinished: crevasse/deep-snow/powder distribution is not yet connected to chunks, the four new mobs and three structure families are pending, and atmosphere plus release performance validation remain open. Initial cave/ore placement requires broader statistics and playtesting. The test uses view distance 3 / simulation distance 5; 20 TPS and 60 FPS are not claimed. See the measured results and known issues before choosing a development world.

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

`build` runs the independent unit tests and currently produces `build/libs/neptune-0.4.0-development.jar`. `runClientGameTest` launches actual Minecraft with a test mod, exercises both the diagnostic full-height world and a normal geographic world, closes/reopens their saves, checks actual terrain/resources and captures screenshots. It uses singleplayer and does not accept a dedicated-server EULA. The test mod is excluded from the release.

The older `neptune-0.1.0-milestone0.jar` is a historical diagnostic artifact. It does not contain geographic terrain. Use the new development JAR above for actual geographic worlds; current checksums are in releases/SHA256SUMS.txt.

`productionServerSmoke` loads only the build's remapped Neptune JAR through Fabric's production server launcher. Fabric API must resolve from inside Neptune; no separate API JAR is provided to the task. It stops at the unaccepted EULA gate and does not test a live dedicated world. Resolved dependencies are pinned in gradle.lockfile; ordinary builds do not rewrite it.

## Historical technical world

For reproducing M0 only, use a Minecraft 1.21.10 launcher profile with Fabric Loader 0.20.1. Fabric API 0.138.4+1.21.10 is bundled inside the diagnostic JAR. Fabric Loader is installed through the launcher/installer and is not a mods-folder dependency. Java 21 and the system graphics driver remain runtime prerequisites; unavailable OpenCL falls back to CPU.

The existing M0 release is a historical diagnostic build. Current development follows the amended sea datum +48 with the vertical interval fixed at [-2032, 2032), highest block Y +2031. The source's **Neptune Technical Foundation (Milestone 0)** flat debug preset has its surface at +48. Normal new worlds now use the geographic generator; Nether and End retain vanilla generators. This debug preset remains unsuitable for a geography world.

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

See GEOGRAPHY.md for running the extracted tool without Minecraft and selecting seed, resolution or a persisted landscape. The full-product goal remains active; M5–M9 content/game integration are unfinished. Normal new worlds use Neptune geography; existing vanilla worlds are not converted.

Current M5 building content is documented in CONTENT.md. To regenerate its original textures/models/data from the shared catalog, run `gradlew.bat generateBlockAssets build`. The checked-in resources are tested for completeness, and the real-client test checks registry/recipe/loot loading, the building palette and deep-snow movement/collision/persistence. Glaciers, geological placement and geographic Minecraft integration remain in progress.

The M5 geological sampler can be inspected without Minecraft: run `gradlew.bat geologyCorrectness -PcomputeMode=opencl` for strict device/reference verification, or `gradlew.bat geologyPreview -PcomputeMode=auto` for actual-world surface/depth maps and full-height sections. `-PgeologyOutput=path` selects the export directory and `-PgeologyLandscape=path` reuses a matching existing landscape snapshot. The extracted geographic tools also include `dev.neptune.preview.GeologyPreview`, invoked with `--output path --dataset path --backend cpu|auto|opencl`. The preview compares all exported materials with the CPU reference and exercises reversed batch order. These are standalone lithologic maps, with Minecraft terrain placement still in development.

For current glacier geometry, `gradlew.bat glacialCorrectness -PcomputeMode=opencl` checks the GPU terrain kernel. `gradlew.bat glacialPreview -PcomputeMode=auto` exports detailed terrain/ice, erosion, thickness, flow and cross-section maps. Use `-PglacialOutput=path` and `-PglacialLandscape=path` for output and a matching landscape snapshot. The extracted Java-only tools expose `dev.neptune.preview.GlacialPreview --output path --dataset landscape.npl.gz --iceDataset glaciers.npi.gz --backend cpu|auto|opencl`; omit `--iceDataset` to initialize it inside the output directory. Snapshot versions/settings are checked, and exports compare against CPU. `glacialQuality` verifies three worlds, snapshot reload and overlapping regions; `-PglacialQualityLandscapes=directory` can reuse matching `landscape-SEED.npl.gz` files from `glacialNetworkQuality`. The Minecraft generator now installs geographic terrain and glacier ice; full surface morphology remains unfinished.

### Unreleased cube physics integration

`gradlew.bat build runClientGameTest -PcubePhysicsSmoke` launches an isolated independent-cube physics fixture. It tests real survival standing/walking/stepping and water contact at9048/-10952, missing-support movement holds and physics pins surviving visual unload. The explicit fixture uses125 support cubes per site and a27-center native mesh window, with fixed reference light. It is not the Normal world generator or final cubic release. Native player tracking still maintains columns; wide edits, automatic exploration, lighting and simulation migration remain required. See BENCHMARKS.md and KNOWN_ISSUES.md for actual measured scope. The all-in-one0.4.1 release remains immutable.
The unreleased role-stream gate uses `gradlew.bat build runClientGameTest -PcubePhysicsSmoke -PcubeNetworkSmoke`. Protocol2 carries independent VISUAL/PHYSICS Data/Forget ownership within one combined budget. The survival fixture queries received physics data rather than borrowing visual residency. A source manager must hand its actor to prepared support before ending/replacing a physics session; automatic exploration and that coordinator are still in development. Public0.4.1 remains unchanged; do not treat this diagnostic API as a new playable cubic release.
Prepared-actor following is now included in the unreleased `-PcubePhysicsSmoke` gate: actual survival input walks pastX65 and returns at both extreme elevations while physics, visual data and native meshes follow automatically. Explicit source setup and initial teleports remain diagnostic; Normal-world activation, saved-player bootstrap and safe arbitrary teleport/session handoff still need integration. The full release goal remains active.
The unreleased prepared runtime handoff is exercised with `gradlew.bat build runClientGameTest -PcubeSessionSmoke -PcubeNetworkSmoke`. Protocol3 explicitly holds player simulation while destination physics loads, binds both sides, waits for native teleport confirmation and releases only at ready support. The actual fixture tests+9048/-10952 and cleanup. It is not ordinary saved-world/respawn activation or a new public JAR; those integrations and removal of native column prerequisites remain required. See BENCHMARKS.md for measurements and KNOWN_ISSUES.md for the single-actor/awake/unmounted prototype limits.

Use `-PcubeSessionFailureSmoke` for the opt-in3-second missing-support timeout/actual server-disconnect gate. It explicitly disables only Fabric GameTest's artificial packet barrier for asynchronous disconnect delivery. The ordinary synchronized flags stay separate; benchmark logs retain the harness failures and final cleanup results.

The unreleased saved-player gate is `gradlew.bat build runClientGameTest -PcubeBootstrapSmoke`. It creates and actually reopens an isolated world at+9048/-10952, with early configuration and pre-first-tick holds, delayed disk reads, saved motion/fall checks and native physics/teleport/release confirmation. The selected source explicitly reopens existing palette records only; it does not enable final geography, replace native column prerequisites or support complete cubic saves/respawn yet. The test publishes its own versioned selection marker only inside its fresh workspace diagnostic world. Normal worlds/public0.4.1 are unchanged. See BENCHMARKS.md and KNOWN_ISSUES.md for exact scope and failures retained as evidence.

The unreleased native death/respawn gate is `gradlew.bat build runClientGameTest -PcubeRespawnSmoke`. It uses protocol4, real native death/request/replacement, delayed destinations at+9048/-10952, an immediate pre-Begin request race and outgoing native Nether respawn. Same-world streams keep their acknowledged source across entity replacement. The test uses ordinary packet synchronization and does not edit immunity flags. Native target preloading, cross-dimension cubic reentry, full cube components and removal of native columns remain required; this does not publish a new playable JAR.

### Cubic startup failure diagnostics (unreleased development source)

Run `.\gradlew.bat build runClientGameTest -PcubeBootstrapFailureSmoke` for actual synthetic singleplayer read-error, clock-timeout and interrupted-startup recovery checks. This opt-in test explicitly permits asynchronous network delivery for expected disconnects; use the separate ordinary `-PcubeBootstrapSmoke -PcubeRespawnSmoke -PcubeNetworkSmoke` run for synchronized success regressions. All fixtures and copies stay under the project build directory; original launcher saves/profiles are not used. These diagnostics are not included in the mod JAR and do not complete the normal expanded-height world or its remaining content.

### Independent light validation (unreleased development source)

Run `.\gradlew.bat build geographyToolsJar runClientGameTest -PcubeLightSmoke` to compare a bounded light solve against actual Minecraft1.21.11 stored SKY/BLOCK values, recompute after removing an opaque emitter, and verify native block/water CPU vertex lightmaps at+9048/-10952. This gate retains ordinary Fabric packet synchronization. It does not enable an expanded-height world or automatic rendering in Normal worlds.

The standalone numeric benchmark runs without Minecraft:
`java -Xmx64m -cp build/libs/neptune-geography-tools-0.4.2-cubic-foundation.jar dev.neptune.benchmark.CubeLightBenchmark build/cubic-light-benchmark.json`.
It uses explicitly synthetic known boundaries and reports numeric solve time/logical memory only; native capture, GPU rendering, streams and save costs are excluded. See BENCHMARKS.md and KNOWN_ISSUES.md for the limits.

The same unreleased lighting gate now freezes palette references on the owner and performs native optics capture plus numeric solve on a bounded worker. To also exercise computed lighting through actual asynchronous GPU upload, resource reload and Forget cleanup, run `.\gradlew.bat build runClientGameTest -PcubeLightSmoke -PcubeAsyncMeshSmoke`. Ordinary Fabric synchronization remains enabled. Fixtures provide explicit known synthetic/oracle exterior light; automatic world activation and actual geographic lighting remain required. Results are in BENCHMARKS.md; this does not publish a new playable release.

### Expanded geographic profile (unreleased data model)

The revised independent-cube geography can be inspected with `.\gradlew.bat geographyPreview -PgeographyCubic=true -PcomputeMode=opencl -PpreviewPixels=512 -PpreviewSpacing=512 '-PpreviewOutput=build/cubic-geography-preview-new'`. Choose a fresh output/dataset for a different profile; incompatible fingerprints are rejected. This exports real geographic fields at the amended scale, not a playable Minecraft world.

Run `.\gradlew.bat build cubicGeographyBenchmark -PcomputeMode=opencl` for exact CPU/device comparisons, downstream climate/drainage checks and bounded extreme-Y geology. Explicit opencl runs require an actual device and reject fallback. The normal native smoke remains `.\gradlew.bat runClientGameTest`; it tests the intermediate column world separately. BENCHMARKS.md distinguishes those results. Normal-world cubic activation, the native geographic cube generator and full remaining content are still under development; no new release JAR is published.

### Native geographic base-cube validation (unreleased)

Run `.\gradlew.bat build runClientGameTest -PcubeGeographySmoke` for real geographic native palettes, concurrent selected-backend versus reverse-order CPU comparison, and actual disk edit/save/reopen. The test uses an isolated technical world to supply native registries; generated cubes are independent workspace records, not a changed Normal world. The focused flag skips default legacy world tests while retaining Fabric synchronization. Run the ordinary gate separately for height/content/save behavior and `-PhabitatSmoke` for the established four-habitat order/support regression.

The source now assembles4096-voxel base cubes, but normal-world activation, cubic cave/ore/vegetation/structure passes, complete3D habitats and simulation remain under development. No new playable release is published. The user's requested continental/boundary morphology revision is retained as the next geography task.

Continental morphology for the amended cubic profile is now algorithm13/relief5. Reproduce the global atlas with `.\gradlew.bat geographyPreview -PgeographyCubic=true -PcomputeMode=opencl -PpreviewPixels=512 -PpreviewSpacing=512 -PpreviewOutput=build/my-cubic-atlas`. Use a fresh output/dataset directory for another identity. Other seeds use `-PgeographySeed=177`. The generated index.html links elevation, bathymetry, plates, boundaries, trenches and other fields.

Regional zoom is also exposed through Gradle: add `-PpreviewX=-25000 -PpreviewZ=-75000 -PpreviewWidth=75000 -PpreviewLength=75000 -PpreviewSpacing=128` and select another fresh output. Region bounds must fit the configured finite world. Run `cubicGeographyBenchmark -PcomputeMode=opencl` for exact reference/device comparison plus sampled land connectivity, areas, elongation and enclosed-water measurements. These tools inspect geographic data; they do not activate the unfinished cubic engine in a player world. The published0.4.1 mod is unchanged.

The focused light/async mesh gate now also exercises certified18-cubed interiors from46-cubed optics with explicit exterior intervals. Unknown open sky defers; known test top plus unknown sides reaches native GPU buffers only after both extreme solutions agree. The geographic gate additionally generates27 actual seabed palettes and certifies darkness without any supplied exterior values. This remains an explicitly activated source/render integration gate, not a toggle that enables the unfinished full cubic world.

The geographic cube gate now additionally checks NativeCubeSkyColumns against actual durable edits: a distant roof atY11000 shadows the mountain test point, disk reopen retains it, removal restores clear sky, and a shaft through generated terrain admits direct skylight. Test-only physical-write delays/failures and a restored corrupt workspace record exercise fail-closed provenance. The scan runs on the bounded proof worker; it is not a ready-made automatic player-world controller. Production cache, sky metadata delivery and lifecycle integration remain pending.

NativeCubeSkyCache now shares bounded ray scans and stale refreshes, with immutable retained leases and footprint-specific write revisions. The geographic gate verifies eight shared requests, warm reads during unrelated paused IO, affected-column deferral, six shared refresh consumers and pinned-budget/eviction behavior. The reusable cache/revision tests also cover cancellation, failed/unavailable sources and close ownership. Normal-world activation and ordered sky/palette metadata delivery remain pending.

### Saved geographic cube startup regression

With Java21 configured, run the geographic save/quit/reopen and existing-palette compatibility checks:

```powershell
.\gradlew.bat build geographyToolsJar runClientGameTest -PcubeGeographicBootstrapSmoke -PcubeBootstrapSmoke
```

The geographic fixture saves a player on actual generated mountain terrain, closes its world/model, then reopens through production source initialization, independent pre-actor cube preparation and automatic certified rendering. The compatibility fixture retains the saved high/low palette-world tests. These flags select focused diagnostics; default M0/Normal-world tests remain available without them. The geographic source is explicitly published inside the new test world. Automatic new-world creation is tested separately below; this command does not publish a new playable release.

### Automatic cubic creation regression

```powershell
.\gradlew.bat build geographyToolsJar runClientGameTest -PcubeBirthSmoke -PcubeGeographicBootstrapSmoke -PcubeBootstrapSmoke
```

This creates a survival world through the Neptune Cubic World (Development) preset, validates dry generated support, visits a generated point above the native host height, returns and reopens through the production source path. It also retains both saved-source compatibility gates. The preset is an unreleased engine checkpoint; ordinary player edits, generation feature passes and expanded content are still being integrated. Normal worlds and the published0.4.1 package retain their current behavior.

### Durable cube edits and creative input regression

```powershell
.\gradlew.bat build geographyToolsJar runClientGameTest -PcubeEditSmoke
```

The focused born-world test visits real high terrain, pauses/fails actual workspace cube writes, checks old support/tick progress, replaces palettes with fresh sky receipts, calls native creative interactBlock/attackBlock and verifies save/quit/reopen. This focused command tests creative inert full blocks; the separate survival-placement command below covers inventory ownership. Full block/component/simulation behavior remains unfinished. It neither publishes a new release nor changes public0.4.1 or default Normal-world generation. Tests use disposable workspace worlds, not original user saves.

The focused edit command now also tests same-frame hotbar changes, offhand placement, native creative cooldown/held-item behavior and actual quit/reopen with a physical cube write pending. Success cases use a single directed native interaction after terrain readiness. The write pause is scoped to its disposable world and released on the production actor stop; no such hook is included in the production JAR.

### Survival placement and inventory recovery regression

```powershell
.\gradlew.bat build geographyToolsJar runClientGameTest -PcubeSurvivalSmoke
```

This adds actual survival placement, original-item refunds after failed disk writes and moved stacks, a full-inventory owed item across quit/reopen, and consuming the final item while a write finishes during quit. It verifies the paid block and inventory again on a third open. New cubic worlds use explicit source format3 and bounded UUID player-file authority; old formats are not converted. The test retains ordinary Fabric synchronization. See BENCHMARKS.md for failed and passing run identities. Mining, dynamic simulation and full survival remain open, so this development source is not a completed release.

## Verifying the packaged runtime locally

Use the pinned Java21 toolchain and Gradle wrapper. These checks run locally in isolated directories under `build/run`; they do not use original launcher profiles or saves. The normal distributable remains `build/libs/neptune-0.4.2-cubic-foundation.jar`.

```powershell
.\gradlew.bat build productionClientBoot
.\gradlew.bat build productionClientGameTest -PproductionSmoke=birth
.\gradlew.bat build productionClientGameTest -PproductionSmoke=walk
.\gradlew.bat build productionClientGameTest -PproductionSmoke=crafting
.\gradlew.bat build productionClientGameTest -PproductionSmoke=items
.\gradlew.bat build productionClientGameTest -PproductionSmoke=recovery
.\gradlew.bat build productionClientGameTest -PproductionSmoke=inventory
.\gradlew.bat build productionClientGameTest -PproductionSmoke=components
.\gradlew.bat build productionClientGameTest -PproductionSmoke=blockEntities
.\gradlew.bat build productionClientGameTest -PproductionSmoke=projection
```

`productionClientBoot` uses a separate bootstrap probe, with no game-test API or test mixins, and checks a ready demo title screen. It prepares the first-launch accessibility flag only in its workspace profile. The full scenarios use Fabric's pinned client test API and an independently remapped test harness. Both routes require development mode off, intermediary runtime, exact Minecraft1.21.11/Java21 and the precise distributable origin/hash. Framework network synchronization remains enabled. The separate probe/test JARs in `build/testlibs` are workspace tooling and must not be distributed as Neptune dependencies. These tasks require a local graphical display; Linux execution remains unverified. Recorded outcomes, including failed setup attempts and scope limits, are in BENCHMARKS.md and `evidence/production-*`.

The `components` mode checks explicit native block-entity records and existing palette compatibility inside an isolated test world. It preserves native named stacks and large books at both height extremes and checks stale writes, size limits and atomic failure recovery. This backend is not yet selected by gameplay worlds; container menus, player/container transfer ownership and ticking remain required work. Run client scenarios serially to keep resource use bounded.

The `blockEntities` production mode includes the storage suite and actual server-world native instance ownership tests. It tests no-column lookups/dirty paths, partial and changed-source restoration, paused/faulted saves and retained close ownership, then cold reload. Native menu/player transfers, ticking and client block-entity rendering remain separate required work.

The `projection` mode includes storage/network compatibility and actual two-role public-data transport. It checks native sign visibility, container/book/loot privacy, private format rejection, owner budgets, source retirement and lifecycle drain. It does not certify client block-entity rendering or container interactions.
