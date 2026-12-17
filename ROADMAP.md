# Neptune roadmap

December17 mining checkpoint (unreleased): automatic new worlds select source5/geographic-cube-mining-v1; sources1–4 preserve their saved modes. Actual held mining connects tick-paced native breaking delta, correct-tool/native loot, enchantment-aware recorded durability, whole-stack escrow and block/item/native receipt recovery. Conservative item peak-disk checks reject capacity exhaustion before a redo decision. Directed native mining passes3m8s, item regression2m47s and placement/source1/source2 regression4m1s, with304 passing unit tests. The native mining gate covers actual mountain terrain, cancellation/packet bursts, terrain/component write faults, Silk Touch/wrong tools/tool breakage, full-inventory escrow, cold reload/pickup and a third open. BENCHMARKS.md records exact evidence and limits. This is an inert-block gameplay/storage slice, not complete survival, M6 or V1. Complete specialized block/tool/neighbor callbacks, scheduled/component saves, normal wood/ore/cave/vegetation progression and all amended content/performance/release gates under the unchanged full goal.

Final strict-state source repeats the full mining gate successfully in3m47s/304 units (mining-final-native.txt). One inventory save/readback peaks60.6461ms; synchronous persistence performance remains open. The inspected single-JAR development artifact bundles five dependencies and excludes test hooks, but is not published or accepted as the next complete playable release. Preserve the full active objective and continue normal survival/world simulation integration.

December17 independent-item checkpoint: `build geographyToolsJar runClientGameTest -PcubeItemSmoke` passes in3m41s with296 unit tests and actual format4/v2 singleplayer Q-drop/pickup, large Unicode book, oversized-data rejection/client resync, pre/post-decision write failures, moved/full inventory, quit/reopen and third-open checks. Items cross a cube boundary and remain spatially queryable while vanilla entity columns are deliberately HIDDEN; a raw native query is the negative control. Native tick freeze is respected. The combined survival/source1/source2 compatibility run subsequently passes4m36s with300 unit tests. These are integrated gameplay/storage steps toward M6; they do not complete survival mining, all component saves or V1. Later corner-teleport/vertical movement validation is recorded separately in BENCHMARKS.md. Public0.4.1 remains the latest published artifact.

Next gameplay work must connect real mining progress, native tool/loot rules and durable block/item outcomes to this independent item backend, preserving the placement/inventory guarantees. Continue death/respawn, fluids/ticks/block entities, 3D habitat/content integration and every amended performance/release gate. The full goal in GOAL.md remains active without a reduced scope.

Final item source passes3m27s/300 units after the handoff fix: actual eight-cube old-body support plus27 destination cubes no longer overcharges item simulation. Native item X/Y crossing, hidden-column query negative control, book/budget/IO/full-inventory/repeated reopen checks all pass again. Evidence is item-vertical.txt; native package inspection is item-package.json. This is the reviewable December17 item checkpoint, not a release or completion of M6.

December16 survival-placement checkpoint passes build/geography tools/290 unit tests and combined native source1/source2/new-format3 gates in9m40s. Native cost/refund/full-inventory recovery, pending-write quit, third reopen and stale-host/corrupt-primary negative controls pass. This is an unreleased engine/gameplay slice; survival mining, component/entity/tick integration, broad keyboard/mouse play and all amended content/performance/release gates remain required. BENCHMARKS.md retains exact logs and measured limits.

December16 active work: full amended V1 goal remains active in GOAL.md. The unreleased automatic cubic preset now creates explicit source format3 for survival inventory/edit ownership; original formats1/2 remain unchanged. The next release checkpoint still requires usable singleplayer exploration, collision, placement/breaking and save/reopen at both extremes, followed by all remaining simulation/content/performance gates. Current work integrates survival placement costs, failed-write recovery with moved/full inventory, actual pending-write quit and repeated reopen. Passing these cases does not finish survival mining, component/entity/tick integration or V1. See BENCHMARKS.md for exact native outcomes rather than treating an implementation as acceptance.

Tested stabilization checkpoint: source0.4.1/chunk9 retains atomic two-block native plant proposals, repairs jungle vine connectivity and samples actual canopy skylight. Build/86 unit tests and expanded native lighting at Y2031 before/after disk reload pass. The full four-habitat opposite-order gate passes for its named seed/fixtures; interrupted candidate save/reload also passes for24 chunks/7952 proposals, followed by exact resumed/reverse equality. Keep the released0.4.0 checkpoint immutable and preserve all later cube/content requirements.


## Governing revision — December 5

The user supplied the full world/geography/mob amendment and explicitly approved Minecraft 1.21.11. See REQUIREMENTS_UPDATE.md for all revised scope and migration gates. Historical milestone passes below apply to the tested1.21.10/4064-column intermediate engine only; they do not prove the new final cubic engine or expanded roster. Current development must stabilize/checkpoint terrain, port/verify1.21.11, implement audited independent cubes and rescaled geography, then complete all confirmed revised content and release gates. The old four-mob limit, particle-only plankton and final4064-column target are superseded. No automatic save migration is authorized. Keep the tested1.21.10 saving-fix release separate.

December 5 compatible saving-hang repair is prioritized before further content. Chunk algorithm3 remains unchanged so TestWorld1 can reopen. The user log identifies an unavailable structure request during native vegetation planning; the repair respects generation dependency bounds and calculates absent protection boundaries without requesting those chunks. Existing-world-copy and shutdown tests are recorded in BENCHMARKS.md. This is a scoped stability checkpoint; M5/M6 and all M7–M9 work remain active.

Authoritative scope and complete acceptance criteria: SPECIFICATION.md, section 23, including the December 4 amendment setting sea level +48 with unchanged centered vertical bounds. The user has authorized the full V1 product. All milestones and prohibitions remain in scope, and the persistent goal stays active until V1 is complete.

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

## Milestone 1 — complete on the tested Windows/RDNA3 environment

Implemented and verified: immutable global seed-derived geographic plans; configurable dimensions and budgets; deterministic CPU/OpenCL geographic sampling; versioned compressed tiled storage; bounded LRU/work queues/working reservations; standalone preview/export with regional zoom and cross-sections. The amended +48 default passes 21 unit tests, strict GPU comparison and a real Minecraft full-height save/reopen regression. Superseded sea-level-0 previews are archived. The full V1 product goal remains active.

| Acceptance criterion | Evidence / remaining check |
| --- | --- |
| Same seed gives reproducible geography | Four seeds reproduce packed global plans/fingerprints; exploration-order tests pass |
| Fits configured memory limits | Full coarse world generated in 64 tiles; cache/backpressure/eviction/storage-limit tests pass; managed scope is explicit |
| CPU/GPU consistency | 473200 values match exactly across negative/high-bit inputs; GPU-persisted tile reloads on CPU and adjacent CPU edge matches |
| No visible tile seams | Every field's shared halo matches at negative/positive tile edges; interpolation/shared-resolution-node tests pass; maps inspected |
| Standalone preview | Extracted tool runs with just Java, exports maps/cross-sections and measured results; CPU reload PNGs matched byte-for-byte |
| Sea-level +48 amendment | Source/defaults/spec/debug test updated; final build/client/standalone preview passed; saved metadata records +48 and unchanged bounds |

## Milestone 2 — complete for the continental/tectonic foundation on tested seeds

Continental groups, calibrated ocean coverage, moving plates, all six boundary classes, initial elevation/basin/mountain/volcanic fields and continuous boundary segments are implemented. The strict GPU quality gate passes three full-world seeds: five major landmasses each, ocean fractions 75.09–75.14%, intercontinental ocean gaps 95–106 km, motion-consistent boundaries, and zero sampled misplaced high-mountain/strong-volcanic fields. Evidence: evidence/milestone2-quality.txt. This is the tectonic framework; final ocean bathymetry/islands, mountain morphology, climate and erosion remain in M3/M4. No playable geographic generator is shipped yet.

## Milestone 3 — complete for sampled geographic datasets on tested seeds

Algorithm 3 implements configurable calibrated shelf/slope/abyss/basin/trench depth bands, continuous convergent trenches, divergent ridges, transform cliffs, tapered submarine canyon paths, and plate-related hotspot/arc/ridge volcanic chains with submerged foundations and occasional enclosed crater lakes. Build and 23 unit tests pass. All 1014000 sampled CPU/GPU values match exactly. Three full-world 256-block quality grids meet depth targets; deepest sampled depth is 1950, every >1400-block sample has convergent influence, and long connected trench components span 51–87 km. Standalone exports and CPU reload are checked separately. Evidence: evidence/milestone3-ocean-verification-fixed.txt. These are geographic datasets; Minecraft integration and natural material placement remain M5/M6, and further terrain morphology remains M4.

## Milestone 4 — complete for geographic datasets on the tested Windows/RDNA3 environment

Algorithm 7, landscape format 2 and regional format 2 implement mountains, folded/subordinate relief, climate/rainfall, global drainage/lakes, curved rivers and valleys, initial biomes, hydraulic incision and local conservative thermal refinement. Java 21 build and 41 unit tests pass. Global drainage is acyclic and conserves runoff across three complete worlds. Connected high mountain belts span 49.9–69.1 km; sampled peaks reach 1886/1950/1950 blocks above the +48 datum. CPU/OpenCL geography, climate and resident-buffer erosion match exactly. Independent regional tiles and block interpolation along their shared borders agree, including GPU-written data reopened on CPU and adjacent CPU generation. The extracted standalone tool reproduces all 17 PNGs byte-for-byte. Maps/cross-sections were inspected and conspicuous river corners/coastal quantization were corrected. Evidence: evidence/milestone4-final/ and milestone4-final-checkpoint.txt.

This milestone's acceptance scope is geographic ridges/valleys, consistent drainage and local tile continuity. Actual geographic Minecraft chunks, vegetation, lake/river fluid updates and their performance remain mandatory M6/M9 gates. Small coarse-lake water transition gaps are documented for those tests; no full fluid or gameplay claim is made. Glaciers and their alpine morphology are M5 work. Full V1 remains unfinished and the goal stays active.

## Milestone 5 — in progress

Implemented and tested intermediate content: 53 selected stone/environment building blocks, all required block/item assets, original textures, 84 recipes/advancements, mining/shape/vanilla stone-material tags, full solid deep snow with leather-boot slowdown exemption, and identifiable powder-snow texture. Java 21 build, 43 unit tests, actual client/integrated-world save/reopen and production JAR initialization pass. Evidence: evidence/milestone5-blocks/ and milestone5-block-client-smoke.txt. Glaciers, glacial erosion/crevasses, geological formations and natural snow distribution remain required M5 work; M5 is not complete.

The subsequent geology checkpoint implements a versioned column/volume sampler: plate-related sedimentary provinces, thick displaced/folded beds, metamorphic material relationships, deep crust/plutons, volcanic foundations and rare carbonate spring deposits. Java 21 build and 47 unit tests pass. Strict OpenCL tests compare 4710656 synthetic full-height/relative material values across four seeds. Actual-world preview compares another 2084864 values with CPU and 1560576 values in reversed smaller batches. All match exactly; standalone CPU exports reproduce all five PNGs and three raw section snapshots byte-for-byte. Evidence: evidence/milestone5-geology-final.txt, milestone5-geology-standalone-cpu.txt and milestone5-geology-export-parity.txt. Geological Minecraft placement, glaciers and natural snow distribution remain unfinished; M5 is still in progress.

The initial glacial mass-routing component now passes 51 total unit tests and three complete 956484-cell landscape checks. Snowfall equals melt plus marine calving plus closed-basin retention exactly; all routed edges descend the actual terrain, and repeated networks match at 17216712 field values. Cold accumulation regions feed source-free ablation tongues. This is the CPU graph stage over existing CPU/GPU climate/terrain, not completed glacial morphology: continuous ice surfaces, curved valley carving, cirques/moraines/fjords, crevasses/icefalls and natural snow placement remain required. Evidence: evidence/milestone5-ice-flow-initial.txt and milestone5-ice-flow/benchmark.json.

The next checkpoint adds glacial geometry format 3 and terrain kernel/reference version 2: shared curved paths, non-ascending node ice elevations, bounded U-shaped erosion, smooth accumulation cover and compressed persistent geometry. The current Java 21 build passes 58 unit tests. Strict synthetic CPU/OpenCL comparison passes 1597536 fields; a refined actual-world region/section passes another 2105344. Three complete geometry snapshots reload with 22955616 matching values, 106455 checked non-ascending icy edges, 101400 CPU/GPU regional values and 104544 reversed overlapping-batch values. Independent Java-only CPU export reproduces five PNGs and the section CSV byte-for-byte. Evidence: evidence/milestone5-glacial-final-checkpoint.txt, milestone5-glacial-quality.txt and milestone5-glacial-export-parity.txt. Crevasses/seracs/icefalls, moraines and associated lake/fjord shaping, natural snow/powder placement and Minecraft assembly remain unfinished; M5 is not complete.

The surface-feature reference now defines connected flow-space crevasses, icefall fracture families, configurable 80/15/5 cover classes, sheltered deep/rare powder snow and moraine columns. Four unit tests exercise those rules and configuration. This reference is not yet connected to Minecraft chunks; its natural-placement gates remain open.

## Milestone 6 — early integration in progress

To obtain a usable world and actual engine feedback, the existing datasets were connected to Minecraft while unfinished M5 surface features remain open. Normal new worlds use a registered geographic generator and biome source. The runtime binds the actual world seed, persists physical settings/versions, initializes climate/drainage/glacier snapshots, uses bounded compute workers/caches, samples geography on demand and assembles full-height chunks. Vanilla feature integration supplies vegetation; initial coordinate-owned cave links and surface-relative vanilla ore veins preserve basic resource access. The vanilla spawn search receives a geographic land candidate, preserving its later checks and bonus-chest path. Nether/End generation is unchanged.

Actual client/integrated-world tests pass for the normal preset, +48 sea/full vertical range, dry forest spawn, natural bottom bedrock, nearby wood/common/diamond ores and cave air, an exceptional mountain, a deep trench, saved player blocks and exact mountain/trench heights after disk reopen. This is a first terrain development checkpoint. M5 completion, complete M6 determinism/statistical ores/structure/cave/fluids tests, later content and release performance acceptance remain required; neither M5 nor M6 is marked complete.

## Later milestones — pending

| Milestone | Scope | Acceptance focus |
| --- | --- | --- |
| 7 | Exactly four aquatic mobs, bioluminescence, vents, underwater atmosphere | Intended behaviors, strict populations, measured ambience cost, no roster expansion |
| 8 | Wrecks, redstone lighthouses, alpine camps, archaeology, clouds | Geographic placement, modest loot, working redstone, storytelling, no cairn blocks |
| 9 | Profiling, memory/frame/chunk optimization, exploration/extreme-height playtests, balancing, release | Reproducible build, full required functionality/tests, honest limitations/performance, install instructions, no prohibited expansion |

At each milestone compile, run automated/relevant smoke tests, record actual results, update status/issues/design decisions, and produce a reviewable working checkpoint. Performance targets remain 20 TPS, 60 FPS and configurable memory near 24 GiB, with actual benchmarks required before claims.

## December 5 crash-recovery checkpoint

The user-reported heap exhaustion takes priority over content. A compatible build adds announced heap-based loading distances, pressure response, preference restoration and actual-seed landmarks. Unit tests, normal full-height/geographic regression, production dependency-load smoke and actual 2 GiB reproduction are recorded in BENCHMARKS.md. A workspace copy of the existing user save reopened and saved with chunk version 1. M5/M6 remain in progress; this repair completes no later milestone or performance gate.

## Natural surface integration — chunk algorithm 2

The surface reference is now connected to actual chunks, height queries and column sampling. A bounded real-world discovery run found regular snow, open fractures, powder bridges, sheltered deep snow and moraine gravel. All five passed actual block/heightmap checks and close/reopen persistence in the expanded client regression. Their discovered locations are now fixed seed-specific engine fixtures; the tests do not place these features. Build/unit checks pass 67 tests, including fixed-radius shelter/moraine probes. This advances M5 and early M6; wider glacier morphology, associated lakes/fjords, physical snow/ice behavior, distribution statistics and broader exploration remain required. M5/M6 are not declared complete.

## M6 vertical allocation and order diagnostics

A new engine-level forward/reverse exploration test confirms a vegetation/surface determinism failure across nine complete 4064-high chunks, including natural trees. Native feature indices match; sampled underground blocks agree. The regression remains failing and full M6 acceptance remains open. Bounded vertical assembly now eliminates geological classification above all rock beds and empty upper-section writes while retaining full dimension height and current surface rules. Unit prefix/air parity passes; actual assembly counters and engine regression results are recorded separately in BENCHMARKS.md. Aggregate memory enforcement, vegetation ownership, full ore/cave/structure/fluid validation and gameplay profiling remain required.

## Native vegetation determinism checkpoint

The recorded forest failure is corrected on the tested seed/region. Forward and reverse 5x5 requests now produce identical hashes across nine full-height inner chunks (9363456 states per world) and362 natural log blocks. An interrupted variant saves after12 requests, reloads23chunks with exact packed overlap priorities, finishes generation and matches uninterrupted reverse order; plant support checks pass. Native placed features and configured generators remain in use; vegetation is not removed or clipped at chunk edges. New chunk algorithm3 isolates this incompatible placement revision. Normal full-height/surface/resource/save/reload and packaged entrypoint regressions pass. M6 remains in progress: other seeds/biomes, native feature/cave/structure interactions, entity/block-entity lifecycle, ore statistics and exploration performance still need acceptance evidence. M5 morphology and all M7–M9 scope remain active.

Compatible saving-hang checkpoint verified: build/71unit tests, packaged startup to unaccepted EULA, copied TestWorld1 hold/save/close with eight native protection masks, standard full-height/geographic regression and interrupted forest-order regression pass. Replacement is releases/saving-fix/neptune-0.3.0-development-all-in-one.jar. Full V1 and later acceptance gates remain active; performance catch-up warnings are documented.

## Minecraft1.21.11 terrain and structure stabilization — December5–6

The explicitly approved target is ported and pinned. Actual client launches, native underground structure placement and disk reload pass. The exposed-trial-chamber regression counts17 genuine spawners below the entire seabed footprint. Surface temples use finite protection; late writes to tracked chunks publish block/light updates. A deliberate missing-publication control fails, while the repaired fixture and294912-state client/server comparison pass. The first precision-only shoreline screenshot remained unacceptable and is retained; terrain refinement and exact-camera visual acceptance are being verified separately.

Current intermediate engine uses geography algorithm11, landscape4 and chunk8/settings2, sea+48, Y-2032..2031. It does not implement the approved final cubic architecture or new height targets. Historical1.21.10 passes and algorithm3 save compatibility do not apply to this incompatible checkpoint. M5/M6, the broader habitat/support-order gate, cube migration and all revised later-content/performance gates remain open. No existing user save is converted.


The1.21.11 intermediate-column M0 checks are revalidated by the actual client runtime: ten codec boundaries, extreme block/entity/fluid/network/save/reload and native nautilus presence pass. Focused terrain/native-structure and full normal-world regressions pass; five natural surface features have current-version recorded sites and disk reload checks. The0.4.0 development checkpoint is packaged as one JAR with dependencies under releases/1.21.11. M5/M6 and all revised cube/content/performance gates stay open. Next stabilization gate is the broader jungle/desert/taiga/deep-ocean opposite-order/support test; its earlier failing vine evidence is retained.

December11:0.4.1 stabilization artifact is published with its exact hash and measured evidence.92 unit tests, four habitat opposite-order/support/catalog gates, interrupted disk persistence/resume, native structures/coasts/client updates and packaged entrypoint smoke pass. This checkpoint does not complete fullM5/M6, cubic migration or any revised later milestone. Continue the full approved specification.


## Cubic migration C1 — storage foundation verified, engine slice open

Exact1.21.11 engine audit and independently addressed native palette storage are implemented. Build/100 unit tests and actual native six-cube save/edit/reopen checks at9048/-10952 pass. Proposed16³ cubes and-12288..12287 storage bounds preserve the requested geography/headroom; they do not change the normal-world engine.

Remaining C1 gate: cube request/generation/residency lifecycle with bounded work/cache budgets, no full-column prerequisite, actual server/client cube streaming and rendering at both extremes. Subsequent gates include wide block-position interactions, collision/entities/pathfinding, block/fluid ticks/redstone, lighting/skylines, cross-cube structures/features, complete entity/container persistence and independent horizontal/vertical render/simulation ranges. Preserve existing geography while versioning/rescaling its intermediate height/depth caps. Storage-only tests do not complete any of these gates or fullM6.


C1 follow-up: native BlockView collision/raycast/cross-cube fluid queries and bounded asynchronous immutable cube acquisition are verified.113 unit tests cover queue, pending/live-lease caps, working/resident reservation, pinning, cancellation, failures and shutdown, including128 close/acquire races. The actual repository uses only requested signed-Y cubes and reloads disk data without regeneration. Still required before the C1 engine gate: transactional edits, complete cube components, actual Minecraft world authority, server/client streaming/mesh lifecycle and independent distance settings. Query/source tests are not gameplay-height acceptance.


C1 data-authority follow-up: ordered durable per-cube palette edits pass123 unit tests and actual native six-transaction close/reopen and budget-failure fixtures. Accepted writes drain after lease release/closure; failed commits retain prior cache/disk state. This provides the backend needed for a later world controller, not gameplay block placement. Next required integration remains explicit cube network/session/interest ownership and client mesh lifecycle, then world authority and complete cube components/ticks/light/entities/container state. No tall-column substitute or reduced final scope is accepted.


C1 transport follow-up: exact1.21.11 Fabric Begin/Data/Forget/End payloads now connect the independent native cube backend representation to a bounded client palette scene, with capability negotiation, explicit signedXYZ, ordered application receipts, encode/decode admission and lifecycle cleanup. Actual integrated-client transport is tested separately with `runClientGameTest -PcubeNetworkSmoke`; measured outcomes are in BENCHMARKS.md. It does not complete the C1 gameplay engine gate. Next work remains repository-to-interest ownership, independent horizontal/vertical residency, mesh/light lifecycle and actual world authority, followed by full native interactions/ticks/entities/save components and all remaining geography/content/performance requirements.


C1 interest ownership follow-up: finite independentH/V windows, bounded async repository acquisition, visible/retiring pins, negotiated client count/byte credits, current-key settlement and graceful application-ACK unload/End are implemented.171 tests and actual cube-interest movement/revisit/replacement/vanilla Nether travel pass; exact results in BENCHMARKS.md. This closes the repository-to-scene request/ownership link. C1 still requires real client mesh/light lifecycle and native world authority at both extremes; gameplay interactions, simulation, full save components, final rescaled geography and all later content/performance requirements remain. The next concrete integration is native model/fluid mesh construction and rendering over independent cube neighbors, preserving Minecraft textures/layers rather than substituting flat diagnostic surfaces.


C1 native geometry follow-up: immutable18³ render views, FRAPI native model/fluid tessellation, explicit CPU allocator caps, persistent budgeted VBO/IBOs, camera-relative native texture pipelines and extraction/draw separation are implemented.173 tests and actual extreme-Y geometry, atlas UV/shared-water boundary, GPU budget/reload/stale-epoch and live Forget cleanup checks pass. Captured images and timings are in BENCHMARKS.md. This proves the geometry part of independent rendering; C1 remains open for automatic bounded mesh scheduling, actual lighting and Minecraft world authority. Native void death in the first low-viewer fixture is a retained negative control, not repaired gameplay. Continue into bounded asynchronous meshing/cache plus independent complete cube components/world interaction/simulation, preserving all revised geography/content milestones and final performance gates.


C1 asynchronous cache follow-up: bounded native worker capture/tessellation and incremental owner-thread GPU publication now follow cube changes after explicit scene activation. Shared physical claims survive stopped/replaced caches; epoch/model reload rebuilds incrementally; empty/missing support and native Forget cleanup are tested.180 tests, native async ownership/reload fixture and both-elevation geometry regression pass. This moves the expensive builder off the render thread but does not establish release FPS/TPS or cubic world authority. Prioritize the actual resident cube World read/collision/3D readiness/player movement seam next, following the exact authority audit without allocating full-height native columns; then validated wide durable interactions and complete simulation/save components. Preserve every revised geography/content/performance milestone.

## December11 native World/collision integration — bounded slice, in progress

Unreleased0.4.2 now connects independent palettes to actual native World reads, collision shapes, normal survival movement, 3D fluid readiness and dataset-relative void damage. Eight new readiness tests bring the unit suite to188. Native high/low fixtures prove client input, authoritative server movement, half-block stepping across X/Y cube boundaries, held unavailable packet/movement, retained floor after visual Forget, static water contact, cleanup and unchanged inactive Nether/End authority. Exact commands and counter limitations are recorded in BENCHMARKS.md.

This advances the required cubic vertical slice without completing the cubic engine gate. Next: dynamic physics/authority residency and safe transitions, remove native player column prerequisites, full-width interactions/durable edits and coherent updates, actual lighting/ticks/entities, cube-order geographic generation and full amended content/performance/release validation. Preserve all prior milestone requirements and public0.4.1.
## December11 independent network physics ownership

Protocol2 now carries visual and physics memberships independently through one ordered bounded session. Client aggregate residency and explicit server role reservations are tested; a shared-pool acquisition refusal is retryable without increasing the configured pool. The actual high/low survival fixture now uses received PHYSICS data and ACK-gated server snapshots, retaining125 physics leases when visuals shrink to1. New pure tests bring the suite to201; native role codec/ownership/replacement/respawn/disconnect and survival/version/withdrawal checks are recorded in BENCHMARKS.md.

This is the prerequisite for safe automatic movement-driven interest, not completion of it. Next build the world-session coordinator and dynamic domain/physics interest with prepared actor handoffs, then remove native player columns and complete wide edits/simulation/lighting/geography/content/release gates. Full goal and all amended requirements remain active.
## December11 automatic following for prepared actors

211 unit tests plus actual high/low forward/reverse movement now pass. Exact source-owned domains grow/retire with physics interest, server demand follows the actual player and includes mandatory body support, and the native mesh window follows independently. Both survival walks passX65 and return, crossing four horizontal cube boundaries plus vertical slab steps.1644 owner-tick comparisons verify pending/applied/retired domain publication in the final combined native/network run. Tests retain previous ACK-version, static-water, void, missing-support and visual-unload checks.

Next implement the world-session coordinator for server-authoritative attachment and prepared teleport/load/respawn handoff. The audit in evidence/cubic-session-bootstrap-audit.md identifies native pre-join positioning/tickets and both simulation paths that must be gated while support loads. Native column removal, wide editing, complete simulation/lighting/geographic/content/release acceptance remain open. This completes only prepared-actor following, not the full cubic migration or V1 goal.
## December14 prepared runtime actor handoff

Unreleased protocol3 and CubeWorldSession now connect the previously separate prepared-actor APIs.220 unit tests and the actual combined client session/network diagnostic pass. A controlled delayed physics load holds only player simulation while networking/world ticks continue. The coordinator binds received physics, confirms the native teleport and releases both sides at+9048 and-10952; explicit return to native support permits detach/Forget/End cleanup. Insufficient role capacity rejects before a hold or request is installed, and premature client release is rejected even with an existing ready authority.

C1 remains in progress. Next integrate configuration-stage saved-player preparation and respawn restart, then eliminate native player column prerequisites. Complete wide durable interactions, actual light/tick/entity/container simulation, independent distance controls, final cube-order geographic generation and all revised geography/content/performance gates. The current single awake/unmounted actor API is a tested slice, not final cubic or release acceptance.

## December14 persisted player bootstrap slice

Explicit existing-dataset bootstrap now survives actual native player save/reopen at+9048 and-10952. Configuration knowledge precedes vanilla spawn preparation; scoped holds are installed before server admission and the first local actor tick, then adopted into the tested physics/native-teleport/release sequence. A controlled disk delay proves both ages remain0 while world/network progress continues, with saved velocity and fall state retained.225 unit tests and the first full native two-reopen gate pass; measured evidence is in BENCHMARKS.md.

C1 remains open. This is an explicitly selected existing-palette dataset, not final geography activation or complete cubic saves. Next prepare respawn/dimension reentry and remove the audited PrepareSpawnTask/native player column prerequisites. Full-width interactions, block/entity/container/tick/light persistence and simulation, geographic cube generation/order, independent simulation controls and all revised content/performance/release gates remain required. No public release or silent save conversion is introduced.

## December14 same-world native respawn integration

The next required actor-lifecycle slice now handles actual survival death and native replacement, including a request made before Begin can apply. Same-world physics/session ownership survives entity replacement; target readiness and native teleport confirmation still fence release. The native fixture covers delayed support at+9048/-10952, stale old-player RELEASE rejection, explicit cancellation of unfinished preparation, duplicate early requests and a close guard. Outgoing forced native Nether respawn ends the cubic scene without disconnecting the new player. Exact evidence/limitations are in BENCHMARKS.md.

C1 remains in progress. Prioritize native target resolution/preload and cross-dimension cubic reentry alongside removal of PrepareSpawnTask/player column prerequisites, then full-width edits, block/entity/container/tick/light persistence and simulation, geographic cube generation and all amended content/release gates. Same-world forced-point tests do not prove remote beds/anchors, full save components or the final playable engine.


December14 spawn preparation component: bounded independent palette prefetch and separately reference-counted native entity IO pins are implemented. Exact1.21.11 startup audit is evidence/cubic-spawn-ticket-audit.md. Native PrepareSpawnTask integration and ownership handoff remain pending; no milestone or native-column-elimination acceptance is newly claimed.

December14 configuration integration now replaces initial/refresh native spawn terrain tickets for exact acknowledged supported saved Overworld actors. Native entity IO readiness/restoration is preserved and configuration palette ownership survives through the runtime actor handshake. Focused actual high/low pre-actor delay, saved native entity restoration, zero native spawn-ticket calls and map/pin handoff checks pass. Native runtime column elimination, full cube components/persistence, production geographic generation, unsupported saved actor components, fault injection and all remaining amended V1 content/performance/release gates remain required. This supersedes the prior component-only pending status for this specific startup path; no full milestone or product completion is claimed.

December14 failure follow-up: actual pre-actor read error, clock timeout and pending-read cancellation/recovery checks were added. They exposed rapid singleplayer world-close transport ownership stranded by native closed-connection queueing. The event-loop submission repair and bounded physical drain are implemented. See BENCHMARKS for measured outcomes. Next full-world integration still requires automatic visible cube rendering with real lighting, geographic cube generation at the amended scale, native runtime column replacement and full save/simulation/content/performance acceptance. Failure handling is necessary foundation work, not a replacement product or reduced feature scope.

Final packet-close/failure verification: synchronized saved bootstrap/network/respawn passes5m18s; separate fault/recovery/rapid-close gate passes1m20s;225 JUnit tests have zero failures/errors. No full milestone, rendering integration or performance-target completion is implied.

## December14 independent light and renderer data checkpoint

C1 remains in progress. A bounded full-signed-coordinate CPU light solver reproduces actual1.21.11 stored sky/block values for a48-cubed native fixture, including complete recomputation after removing an opaque light source. The same optics at+9048/-10952 feed actual native block/fluid mesh vertex lightmaps.235 unit tests, native integration and a standalone64MiB-heap numeric benchmark pass; exact measurements are in BENCHMARKS.md.

This completes a tested light calculation component. Production exterior sky/boundary acquisition, amortized optics capture, versioned bounded light publication/cache, edit invalidation, persistence/network and gameplay queries remain open. Automatic cube mesh activation/following must consume those owned light fields. Native runtime column replacement, amended geographic relief and all remaining simulation/content/release gates stay required; public0.4.1 remains unchanged.

## December14 frozen optics and computed-light GPU integration

C1 remains open. The expensive independent-palette optics path has moved off the owner: preparation copies only bounded immutable palette references plus known exterior values. The existing asynchronous renderer can now extract native optics, solve light and build geometry in one retained worker job. Native tests pass missing-exterior deferral, stale-scene ownership, actual computed-light GPU publication, reload and Forget cleanup. Full native stored-light/edit comparisons and both extreme-Y CPU vertex checks still pass;235 units pass. See BENCHMARKS.md for measured costs and scope.

Next product integration requires a real geographic/direct-sky/boundary source and automatic world-owned mesh activation, rather than another fixed-light scene. The source must preserve missing-data failure, version invalidation and all retained input/build budgets. Expanded geography, native runtime column replacement, complete simulation/save components, amended content and full release acceptance remain required.

## December15 expanded geographic model for independent cubes

Algorithm12/relief revision3 provides an explicit geographic profile for the amended vertical scale, sharing the existing continental/plate/climate/drainage/erosion/glacier/geology implementation. The tested bounds include construction/geology headroom, while terrain targets remain sea48, peak ceiling9048 and deepest floor-10952. Wider mountain/coast/fold geometry and depth-based volcanic foundations replace reuse of vertically stretched old shapes. Three sampled seeds retain74.64..74.71% ocean, high terrain8602..8761 and deep floors-10215..-10877. Exact CPU/OpenCL parity, bounded extreme-Y geology requests, legacy hashes and profile persistence gates pass; BENCHMARKS.md records scope.

C1 remains incomplete. These are geographic datasets, not automatically generated/saved/ticked Minecraft cubes. Implement a real independent geographic cube generator from the retained pipeline, request only the required16 vertical samples, and verify native cube order/save/reopen and visible world integration. Automatic light/exterior acquisition, runtime column elimination, full component simulation/persistence, revised habitat/ecology calibration and all content/release gates stay required.

December15 user atlas review adds a required geometry refinement after the native cube-source integration: more varied continental size/spacing, elongated/irregular outlines, peninsulas, inland seas and occasional connecting landmasses. The current rotational four-lobe model remains inadequate for that direction. Boundary/trench geometry also needs coherent large-scale irregularity beyond the current visibly polygonal edges. Use a new dataset identity; preserve current reproducibility and all remaining engine/content/performance gates.
## December15 native geographic base terrain

The real NativeCubeRepository.Generator now assembles requested cubes from expanded geographic, climate/drainage, regional erosion, glacier, snow and geological data.13 native cubes at discovered high/deep sites and engine extrema pass CPU/OpenCL equality across opposite order/concurrent scheduling, disk reopen and a durable edit. Every source call requests4096 geological voxels. Shared sampler refactoring retains the existing four-habitat native block/catalog/support regression;243 unit tests pass. Exact evidence and costs are in BENCHMARKS.md.

C1 remains incomplete: normal-world source/controller activation, real lighting boundaries/render ownership, complete cubic feature passes and full simulation/persistence still require integration. The new source lacks caves/ores/vegetation/structures and finalized volumetric habitats; these remain full required scope. The next geographic task is the user's continent/boundary morphology revision, using a new dataset identity rather than silently reshaping current data.

## December15 continental morphology13/relief5 (unreleased)

The user's atlas direction now has a working first implementation in the cubic geographic model: unequal/spatially varied continental nuclei, bent continuous spines, tapered branches, optional negative inland basins, multiscale coast variation and coherent invertible plate deformation. Bounded placement supports both separated and connected groups. Algorithm13/relief5 has a new identity; legacy11 and prior cubic12 data remain distinct. Native source/controller activation, final terrain aesthetics and all broader C1/content/performance gates remain incomplete. The public0.4.1 JAR is unchanged.

Keep three-seed morphology measurements and global/regional atlas inspection alongside CPU/OpenCL parity. Raster components are sampled landmasses, including sufficiently large volcanic islands; they are not a replacement for configured continental membership. Do not guarantee a particular number of connected continents or a calibrated interconnection frequency from three seeds. Review remaining blunt tips, border clipping, basin shapes and volcanic spacing in player worlds before full aesthetic acceptance.

## December15 certified interior lighting

The actual mesh worker can now publish an interior whose light is proven independent of unknown exterior values. Minimum/maximum solves retain the native optical rules. Unresolved interiors defer without repeated work or held reservations. Native oracle/vertex, async GPU/Forget and actual generated seabed gates pass; BENCHMARKS.md records exact scope. The earlier requirement for every exterior face to be exact is superseded for certified interiors only.

C1 remains incomplete. Next connect an authoritative world-owned geographic/edited-column sky-occlusion source and its invalidation lifecycle, then automatic source/light/render activation. Open-air surfaces still cannot infer their sky merely from a local palette halo. Complete native column replacement, cubic feature passes, component simulation/persistence, full amended content and final performance remain required. This checkpoint does not change the public0.4.1 mod or mark a full milestone complete.

## December15 generated and edited direct-sky authority

A real background sky source now derives ray blockers from the geographic base model plus actual durable cube overrides. Native surface lighting responds to a roof atY11000, persists across reopen/removal, and supports a dug vertical shaft through generated material. Pending writes prevent proofs; failed/corrupt IO fails closed. This supersedes the previous absence of an authoritative direct-sky source, but does not complete its world lifecycle integration.

Next integrate a bounded shared horizontal certificate cache with revision/invalidation ownership and ordered sky metadata delivery, then activate geographic source/light/rendering through a world-owned controller. The current source uses a conservative global repository epoch and explicit background callers; it is not automatically selected by Normal worlds. Full cubic simulation/save components, native column replacement, feature/habitat passes, amended content and release performance remain required. Public0.4.1 stays unchanged.

## December15 bounded shared sky cache

The shared cache now reuses actual geographic ray certificates across requests and vertical views. Footprint-specific revisions supersede the old global-epoch limitation: unrelated writes retain current proofs, while writes anywhere above/below the affected footprint retire them. Bounded LRU identities, active-write barriers, shared refreshes, retained lease budgets, cancellation and drained shutdown are tested. Native geographic cache tests retain the roof/shaft/fault/save/reopen behavior and verify real warm reuse/pinned-capacity handling.

Next add ordered server/client sky metadata and invalidation delivery using the existing session/sequence/receipt/accounting fences, then connect a world-owned geographic source/light/render controller. The cache is currently explicit, with constructor-supplied budgets and no automatic Normal-world selection. Full physics/simulation/component saves, native-column elimination, generation/content and performance release gates remain required; public0.4.1 is unchanged.

## December15 ordered sky delivery

Sky metadata and invalidation now use the real bounded Fabric stream, protocol5, with shared sequence/application receipts and physical encoder/network accounting. The client retains bounded immutable ray data and can capture certified exterior intervals from it. Visual palette updates retire prior proofs; sky changes cancel dependent meshes at every loaded height. Actual geographic roof tests verify invalidation-before-edit and stale source rejection. See BENCHMARKS.md for final gate scope.

Next bind the geographic model, repository, shared sky cache and ordered stream to the world-owned singleplayer controller, activate certified rendering from client resident rays, and test movement/save/reopen and edits through that controller. The explicit edit API contract must be installed before normal gameplay edits can rely on remote sky. Native-column replacement, complete simulation/component persistence, feature/content passes and release performance remain required. Public0.4.1 stays unchanged; C1/full V1 are incomplete.

## December15 geographic actor/view integration

World-owned CubeGeographicRuntime now joins the actual geographic repository, shared sky cache and actor coordinator. Optional sky interest shares bounded horizontal proofs across vertical terrain, reserves negotiated bytes, retires stale/palette-invalidated rows through receipts and activates client certified rendering through protocol6 view controls. The initial actual Minecraft actor gate stands a survival player on generated mountain terrain with automatic lighting/meshes and drains both roles/sky on detach; this is a real joined engine path, not a placed fixture platform.

Continue normal-world/prejoin geographic selection and saved model ownership, matching visual support halos, gameplay edits with durable palette/sky publication, and actual save/quit/reopen/exploration at both extremes. The current runtime is explicit; default Normal worlds still use the intermediate column generator and public0.4.1 remains unchanged. C1/full V1, all revised content and sustained performance remain incomplete. See BENCHMARKS.md for the final selected gates and limitations.

## December15 saved geographic startup

Saved geographic worlds now have an explicit versioned source descriptor, complete geometry settings and background model lifecycle. The production configuration/bootstrap path reopens that source before cube preparation and automatically attaches its terrain/sky/session/rendering to the saved actor. Initialization progresses through startup owner tasks as well as normal ticks, avoiding a configuration/end-of-tick dependency cycle. Legacy palette-only selections retain their separate mode and no old world is silently converted.

Next connect new-world creation/default selection and initial geographic spawn to this saved-source path, then implement actual player block placement/breaking with durable palette/sky publication and full component persistence. Reopening an explicitly selected geographic world is not proof that an ordinary newly created Normal world already uses it. Preserve both source modes and all original/amended content/performance gates. See BENCHMARKS.md for the final selected test scope, including retained failures.

## December16 automatic cubic world birth

The explicit Neptune Cubic World development preset now selects and persists the geographic source from ordinary world creation. Background dry-land search plus a budgeted native sky proof chooses the initial point; a first-time player's native position fallback enters the existing independent support and actor handoff path. No test-created source/repository/session/spawn is required. Source world/border metadata precedes marker publication. Independent visual/simulation profiles are configurable and persisted.

Continue durable input-driven block placement/breaking and component integration, support halos, generation feature/content passes and final Normal/default migration before a public playable replacement. Keep existing world formats and public0.4.1 immutable. The compatibility host is empty and384 blocks high; the independent source retains24576 height, and this is not proof that all native column dependencies or all gameplay assumptions are solved. BENCHMARKS.md records the actual birth/reopen/height gates and incomplete performance scope.

## December16 durable edits / creative input checkpoint

Durable palette edits now have acknowledged old-sky retirement, disk commit, visual/physics replacement and fresh-sky publication through the automatically born saved geographic world. Old physics support remains applied during the replacement. Native creative interactBlock/attackBlock route explicit signed-coordinate intents to that owner, with server validation and no native-host mutation. This is the first input slice for inert full blocks; survival and all block/component/simulation behavior remain mandatory, incomplete gates. BENCHMARKS.md records actual successes and retained failures.

Next extend actual singleplayer interaction into survival inventory/loot and component-aware block behavior, complete cross-cube events/ticking/entities/fluids and saved components, then integrate generation features/content and broaden both-extreme exploration/performance tests. Initial terrain must currently settle before an edit is accepted, and one pending edit temporarily freezes interest movement. Continue support-halo coverage and default/Normal migration only with explicit save/version/release validation. No C1 or full V1 completion, new public package or performance acceptance is claimed. Preserve public0.4.1 and all four user-deleted JARs.

## December16 input ordering and pending-write quit

The supported creative inert-block path now preserves same-frame selected-slot synchronization, native first-click/repeat cooldown distinctions, offhand selection, creative bedrock breaking and native held-item mining restrictions. Native client/server checks use an automatically born geographic world. The pending-write lifecycle test also starts a real singleplayer quit before commit, drains it and restores the result on server/client after reopen. BENCHMARKS.md records precise test scope and results; none of these checks completes survival or the full cubic engine/content gates.

Next implement actual world-owned survival inventory/edit outcome ownership and recovery, then resource acquisition/block-specific components and simulation. A successful disk commit can outlive a failed client-application future during quit; inventory effects cannot depend solely on applied(). Preserve failed-IO semantics, immutable public0.4.1, all four deleted JARs, versioned saves and every full amended V1 requirement. Do not substitute further isolated creative demonstrations for this next integration.
