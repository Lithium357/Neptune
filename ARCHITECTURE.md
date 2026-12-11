# Neptune architecture

## Revised final architecture — approved December 5

Final target is now exactly Minecraft 1.21.11, following explicit user approval, and independent vertically addressed cubes rather than taller vanilla columns. See REQUIREMENTS_UPDATE.md and the complete preserved amendment. Existing code below describes the current intermediate column engine and tested geography, not completed cubic support. Preserve practical climate/terrain/drainage/erosion work. Before choosing final cube dimensions/height bounds, audit all named vanilla coordinate, storage, lighting, simulation, networking and rendering assumptions, and prove a real cube vertical slice. Required terrain targets are sea+48, peak+9048 and seabed-10952 with additional headroom. Separate horizontal/vertical distance controls and no full-column prerequisite are mandatory. Version persistence and migration explicitly; do not convert existing user saves or claim a dimension-JSON edit provides cubic support.

## Current Minecraft 1.21.11 structure and client integration

Underground trial chambers, ancient cities, mineshafts and strongholds retain native pieces, loot and spawners. Their complete bounding footprints are sampled against immutable terrain and translated beneath the lowest rock bed with 24 blocks of cover and 16 blocks of bottom clearance; impossible layouts are rejected. Native StructureStart is reconstructed after translation to avoid stale cached bounds. Shiftable temples/huts receive deterministic finite terrain-relative placement before reference generation. Other known movable surface pieces use bounded conservative terrain envelopes. Nether and End are unaffected.

Vegetation protection reads use STRUCTURE_VOID, avoiding artificial solid attachment surfaces. Late vegetation writes into already loaded chunks queue block notifications and lighting checks on the server thread without loading neighbors. An actual client test proves both block and light delivery, with an intentionally omitted-notification control that fails.

## Historical Minecraft 1.21.10 structure references

Minecraft 1.21.10 supplies a bounded chunk generation context with a status promise at each distance. A neighbor's structure references can point beyond that context. Calling StructureAccessor.getStructureStarts for every neighbor follows those references and can throw `Requested chunk unavailable during world generation`; the user's launcher log confirmed this path in algorithm3.

The compatible 0.3.0-hang-fix reads neighbor reference IDs directly, checks both context bounds and promised STRUCTURE_STARTS status, and reads only already available holders. For an unavailable origin it uses the exact pinned native Structure.createStructureStart with the saved seed, structure registry entry, original chunk coordinate, biome predicate, generator and world height to recover its protection box. This calculation does not request a world chunk, place pieces, or retain generated starts. Only 128 bounding boxes are retained in an access-ordered cache. A failed reconstruction is explicit; no reference is silently dropped and no entire chunk is cleared of vegetation. The private vegetation region also receives the real context instead of null dependency fields.

Native scattered temples/huts, wrecks, ocean ruins, buried treasure and igloos can move vertically during piece placement. A copied-world comparison caught this for a jungle temple at chunk[-681,1102]: its saved base was190, while its initial layout starts elsewhere. For these explicitly identified movable piece classes the protection mask spans the world's height over the native horizontal footprint. Both cached native starts and reconstructed starts use the same mask. Fixed structures retain their bounded3D boxes; underground mineshafts do not suppress an entire column. This keeps the mask independent of placement/reload timing and avoids growing a tree through a relocated structure. It can omit vegetation above a movable structure's footprint; this conservative behavior is intentional and documented.

The chunk/settings algorithms remain3/2. Existing algorithm3 worlds can reopen. This compatibility repair can change newly generated vegetation near those structure footprints; it does not rewrite existing chunks or alter geography. Integration checks compare reconstructed protection masks against actual saved native starts, including shifted structures. Wider structure and exploration coverage remains necessary.

Current Minecraft integration: normal new worlds now use NeptuneChunkGenerator and NeptuneBiomeSource. M5 surface-feature work and full M6 acceptance remain open; the first terrain build does not complete V1.

SPECIFICATION.md and its governing amendments are authoritative. Sea level is+48; the existing centered4064-block column span is intermediate and must be replaced by the approved independent cube engine. M0–M4 implement the tested engine foundation and independent geographic pipeline. Glaciers/content, geographic Minecraft chunk integration, aquatic mobs, structures, atmosphere and release profiling remain M5–M9. The existing flat technical preset is diagnostic.

## Project and boundaries

Pinned: Minecraft 1.21.11, Yarn 1.21.11+build.6, Fabric Loader 0.20.1, Fabric API 0.141.7+1.21.11, Loom 1.14.10, Gradle 9.2.1, Java 21, LWJGL 3.3.3 and JUnit 5.11.4. Dependencies are locked and the wrapper checksum is pinned. Loom splits common/client source sets. A separate excluded test mod drives actual client/world tests.

Implemented packages have concrete responsibilities:

- config: validated compute, world/geographic and regional properties.
- geography: immutable continents, moving plates, boundary classes, bathymetry, mountains and volcanic features.
- compute: CPU/OpenCL operations, profiling and recovery for hashing, geography, climate and erosion.
- climate: complete-row moisture transport and latitude/altitude temperature.
- hydrology: global drainage, runoff and shared curved river geometry.
- erosion: conservative reference algorithm and immutable bounded requests.
- landscape: global snapshots, regional erosion tiles and terrain-column sampling.
- storage: base geographic tiles, cache and working-memory reservations.
- preview / benchmark: independent maps, transects and correctness/quality gates.
- world / NeptuneMod: diagnostic metadata/border, common lifecycle, configuration and commands.
- client / src/gametest: client-only entrypoint and actual Minecraft diagnostic tests.

The standalone distribution contains independent packages, kernels, Gson and LWJGL, and runs with Java without Minecraft. The mod JAR nests Fabric API and LWJGL core/OpenCL/Windows/Linux native dependencies. Fabric Loader remains a launcher prerequisite; the graphics driver supplies OpenCL. No driver, legal agreement, paid resource or cloud service is installed or accepted automatically.

## Terrain precision and format boundaries

All general geography noise uses the same Q16 integer interpolation on CPU and OpenCL. Previous Q10 coordinate fractions changed only every16 blocks at scale16384, introducing axis-aligned steps before block rounding. Regional erosion, landscape fields and glacial background interpolation now combine both axes in64-bit numerators before a single final integer division. The analytic plane regression catches the old premature-rounding failure. Geography algorithm11, landscape4 and chunk7 pin this incompatible numerical change; settings format2 rejects prior versions rather than blending old/new terrain. Native block stair-steps remain expected; grid-shaped plateaus are a separate visual acceptance concern.

Minecraft1.21.11's Overworld dimension uses its native attributes and timelines schema, with only intermediate minY/height/logical height changed. Copying obsolete1.21.10 effects/cloud fields left a dark sky despite a valid dimension codec. Actual daylight screenshots validate the new schema.

## Geographic pipeline

Algorithm 11 establishes continent groups and moving-plate relationships before local sampling. Coast/ocean calibration establishes coverage and depth bands. Shared smooth coordinate deformation curves plate membership, mountain/trench/ridge fields and volcanic arcs together; inverse placement keeps arc/ridge islands on that framework. One-time StrictMath geometry is quantized; samplers use integer operations.

Landscape format 2 stores raw elevation, thermal correction, climate, receivers, runoff, spill/channel levels, initial biomes and roughness on a configurable coarse lattice. Complete-row climate batches preserve moisture history. CPU priority flood finds spill levels, steepest-downhill routing and stable flat parents produce an acyclic graph, and reverse accumulation conserves runoff. Receiver water levels never rise downstream.

River branches use quadratic curves through shared graph-edge midpoints. Every incoming branch meets the same outgoing midpoint, width and water elevation. Headwaters/lake outlets have connecting half-edges. Width grows with runoff; incision and tapered banks carve valleys. Shared deformation adds local meanders. Lake-interior drainage does not carve parallel trenches. Glacial morphology is M5 work.

Regional defaults are a 16-block lattice, 64 cells per tile, eight erosion passes and a 16 MiB payload cache. Each tile samples a halo of 2 * passes + 1 cells: incoming sediment depends on a neighbor's neighborhood, giving each pass a two-cell dependency radius. Independent tile interiors therefore agree exactly, including interpolation along shared edges. Global coordinates/floor division handle negative tiles.

Thermal passes preserve sediment and protect submerged beds and nearby standing-water levels. Columns retain potential lake fill levels even when dry, allowing erosion to submerge banks correctly. Final sampling clamps terrain to profile bounds and the peak target. Small sampled water gaps between neighboring coarse lake levels remain a Minecraft fluid-validation concern; dataset tests do not prove complete fluid simulation behavior.

## Compute and resource ownership

Detection records device/vendor/version/driver, memory/allocation limits and compiler availability. CPU mode avoids OpenCL initialization. Missing runtimes, unsupported devices, build errors and runtime failures report the reason and retry the immutable request on CPU. Strict GPU gates reject fallback. CPU/GPU equality is tested bit-for-bit; future floating-point agreement is not assumed.

Contexts/programs/kernels persist across batches. Geography/climate use bounded transfers. Erosion uploads once, keeps two buffers resident through all passes, and reads back once. GPU event profiling separates transfer/kernel time from host time. Handles release on normal/failure paths; backend access is synchronized.

The default 64 MiB device allocation budget is capped at one eighth of reported global memory, with individual device-allocation limits respected. Free-VRAM sensing and initialization/gameplay budget adaptation remain release optimization work. Metrics exclude driver/context/graphics allocations.

The surrounding lifecycle owns backends; stores do not close shared backends. Blocking methods belong on compute/generation workers. The existing in-game benchmark uses a bounded worker and returns feedback on the server executor. M6 must preserve this rule; the standalone pipeline introduces no main-thread GPU readback.

## Persistence and budgets

Base geographic tiles have shared halos, gzip integrity checks, atomic publication, deduplicated requests, bounded workers/queues, working reservations and an LRU. Global snapshots and regional format-2 files have fingerprinted/versioned headers, exclusive locks and atomic publication. Seed, physical settings, spacing, pass count or format mismatches fail explicitly. Cache budgets can change without changing values. Corrupt/truncated data fails rather than silently generating different terrain.

World-scale fine arrays are rejected before allocation. The default global model contains 956484 geographic samples; regional tiles are computed on demand, not Minecraft chunks. Never pre-generate all approximately 244 million possible chunks. Managed cache/reservation/disk metrics are planning controls, not OS-wide RSS enforcement. The configurable system target remains approximately 24 GiB with headroom on the 32 GiB host.

## Minecraft height and remaining integration

The primary interval is [-2032, 2032), highest block +2031, sea datum +48. Actual 1.21.10 codec tests establish the aligned 4064 maximum. Real client/world tests establish extreme placement, synchronization, lighting markers, saving and reopening in the diagnostic preset. Nether/End remain vanilla. The new geographic-world smoke also passes basic terrain and reload checks. Broader gameplay, all natural structures/fluids and ordinary render distances still require their specified tests.

The technical plateau ends at Y 47; vanilla flat-generator sea-level reporting remains unchanged. Diagnostic worlds persist checked neptune/foundation.json metadata and a finite square border. The early M6 implementation below now reports +48, binds the actual seed/settings, consumes persisted datasets and assembles geographic chunks on demand. Comprehensive survival/content, borders, alternate profile wiring and performance acceptance remain open.

Production server smoke loads the remapped JAR/bundled dependencies and stops with eula=false. Linux, full dedicated networking, gameplay TPS/FPS, long-distance exploration, system memory and final content remain release validation. BENCHMARKS.md distinguishes measured results from unverified requirements.

## Building content — M5 in progress

BlockCatalog is independent data shared by runtime registration, original texture/data generation and resource tests. The current selected roster is 53 blocks, within the specification's budget; it does not expand tool/ore progression. NeptuneBlocks registers keyed blocks/items and a common-side creative group using exact 1.21.10 APIs. Geological blocks use ordinary mining tags, recipes and vanilla stone-material tags. Shapes use standard block model parents and native slab/stair/wall/pillar behavior.

Deep snow is a full solid block with the vanilla soul-sand speed factor. A narrowly targeted Entity velocity-method redirect returns normal speed for leather boots on this block alone. The actual client/world test verifies collision, engine multipliers, no sinking/freezing, registration, loot/recipes and save/reopen. Runtime mixin remapping and bundled dependencies also pass production initialization. Textures are original procedural pixel art, including an identifiable powder-snow resource override; vanilla powder-snow mechanics remain intact. Glaciers and natural placement remain subsequent M5/M6 work.

## Geological volume sampling — M5 in progress

GeologyReference version 1 derives lithologic provinces and prepared columns from the existing plate, boundary, terrain, volcanic, climate and drainage fields. Strata are 24–84 blocks thick, displaced by smooth regional folds and plate faults. Carbonates/shales/sandstones have corresponding marble/slate/schist/quartzite transformations; mountain basement exposes gneiss/schist. Broad tilted plutons and deeper deepslate integrate vanilla materials. Volcanic cover has a finite depth, while island foundations extend below sea level into crust. Sparse travertine requires wet, warm carbonate drainage. This is a simplified geological model, with explicit contacts rather than random disconnected rock blobs.

GeologyRequest clones its immutable context, bounds allocation before compute and supports absolute or local-surface-relative layer-major batches. A complete 16×16×4064 chunk volume contains 1040384 integer material IDs and fits one bounded request; it is computed on demand, never for every possible chunk. GeologySampler obtains shared geographic context and optional persisted regional refinement. Both backends prepare each column once on CPU; the OpenCL volume kernel classifies all requested voxels, with exact integer operations and CPU retry on capability failure. Host profiling includes preparation; kernel timings do not. Initial Minecraft assembly and bounded scheduling are now implemented below; their full acceptance remains M6 work.

GeologyPreview exports global exposed-seabed/surface and depth-128 maps plus refined mountain, basin and volcanic sections. Sections sample 16 horizontal / 8 vertical blocks, include a water overlay, and retain versioned compressed context/material snapshots with SHA-256 metadata. Whole-world maps use sparse bounded batches without generating fine tiles across the entire world. Reference equality, reversed batch order and independent CPU regeneration are tested. These snapshots are preview artifacts, not the final world-save format or a claim that caves/ores/blocks have been integrated.

## Glacial mass-routing component — M5 in progress

IceFlowNetwork version 1 computes bounded snowfall/melt budgets from the shared climate and terrain lattice. It routes integer mass along the steepest strictly descending neighbor, processes the resulting DAG in topological order, and accounts exactly for melt, marine calving and closed-basin retention. Long flux accumulators avoid large-basin overflow. Input arrays are borrowed only during calculation; immutable results expose values without mutable arrays. Ready-node scheduling cannot change exact mass sums. This dependency-ordered graph pass runs on CPU; upstream climate/geography retain GPU backends.

Thickness, erosion potential and speed are bounded model indices, not validated annual physical rates. Flux can sustain ablation tongues below the local accumulation zone. Warm/dry regions do not invent glaciers, and oceans consume calving mass rather than gaining an ice-sheet terrain field. Allocation is rejected before work when the conservative estimate exceeds the configured budget. The original budget/flow maps show coarse graph cells, not final glacier shapes. Closed basins retain mass; pressure-driven overflow is not simulated. The subsequent geometry pass is described below; crevasses and material placement remain unfinished.

## Curved glacial terrain and persistence — M5 in progress

GlacialDataset format 3 converts the shared climate/terrain network into bed, ice-head, width, speed, accumulation-source, receiver, outlet and path-distance fields. Downstream-first elevation buckets establish non-ascending ice heads without recursive traversal. Path distances and terminal identifiers remain common across junctions. Quadratic paths share exact edge midpoints, elevation controls and endpoint widths, using RiverGeometry's integer projection. Smooth coordinate displacements reduce alignment with the coarse lattice while keeping every shared node identical. Widths are bounded by flux, and cold accumulation regions blend continuous background cover instead of overlapping circular cell caps.

GlacialSampler combines immutable geometry with actual geographic terrain and optional persisted regional erosion. Bounded GlacialRequest inputs clone terrain, background cover and nearby curves. A CPU reference and OpenCL kernel evaluate curve projections and parabolic valley/ice profiles; output includes the eroded bed, ice surface, speed/flow, path distance, outlet and source. Ground only lowers in this pass, erosion is capped at 256 blocks, ice thickness at 384, and surfaces stay below the configured upper margin. These are practical model limits, not assertions of physically exact ice dynamics. Canonical curve order and coordinate-derived fields make overlapping requests agree; unavailable kernels retry the same immutable operation on CPU.

GlacialStore persists eight coarse integer fields under an exclusive lock, gzip CRC and atomic replacement. Headers bind geographic fingerprint, settings, lattice dimensions, landscape version, flow version, geometry version and terrain version. Reload validates bounded values, adjacent downhill receivers, common outlets/distances and non-ascending node heads. Incompatible, truncated or semantically invalid snapshots fail explicitly instead of silently regenerating different geography. GlacialPreview exports a detailed 8 km region, erosion/thickness/flow maps and a full-height section with reproducible raw CSV. Old format-1/2 prototypes are rejected. The Minecraft lifecycle and initial chunk material assembly are now implemented below; shared total quota enforcement remains M6 integration work.

## Geographic Minecraft integration — first development checkpoint

NeptuneChunkGenerator registers an exact-version MapCodec and replaces the normal new-world Overworld definition. NeptuneBiomeSource maps the geographic climate classes to a palette of vanilla biomes and uses a bounded quart-column cache. The generator's structure-placement setup receives the actual world seed and binds a server-scoped asynchronous runtime before generation. World settings format 2 records Minecraft 1.21.10, chunk algorithm version 1, physical generation settings, regional settings and the in-progress surface settings. Landscape/glacier stores validate their own fingerprints and formats. The primary dimension is the full 4064 interval with sea +48; alternate Minecraft profile wiring remains incomplete.

Initialization runs on an owned worker. Chunk computation uses at most four workers and a bounded 512-job queue, then fills only the Minecraft-owned chunk's locked sections and populates generation heightmaps. CPU/OpenCL geography, regional erosion, glacier and geological volume operations feed those palettes. ThreadBoundBackend forbids device dispatch outside owned Neptune compute threads, so server point queries use the exact CPU reference. Cache contention and CPU work can still stall and need profiling/prefetch refinement. Queue saturation fails explicitly; adaptive backpressure and aggregate system/quota enforcement remain acceptance work.

The geographic spawn redirect changes the vanilla climate sampler's candidate to validated temperate dry land. Vanilla spawn processing and bonus-chest handling continue afterward. Initial surface assembly places geological rocks, soil/sand/grass, water, packed/blue glacier ice and stable regular snow. Vanilla biome features and entity population remain active, with vanilla ore features filtered out of this generator's settings. UndergroundPlacement adds deterministic coordinate-owned small cave links and vanilla ore veins at bounded depths below local terrain. These are initial survival implementations; karst/lava tubes, rare large chambers, comprehensive ores/loot/statistics and all structure adaptations remain unfinished. No Minecraft chunks are pregenerated during geographic initialization.

SurfaceReference separately implements flow-band fractures, stable cover IDs, icefall cross-fractures, climate/shelter snow selection and moraine columns. Its settings serialize with worlds, but these natural features are not yet applied by the chunk generator. Four rule tests pass; actual placement and CPU/GPU work beyond the existing glacier kernel remain in progress. This separation is tracked explicitly and is not a completed snow/glacier-content gate.

## December 5 client memory recovery

ClientMemorySettings and pure ClientMemoryBudget are independent of Minecraft and persisted generation settings. ClientMemoryGuard is client-only: startup schedules a loading-distance budget before integrated-world join; the Neptune dimension activates pressure monitoring, and disconnect conditionally restores preferences. Changes are announced with actual heap and distances. Preflight does not send settings packets through a stale previous connection; active sessions synchronize only changed settings. Launcher heap arguments are unchanged. This is a loading safeguard, not aggregate process memory enforcement.

The hotfix retains chunk algorithm version 1 / settings format 2. The read-only landmarks command uses the current world's model. M5 surface integration remains preserved separately while the compatible crash fix is isolated.

## Natural glacier and snow assembly — chunk algorithm 2

The glacier geometry's bed/head, flow, speed, outlet and arc distance now feed SurfaceReference during on-demand Minecraft chunk assembly. Fixed four-block normal probes and a 32-block upwind probe derive slope/shelter; their physical radii do not depend on preview or chunk sampling resolution. Bounded column/surface caches retain coordinate-owned results. Final CPU material rules consume existing GPU/reference geometry, carve flow-band voids, place selected vanilla powder bridges, retain packed/blue glacier ice, add sheltered deep snow and small gravel moraine rims. No Minecraft chunks are pre-generated globally.

Vanilla freeze-top-layer decoration is filtered because it would cover explicitly open fractures. The new surface pass supplies ordinary vanilla snow instead. This also means broader natural water-freezing/seasonal behavior needs dedicated validation. Surface placement and height/vertical-column sampling use the same state assembly; heightmaps apply their actual vanilla block predicate, including powder-snow behavior.

Chunk DATA_VERSION 2 intentionally rejects version-1 development worlds rather than generating incompatible neighboring chunks. The separate 0.2.0-memory-fix release remains the compatible repair for existing first-terrain saves. Source version 0.2.1 retains that memory guard. The M5 integration stash has been restored into source; the stash is retained as recovery history.

## Bounded vertical assembly, version 0.2.2

Chunk geology now requests only the interval from minimum Y through the highest rock bed in that chunk. Material classification above every bed would return air and is never consumed by state assembly. Ice, water, moraine and snow remain separate surface rules. Above the highest bed the assembler passes an unused material value; the shared state function still decides the actual block. Empty sections above the highest visible block/water level are left in their initial empty representation. Outside-world bedrock walls explicitly retain the full section range. The world dimension still has all 4064 layers.

AssemblyMetrics records actual emitted geology voxels, visited section voxels, a full-height reference count and maximum buffers for one geology batch. These counters do not measure process RSS, graphics VRAM or a combined concurrent memory budget. A unit comparison verifies that shortened reference volumes exactly match the full-height prefix, and skipped classifications are air. Chunk algorithm version stays 2 because this is intended to preserve generated block states.

The opt-in GenerationOrderTest creates two actual Normal worlds with the same seed, opposite 5x5 chunk request order and a completed neighboring halo, disables random block growth, then compares every block state in the inner nine full-height chunks. A first-world array also classifies exact differences. Exact-version test-only inspection confirms vanilla feature indexing matches between worlds. At the 0.2.2 checkpoint this test failed in vegetation/surface blocks; the algorithm3 forest results below supersede that local failure. Retain the failing diagnostic; canonical feature placement/ownership still needs a solution preserving vanilla survival content.

## Native vegetation plans — chunk algorithm 3

Native vegetation previously read decoration written by neighboring chunks. Opposite exploration orders produced thousands of differing tree/ground-cover states despite identical feature indices. The new pass keeps the original biome placed features, configured tree generators, decorators and coordinate population/decorator seeds. A Neptune-only mixin defers stage-9 placed features from the ordinary feature loop; other feature stages, structures, Nether and End retain their existing engine paths.

VegetationPlanWorld is a private generation view over the current ChunkRegion. It reads shared geographic/geological/surface terrain plus writes from the current owner's native pass. Neighbor decoration is excluded from those reads. It records sparse writes and newly created block entities, evaluates height queries from that view, and then commits through the original region. Native structure bounding boxes act as read-only obstacles and reject vegetation writes, protecting structures/interiors. The view uses deterministic placement lighting; actual Minecraft lighting is still calculated by the engine.

At overlaps, logs/roots/nests outrank leaves, which outrank smaller vegetation; source chunk coordinates resolve equal ranks. Each chunk retains compact per-position priorities via Fabric's persistent chunk attachment API. Six bits encode material/coordinate priority; positions are packed relative to the fixed vertical profile. This supports partially generated chunk saving and proto-to-world conversion without relying on an ephemeral cache. Mutation occurs under the destination chunk lock and marks it for saving. No priority data is sent to clients.

The per-pass sparse-write budget is configurable with vegetation.maximumPlannedWrites (default 65536). Exceeding it fails explicitly. It affects resource admission rather than silently omitting vegetation. The maximum positional encoding is the physical chunk volume, not a dense allocation. New source uses chunk algorithm3 / mod0.3.0; older algorithms are rejected, with their existing release artifacts retained separately.

The canonical terrain view does not currently model every non-vegetation feature's mutations or every underground vegetation interaction. Wider biome, cave, feature-interaction, structure and long-exploration checks remain mandatory before full M6 acceptance. Beehive block-entity data is retained by the implementation, but dedicated natural-bee lifecycle validation is not yet complete. The forest block-state and interrupted-save results do not prove all-biome/entity/NBT determinism.


The current terrain revision retains Q16 precision through the upland/coastal calculation and combines local detail before the final floor operation. Rounding broad elevation and local detail independently produced intersecting step contours even after noise-coordinate precision improved. Fine relief uses amplitudes8/5/3 at64/192/512-block scales, bounded to16 blocks, with smooth256-block coordinate deformation. It is part of the deterministic geographic field before climate/drainage/erosion, not a per-chunk random overlay. Ocean/land placement, climate sampling and native structure grounding all sample the same versioned terrain. The focused engine test compares16384 real coastal solid surfaces against independent reference samples, excluding native wood/leaves from the terrain-height measurement.


## 0.4.1 vegetation stabilization checkpoint

The current source pins chunk algorithm9 (geography11, landscape4, settings2 unchanged). Each target chunk persists named native final-write candidates from its bounded nine-owner neighborhood, including losing alternatives. TallPlantBlock halves form same-owner atomic proposals; resolution uses material/owner priority and validates both halves against the complete projection over immutable terrain. Winning priority data is replaced from the resolution instead of retaining stale per-cell reservations. Native vine attachment faces merge additively and reconcile against available chunks without requesting new chunks. Kelp bodies and the terminal head form contiguous same-owner atomic columns; each member must satisfy native placement. Body-only fragments remain persisted alternatives but cannot masquerade as complete columns. Cactus, bamboo and sugar cane are not grouped into atomic plants by this adapter.

Static vegetation skylight queries use bounded reverse propagation against the owner's immutable reference and planned canopy, rather than treating every point below the highest block as dark. Four pure tests and ten actual stored Minecraft sky-light comparisons cover open sky, opaque roofs, leaf attenuation and the topmost build boundary. Partial block face occlusion, emitted block light and dynamic simulation are outside this reference helper's current scope.

This is a tested development checkpoint. Four-habitat order/support/candidate equality, interrupted disk reload and structure/client-update regressions pass at their recorded fixtures. Candidate payloads measured98819gzip bytes across36 sampled chunks; broader memory/performance and whole-world acceptance remain open. The deterministic Fabric packet-barrier regression/correction is confined to gametest sources and excluded from production. Chunk8 saves cannot reconstruct losing candidates and are not silently converted.


## Cubic migration: independent palette storage foundation

Source0.4.2-cubic-foundation is unreleased. Public0.4.1 and its normal4064-block world remain unchanged. The new CubePosition uses three signed integer16-block coordinates and floor division for negatives; it never passes through the lossy native BlockPos long. A separate CubeWorldDefinition pins seed, finite horizontal bounds, vertical bounds and generator fingerprint. Proposed bounds are-12288..12287 (24576 blocks), sea48:3239 blocks above the requested peak9048 and1336 below seabed-10952. These delegated engineering defaults are not installed as Minecraft dimension data.

NativeCubeSnapshot reuses actual1.21.11 ChunkSection/PalettesFactory block-state and biome codecs, with defensive copies and a signed-coordinate/versioned NBT envelope. Uniform air/water retain native zero-bit palettes. It avoids the native SerializedChunk section-Y byte wrapper. CubeFileStore independently reads/replaces one compressed, checksummed cube record with no column index or intervening-Y records. Its manifest rejects changed seed/bounds/fingerprint/format; file locks prevent concurrent owners; pending writes are forced and atomically renamed. Payloads are capped at2MiB. Disk accounting rounds files to the filesystem's reported allocation unit plus a metadata reserve and covers old+pending replacement peak. This is conservative accounting, not an OS-wide allocated-space measurement.

The first storage layout uses one record file per cube grouped by3D region directories. Container compaction, production I/O scheduling, aggregate process memory budgets and power-loss durability remain unverified; per-file overhead makes this a foundation rather than the final scalable save layout. Data currently contains block/biome palettes only, not block entities, entities, scheduled ticks or lighting. It must not replace a gameplay world's complete save.

Actual Fabric testing creates six standalone native sections at9048/-10952 and vertical neighbors, edits both sides of a cube boundary, and saves/reopens twice. The existing diagnostic world supplies only dynamic registries to these operations; the cube helper requests no Minecraft chunks or world blocks. The context world remains the old column preset, so this does not prove extended gameplay height, cube streaming, rendering, light or simulation. Current acceptance and exact native engine blockers are tracked in evidence/cubic-engine-audit.md.


## Cubic native query and bounded residency slice

CubePaletteView implements native BlockView over a resident-only lookup, using full integer block coordinates and floor-divided16-cube keys. Native collision shapes, BlockView.raycast and FlowableFluid height queries work across the tested cube boundary at9048/-10952. Missing in-bounds cubes throw an explicit CubeNotResidentException; queries never load data or substitute air. Positions outside configured bounds return VOID_AIR. Palette-only block-entity queries reject unsupported contents explicitly.

CubeResidency acquires immutable values through bounded worker/queue admission. Pending acquisition waiters plus live leases share the configured request cap. Before loader entry it reserves the maximum resident charge and a separate working-memory lease; pinned cubes cannot be evicted. Each duplicate acquisition gets its own releaseable pin over one loaded value. Only actively leased data is exposed by nonblocking peek. Cancellation retains request admission and bounded queued/running IO until completion, then refunds its failed-completion pin; cancellation does not promise immediate IO abortion. Loaders cannot recursively acquire cubes, and worker-owned shutdown is rejected. Shutdown belongs to a single owning lifecycle controller; concurrent closer completion is not part of this slice's contract.

NativeCubeRepository reads/validates or generates/persists palette records on those workers, checks payload/request identity, and supplies the native view. New generated records are written before publishing. Native palette cache charges use4096+16 times native section packet size, bounded by a configured maximum; these are conservative accounting estimates, not measured heap. Native decoding requires32MiB working reservation per load. The current repository supports immutable acquisition/query/unload/reopen, not transactional gameplay edits, lighting, tick/entity/container state or streaming.

Review found an admission/shutdown race: pending insertion preceded dispatch outside the shutdown gate. Dispatch now occurs under that gate, so close cannot miss an accepted undispatched load; rejection refunds admission before returning. User future continuations remain outside the state lock.113 unit tests include128 concurrent acquisition/close races and controlled duplicate, pin, queue, cancellation, failure, budget and shutdown cases. Actual native query/repository tests pass independently of vanilla columns.


## Ordered durable cube palette edits

CubeResidency.update accepts an open lease, a pure immutable-version mutation and a durable committer. A separate single writer preserves admission order across updates, uses a bounded queue and shares the loader working-memory budget. Pending writes join the global pending/live-lease claim cap and retain an internal cube pin. Before callbacks or IO, the old state plus a maximum-sized replacement are charged; failure keeps the old visible value/charge. Publication follows successful commit. Existing leases observe the latest committed immutable version, while previously captured snapshots remain unchanged. Accepted writes continue after user-lease release or result-future cancellation.

NativeCubeRepository.setBlock/setBlocks validate full signed coordinates and finite block bounds, copy native palettes, and atomically replace one cube's persisted snapshot before publishing. A batch is atomic within one cube, not across cubes. The palette format cannot carry block-entity contents, so inserting or discarding block-entity states is explicitly rejected. This data edit API does not run vanilla placement/neighbor callbacks, block events, lighting or scheduled ticks.

One owning controller stops admission and drains the accepted writer queue before successful closure. Forced/interrupted shutdown reports failure and requires the caller to inspect affected futures. Individual mutation/commit failures remain observable through their futures; successful close means work drained, not that every attempted edit succeeded. Native repository retains the file lock if core shutdown fails. Future continuations may execute on a worker: Minecraft world access and blocking dependent work must be explicitly dispatched to the owning game thread by the later world controller. Repository snapshots are thread-safe data, not an implicit permission to run world APIs on IO workers.
