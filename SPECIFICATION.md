# NEPTUNE FOR MINECRAFT

## Governing amendments — December 5, 2026

The original V1.0 text below remains the baseline requirements and historical record. The user supplied the complete [world architecture, geography and mob amendment](specifications/2026-12-05-world-geography-and-mobs.txt), which is incorporated in full and supersedes conflicting baseline requirements. Confirmed requirements and accepted baselines in that file are binding; provisional numbers remain tuning inputs rather than fixed acceptance thresholds. Do not discard unmodified baseline requirements.

After the attachment was reviewed, the user explicitly selected **“Explicitly change Neptune’s target to Minecraft 1.21.11.”** This later instruction supersedes every1.21.10 target in both the baseline and the attachment. Target Minecraft Java Edition exactly 1.21.11, Fabric and Java 21. Nautiluses are native in1.21.11; do not add a duplicate Neptune nautilus. Preserve the historical1.21.10 saving-fix release separately; no automatic save conversion is authorized.

The final engine must independently address, generate, store, load, tick, render and unload vertical cubes, with independent horizontal/vertical render and simulation distances, sparse storage and no full-height-column prerequisite. The tested4064-block column world is an intermediate checkpoint. Final terrain targets are sea Y +48, peaks nearY+9048 and deepest seabed nearY-10952, with additional construction/geology headroom; exact engine limits and cube dimensions are delegated. Preserve the geographic implementation where practical and stabilize/checkpoint generation before undertaking the cubic engine. Audit all subsystems listed in the full amendment, version formats, preserve backups, and prove cube-order determinism, cross-cube features, persistence, bounded memory and exploration behavior. A taller vanilla column does not satisfy this requirement.

The former four-mob limit and particle-only plankton requirement are superseded: implement the16 named additions (15 full mobs plus lightweight plankton entities), their confirmed mechanics, spawning and habitat rules. The full amendment also governs climate/PET calibration, volumetric water/seabed habitats, named terrestrial/mountain/ocean environments, feature variants, blizzards, deep-snow formation, claw behavior, burrows/nests, palms/buttercups/tumbleweeds, revised wreck/lighthouse/alpine structures and Iceologer lodges. Preserve the named rejections and dropped features; numerical ecology defaults remain provisional. No unapproved brainstormed biomes, coral families, whales, meerkats, cloud infrastructure or paid services are authorized.

See [REQUIREMENTS_UPDATE.md](REQUIREMENTS_UPDATE.md) for the implementation gates, supersession map and exact attachment provenance. Historical passing benchmarks establish only the version and engine they actually tested; they do not prove1.21.11 or cubic compatibility.

Additional December15 atlas review requires more irregular continental geometry, peninsulas, inland seas, elongated continents and occasional interconnected landmasses, with more varied sizes and spacing. Uniform ring-like distribution and isolation are not desired. Tectonic boundary paths and associated trenches must look less polygonal at continental scale. Complete the native geographic cube-source integration already underway, then revise these models under a new dataset identity; do not silently reshape existing worlds. This supplements the geographic realism requirements without removing any unchanged scope.

Master Project Specification — V1.0

## 1. Project Objective

Develop Neptune, a Fabric mod for Minecraft Java Edition 1.21.10 that completely overhauls Overworld generation to produce enormous, geographically coherent, realistic landscapes and oceans while preserving the core vanilla Minecraft survival experience.

The primary focus is geography, geology, exploration, atmosphere, and architectural freedom. Neptune is not a technology mod, combat overhaul, RPG expansion, or equipment progression mod.

The world should feel vast, natural, and significantly larger than human construction. Mountains should be large enough that even enormous player-built fortresses appear relatively small against the surrounding terrain.

Prioritize:

* Geographic realism.
* Visual quality.
* Geographic consistency.
* Runtime performance.
* GPU acceleration.
* Vanilla-style content.
* Deterministic generation.
* Maintainable, modular architecture.

Initial world generation time is not a significant constraint. The user is willing to wait 30 minutes or longer for geographic initialization if the resulting world performs well during gameplay.

## 2. Development Environment

### Software

* Project name: Neptune for Minecraft.
* Mod identifier: neptune.
* Minecraft Java Edition: exactly 1.21.10.
* Mod loader: Fabric.
* Java: JDK 21.
* Build system: Gradle with Fabric Loom.
* Compute backend: preferably OpenCL C through compatible Java bindings.
* Version control: Git.

Verify and pin compatible versions of Fabric Loader, Fabric API, Loom, mappings, and all dependencies.

Do not silently change the target Minecraft version.

### Target Hardware

* CPU: AMD Ryzen 5 5600, 6 cores / 12 threads.
* GPU: AMD Radeon RX 7800 XT, 16 GiB VRAM.
* System memory: 32 GiB DDR4.
* Operating systems: Windows 11 and Linux.
* Local development and computation only.

Do not assume the user can upgrade their hardware.

Do not provision cloud computing resources, purchase services, incur API charges, or deploy paid infrastructure without explicit authorization.

### Performance Objectives

* Target 20 TPS during normal gameplay.
* Target 60 FPS or better at ordinary graphical settings and render distances.
* Avoid prolonged freezes during exploration.
* Utilize multiple CPU cores where practical.
* Utilize the GPU aggressively for suitable computational workloads.
* Keep total system memory consumption within a configurable budget, initially approximately 24 GiB.
* Maintain adequate system and GPU memory headroom.
* Prioritize gameplay performance over world initialization speed.

These are engineering targets requiring actual benchmarks, not guaranteed performance claims.

## 3. World Dimensions

Default configuration:

| Parameter | Value |
| --- | --- |
| World width | 250,000 blocks |
| World length | 250,000 blocks |
| Vertical span | 4,064 blocks |
| Minimum Y | -2032 |
| Maximum buildable Y | 2031 |
| Sea level | +48 |
| Ocean coverage | Approximately 70–80% |
| World border | Finite and configurable |

User amendment, December 4, 2026: sea level is Y = +48. The 4,064-block bedrock-to-build-limit span remains centered on Y = 0: its lower boundary is -2,032 and upper boundary is +2,032 (exclusive), giving buildable block coordinates -2,032 through +2,031. Sea level does not shift the vertical bounds. This amendment supersedes the original sea-level-0 default and any earlier goal text, examples, or previews using that default.

The horizontal world dimensions and all practical generation budgets must be configurable.

Validate the maximum dimension height immediately. Do not assume that all vanilla subsystems operate correctly at this height simply because the dimension configuration accepts it.

Test chunk serialization, lighting, terrain generation, heightmaps, networking, rendering, entity behavior, fluids, structures, saving, and loading at maximum height.

If necessary, implement configurable 1,024-block and 2,048-block vertical profiles for development and troubleshooting.

The 4,064-block configuration remains the primary target.

Only overhaul the Overworld. Retain vanilla Nether and End generation unless a technical compatibility issue requires a documented adjustment.

## 4. Geographic Generation Architecture

Do not generate geography exclusively through independent per-chunk noise functions.

Instead, implement a deterministic geographic generation system that establishes large-scale geographic relationships before local Minecraft terrain is generated.

### Generation Pipeline

1. Initialize world seed and generation configuration.
2. Generate continental and oceanic regions.
3. Generate simplified tectonic plates and movement vectors.
4. Determine geological boundary types.
5. Generate large-scale elevation and ocean bathymetry.
6. Establish mountain belts, volcanic regions, trenches, and island chains.
7. Calculate climate and precipitation.
8. Generate drainage networks and hydrological features.
9. Apply hydraulic, thermal, and glacial erosion.
10. Establish geological formations and biome distribution.
11. Persist the resulting geographic datasets.
12. Generate Minecraft chunks on demand by sampling these datasets.

Use simplified, computationally practical geographic models rather than attempting a scientifically complete planetary simulation.

### Geographic Data

Relevant datasets should include:

* Elevation.
* Ocean depth.
* Continental membership.
* Tectonic plate membership.
* Tectonic boundary type.
* Geological material.
* Temperature.
* Precipitation.
* Drainage direction.
* Water accumulation.
* Glacier coverage.
* Glacier flow.
* Terrain roughness.
* Volcanic activity or geological volcanic influence.
* Biome classification.

Do not require every dataset to use the same resolution.

### Multiresolution Architecture

Suggested geographic sampling resolutions:

* 128–256 blocks: global tectonic and continental geography.
* 32–64 blocks: regional elevation, climate, and drainage.
* 8–16 blocks: detailed terrain and regional erosion.
* 2–4 blocks: localized mountainous, coastal, and glacial features.
* 1 block: final terrain detail generated on demand.

Use tiled geographic datasets, bounded caches, memory-mapped files, compressed persistent storage, and adaptive resolution where appropriate.

Do not allocate dense world-scale arrays at block resolution.

The default world contains approximately 244 million possible Minecraft chunks. Never attempt to generate or retain all Minecraft chunks during initialization.

Expensive geographic calculations may occur during world initialization, but actual Minecraft chunks must be generated on demand.

### Determinism

Generation must be independent of chunk exploration order and worker scheduling.

Use coordinate-derived seeds, immutable geographic datasets, deterministic feature identifiers, and controlled numerical operations.

Document any differences between CPU and GPU numerical results. Avoid visible terrain discontinuities or incompatible generation results when changing hardware or compute backends.

Persist generation settings and dataset versions within each world.

## 5. GPU Acceleration

GPU acceleration is a core architectural requirement, not an optional late-stage optimization.

Implement a compute abstraction supporting:

* OpenCL GPU backend.
* CPU reference or fallback backend.
* Configurable device selection.
* Runtime capability detection.
* Configurable memory limits.
* Performance profiling.
* Graceful recovery from unsupported or unavailable GPU functionality.

Validate OpenCL operation on AMD RDNA3 hardware before depending on it.

Do not assume CUDA availability.

### Preferred GPU Workloads

* Noise generation.
* Tectonic region classification.
* Large-scale elevation calculations.
* Ocean bathymetry.
* Mountain deformation.
* Volcanic island generation.
* Hydraulic erosion.
* Thermal erosion.
* Glacial erosion.
* Glacier flow approximations.
* Climate calculations.
* Terrain density fields.
* Cave density fields.
* Large-scale geological classification.
* Bulk initial lighting, if benchmarking demonstrates a meaningful improvement.

### CPU Workloads

* Minecraft engine integration.
* Registry management.
* Chunk assembly.
* Block palette management.
* Structure placement.
* Entity simulation.
* Game logic.
* Serialization and compression.
* Disk I/O.
* Workload scheduling.
* Dynamic lighting, unless GPU acceleration proves beneficial.

### GPU Memory Management

Keep intermediate simulation data on the GPU between compute passes wherever practical.

Minimize PCIe transfers and avoid synchronous GPU readbacks on the main Minecraft thread.

Batch compute workloads.

Use dynamic VRAM budgets that leave sufficient space for graphics rendering and driver overhead.

During initialization, GPU compute may receive a substantially larger memory budget than during active gameplay.

During gameplay, prioritize stable frame times and avoid starving rendering workloads.

Never allocate all available VRAM indiscriminately.

### Parallel CPU Execution

Use bounded worker pools for safe, independent operations.

Design the generator to be thread-safe from the beginning.

Respect dependencies between neighboring chunks and Minecraft generation stages.

Avoid blocking the main server thread with expensive generation tasks.

Do not blindly assume that Minecraft APIs can safely be called from arbitrary worker threads.

## 6. Continental Geography

Generate large, distinct continents separated by enormous oceans.

Continents should possess:

* Large-scale geographic continuity.
* Irregular, natural coastlines.
* Inland plains and plateaus.
* Extensive mountain systems.
* Rivers and drainage basins.
* Lakes.
* Climate-dependent biomes.
* Geologically consistent rock formations.
* Natural coastal transitions.

Avoid vanilla-style geography in which oceans and continents frequently appear as small, disconnected patches.

The player should be able to travel for tens of kilometers across open ocean before reaching another major landmass.

Continental count, continental size, ocean coverage, and geographic scale should be configurable.

## 7. Tectonic Geography

Implement a simplified tectonic model that establishes consistent relationships between major geographic features.

Support the following boundary relationships:

### Continental Convergence

* Large folded mountain belts.
* Elevated plateaus.
* Deep valleys.
* Metamorphic geological regions.

### Oceanic-Continental Convergence

* Offshore trenches.
* Coastal mountain ranges.
* Volcanic mountain systems.

### Oceanic-Oceanic Convergence

* Curved volcanic island arcs.
* Associated deep ocean trenches.

### Oceanic Divergence

* Mid-ocean ridges.
* Underwater volcanic formations.
* Hydrothermal vent regions.

### Continental Divergence

* Rift valleys.
* Elongated lakes.
* Distinct geological formations.

### Transform Boundaries

* Fault-aligned valleys.
* Offset geological features.

### Volcanic Hotspots

* Chains of volcanic islands and submerged seamounts.
* Geographic trends in island size and erosion.
* Volcanic terrain extending continuously below sea level.

Tectonics should provide a coherent geographic framework rather than independently placing decorative geological features.

## 8. Mountains and Alpine Terrain

Mountains are a major defining feature of Neptune.

Generate enormous, continuous mountain ranges rather than isolated steep noise-generated hills.

Required features:

* Exceptional peaks approaching 1,950 blocks above sea level.
* Mountain ranges extending many kilometers.
* Deep valleys and gorges.
* Sharp ridgelines.
* Arêtes.
* Horn-shaped summits.
* Mountain passes.
* Alpine plateaus.
* Subordinate peaks.
* Cirques.
* Steep rock faces.
* Scree and talus where practical.
* Elevation-dependent vegetation.
* Climate-dependent snowlines.
* Natural waterfalls where appropriate.

Mountain width must scale with height.

Avoid producing excessively narrow spikes or terrain that appears vertically stretched without corresponding horizontal geographic scale.

Mountain systems should accommodate enormous player-built castles, cities, roads, and other constructions without appearing disproportionately small.

## 9. Glaciers

Generate realistic-looking glaciers in appropriate high-altitude and cold-climate regions.

Required features:

* Valley glaciers.
* Glacial accumulation zones.
* Glacial erosion.
* U-shaped valleys.
* Crevasses.
* Seracs.
* Icefalls.
* Glacial lakes.
* Moraines.
* Fjords where glaciers meet coastal regions.

Glaciers should follow plausible terrain gradients and valley geography.

Crevasses should form coherent fracture patterns associated with glacier flow, rather than randomly scattered holes.

Some crevasses may be partially or completely covered by powder snow.

Most crevasses must remain visible.

Do not add ice climbing tools, ice climbing mechanics, or mountaineering equipment progression.

Existing vanilla movement mechanics are sufficient.

## 10. Snow Mechanics

Maintain three distinct snow categories.

### Regular Snow

* Existing vanilla snow blocks and layers.
* Normal vanilla behavior.
* Primary snow material throughout the world.

### Deep Snow

Add one new deep snow block.

* Solid collision.
* Movement penalty comparable to vanilla soul sand.
* No sinking.
* No freezing damage.
* Leather boots negate the movement penalty.
* Naturally occurs in sheltered alpine regions and accumulated snowdrifts.
* Visually distinguishable from regular snow.

### Powder Snow

Retain vanilla powder snow mechanics.

Modify natural generation and appearance:

* Dramatically reduce natural occurrence.
* Concentrate it in sheltered deposits and selected glacial crevasses.
* Make it extremely uncommon on exposed ridgelines.
* Allow occasional powder snow bridges over crevasses.
* Provide a clearly recognizable texture.
* Distinguish it through pattern and brightness, not color alone.

Powder snow should be an identifiable environmental hazard, not a widespread invisible annoyance.

Proposed initial distribution of crevasses:

* 80% open.
* 15% partially covered.
* 5% fully covered.

These percentages are provisional and must remain configurable.

Retain vanilla interactions with buckets, leather equipment, and freezing mechanics unless required changes are explicitly documented.

## 11. Ocean Geography

Oceans should be geographically complex, extremely expansive, and much deeper than vanilla oceans.

Required features:

* Continental shelves.
* Continental slopes.
* Submarine canyons.
* Submarine cliffs.
* Abyssal plains.
* Seamounts.
* Mid-ocean ridges.
* Deep ocean basins.
* Extremely deep ocean trenches.
* Hydrothermal vent regions.
* Volcanic island foundations.

The deepest trenches may approach 2,000 blocks below sea level while maintaining appropriate bedrock clearance.

Most ocean regions must remain substantially shallower than the deepest trenches.

Proposed initial ocean depth distribution:

| Depth | Ocean area |
| --- | --- |
| 0–50 blocks | 20% |
| 50–200 blocks | 35% |
| 200–400 blocks | 30% |
| 400–800 blocks | 10% |
| 800–1400 blocks | 4% |
| 1400–1950 blocks | 1% |

These percentages are balancing targets, not strict physical requirements.

Generate long, continuous trenches associated with appropriate tectonic boundaries.

Avoid random cylindrical holes or disconnected deep pits masquerading as trenches.

### Underwater Visibility

Implement depth-dependent underwater atmosphere and light attenuation where necessary.

Deep ocean environments should become progressively darker and more isolated.

Preserve vanilla underwater breathing, drowning, water breathing potions, conduits, and related mechanics.

Do not introduce oxygen tanks, pressure damage, diving suits, or mandatory diving progression.

## 12. Islands and Volcanism

Most isolated ocean islands should originate from volcanic geography.

Required island types:

* Volcanic hotspot chains.
* Subduction-related volcanic arcs.
* Islands associated with mid-ocean ridges.
* Eroded volcanic islands.
* Submerged seamounts.
* Occasional calderas and crater lakes.

Islands should form geographically coherent archipelagos rather than appearing randomly throughout oceans.

Underwater mountain foundations must continue naturally beneath islands.

Volcanic regions should incorporate:

* Basalt.
* Appropriate vanilla volcanic materials.
* Scoria.
* Black volcanic sand.
* Volcanic ash.

Volcanism refers primarily to geological generation.

Do not implement active eruption disasters or destructive world events in V1.

## 13. New Geological Building Blocks

Add a restrained collection of realistic geological materials.

Required stone families:

1. Limestone.
2. Marble.
3. Shale.
4. Slate.
5. Gneiss.
6. Schist.
7. Quartzite.
8. Travertine.
9. Scoria.

Integrate existing vanilla geological blocks into the generator rather than duplicating them.

Existing materials include granite, diorite, andesite, basalt, sandstone, tuff, calcite, deepslate, and others.

### Building Variants

Provide selected appropriate variants:

* Bricks.
* Polished blocks.
* Smooth blocks.
* Tiles.
* Pillars.
* Slabs.
* Stairs.
* Walls.

Do not automatically generate every possible variant for every material.

Prioritize limestone, marble, shale, and slate.

Scoria may remain primarily a natural geological block.

Aim for approximately 60–80 new registered blocks or fewer across the entire mod.

This is a scope budget, not a requirement to fill all available slots.

### Geological Placement

* Limestone: marine sedimentary regions and uplifted ancient seabeds.
* Marble: metamorphosed limestone regions.
* Shale: sedimentary basins and stratified formations.
* Slate: metamorphosed shale regions.
* Gneiss and schist: metamorphic mountain belts and exposed deep crust.
* Quartzite: suitable metamorphic formations.
* Travertine: mineral-rich springs and carbonate deposition environments.
* Scoria: volcanic regions.

Generate meaningful geological formations, strata, intrusions, and folded or faulted layers.

Do not randomly scatter small, disconnected blobs of every rock throughout the underground.

### Crafting

Use simple vanilla-style crafting and stonecutting recipes.

Provide consistent mining properties, appropriate tool tags, loot tables, recipes, block models, textures, and translations.

Do not add new processing machines or resource refinement chains.

Textures must match the vanilla Minecraft visual style.

## 14. Environmental Blocks

Include:

* Deep snow.
* Black volcanic sand.
* Volcanic ash.
* Glacial ice, if needed to distinguish glaciers.
* Fractured glacial ice, if necessary.
* Hydrothermal vent blocks or structures using the smallest practical block additions.

Prefer existing vanilla blocks whenever they adequately represent a feature.

Do not create unnecessary decorative variants of environmental blocks.

Avoid expanding the block roster beyond the intended scope.

Hydrothermal vents should occur in geographically appropriate underwater volcanic and tectonic regions.

They may produce subtle particles, bubbling effects, and localized atmosphere.

## 15. Underground Generation

Replace the excessive prevalence of enormous vanilla-style caverns with more restrained, geologically coherent cave systems.

Required features:

* Smaller connected cave passages.
* Natural cave networks.
* Occasional chambers.
* Rare enormous caverns.
* Limestone-associated karst formations.
* Volcanic lava tubes where appropriate.
* Underground water systems where practical.
* Geologically consistent cave walls.

Large caverns should remain possible but should feel exceptional.

Avoid generating colossal hollow spaces beneath every region.

Preserve underground exploration and mining as important vanilla gameplay elements.

### Existing Ores

Do not add any new ores.

Retain existing vanilla ore types, tools, armor, and crafting progression.

Redesign ore distribution mathematically to account for the expanded world height.

Preserve relative ore rarity and practical accessibility.

Consider local terrain elevation, distance below the surface, geological context, and existing vanilla progression.

Do not require players to mine thousands of blocks downward simply to obtain normal survival resources.

Do not multiply total ore availability indiscriminately because the underground volume is larger.

Make ore distribution configurable and validate it statistically.

## 16. Aquatic Mobs

Add exactly four new full aquatic mob types for V1.

Do not expand this roster without explicit user authorization.

### Jellyfish

* Slowly drift through water.
* Deal contact sting damage.
* Do not chase players.
* Do not deliberately attack players.
* Function approximately like moving magma blocks.
* Spawn in localized populations rather than uniformly throughout oceans.
* Use inexpensive movement logic.

### Crab

Based on the rejected Minecraft 2023 mob vote candidate.

* Primarily passive.
* Inhabits appropriate coastlines and mangrove environments.
* Include the proposed crab claw mechanic for extended block placement reach.
* Maintain vanilla-style mechanics and balancing.
* Do not introduce a larger equipment progression system.

### Eel / Sea-Cliff Ambusher

Final name and model are not yet established.

* Inhabits crevices in submarine cliffs and rocky underwater formations.
* Remains relatively stationary near its shelter.
* Attacks players approaching too closely.
* Uses short-range ambush behavior.
* Does not pursue players indefinitely.
* Must be identifiable through visible features or recognizable environmental cues.

A moray eel-inspired appearance is suitable, but an original Minecraft-style creature is also acceptable.

### Barnacle

Based on Mob A, the Monster of the Ocean Depths, from the 2017 Minecraft mob vote.

* Hostile aquatic predator.
* Uses a tentacle-based grabbing mechanic.
* Pulls players downward into the water.
* Rare encounters.
* Primarily associated with deeper ocean environments.
* Must remain reasonably counterable through normal vanilla gameplay.

Implement original models, textures, animations, and code. Do not copy proprietary assets from unrelated mods.

### Mob Balancing

Exact health, damage, movement speed, spawning rates, and loot are subject to playtesting.

Do not treat preliminary balancing numbers as final.

Use strict population limits and habitat-dependent spawning.

Maintain large stretches of empty ocean.

Do not create mob soup.

No sharks, whales, additional squid species, or additional large aquatic mob families are required for V1.

## 17. Deep-Sea Bioluminescence

Add subtle ambient bioluminescent life to deep ocean environments.

Primary implementation should use lightweight visual particles rather than fully simulated mobs.

Required behavior:

* Small firefly-like glowing particles.
* Slow drifting motion.
* Gentle pulsing brightness.
* Sparse distribution.
* Greater occurrence in suitable deep-sea regions.
* Particularly noticeable in trenches and near hydrothermal vents.
* Minimal environmental illumination.

The effect should evoke distant underwater stars and bioluminescent plankton.

Do not turn deep oceans into brightly illuminated environments.

Avoid extensive dynamic light-source updates for individual particles.

Use capped particle populations, distance-based rendering, and efficient client-side effects.

No additional glowfish mob is required.

## 18. Generated Structures

Add three structure families while retaining existing vanilla structures.

Structures must be geographically appropriate, reasonably rare, and balanced.

Their primary purpose is exploration and environmental storytelling, not progression skipping.

### Expanded Shipwrecks

Introduce additional vanilla-style shipwreck designs.

Possible variants:

* Small fishing vessels.
* Merchant ships.
* Fragmented coastal wrecks.
* Reef wrecks.
* Rare relatively intact deep-water wrecks.

Shipwreck location and condition should correspond to plausible geography.

Use modest loot such as food, iron, maps, paper, compasses, and ordinary supplies.

### Lighthouses

Generate rare lighthouses in appropriate coastal and island locations.

Locations may include:

* Rocky headlands.
* Volcanic islands.
* Narrow maritime channels.
* Naturally important coastal landmarks.

Possible variants:

* Functional lighthouse.
* Abandoned lighthouse.
* Damaged lighthouse.
* Lighthouse with keeper’s quarters.
* Lighthouse with small supply dock.

Incorporate functional vanilla redstone circuits, particularly timed lighting using redstone lamps.

Some structures may contain damaged circuitry that players can repair.

Do not add custom redstone machinery.

### Alpine Encampments

Generate occasional remnants of mountaineering expeditions.

Possible variants:

* Foothill base camp.
* Intermediate camp.
* High-altitude camp.
* Abandoned expedition camp.

Use appropriate vanilla and Neptune building materials.

Include:

* Tents.
* Campfires.
* Beds where appropriate.
* Modest expedition supplies.
* Environmental storytelling.
* Suspicious gravel and vanilla archaeology where appropriate.

Written books describing expeditions or nearby geographic landmarks are optional.

Where practical, camps may occur along plausible routes through mountain systems.

Do not create complete conveniently supplied climbing routes on every mountain.

Do not add cairns or dedicated trail-marker blocks.

### Structure Loot

Maintain conservative vanilla-style loot tables.

Prohibit custom progression-breaking weapons, armor, overpowered enchantments, and excessive valuable resources.

Finding a structure should be rewarding primarily because it is interesting.

## 19. Atmosphere and Clouds

Implement configurable cloud altitude and multiple atmospheric cloud layers where practical.

The objective is to support enormous mountains that extend above lower cloud layers.

Players should occasionally be able to stand on high mountain ridges and look down over clouds covering the valleys.

Preserve Minecraft’s overall visual identity.

Multiple cloud layers must have configurable performance and rendering settings.

Avoid mandatory expensive shaders or third-party shader dependencies.

Prefer client-side atmospheric effects that do not alter server simulation unnecessarily.

## 20. Vanilla Compatibility Philosophy

Retain:

* Existing vanilla crafting.
* Existing tools and armor.
* Existing ores.
* Existing mobs.
* Existing structures.
* Existing enchantments.
* Existing potions.
* Existing redstone mechanics.
* Existing farming.
* Existing survival mechanics.
* Existing Nether and End gameplay.

Existing Overworld biome placement, vegetation, caves, geological materials, and structure placement may be adapted to the new geography.

Third-party mod compatibility is not a V1 requirement.

Distant Horizons compatibility is not mandatory.

Do not introduce unnecessary conflicts with vanilla mechanics.

Existing vanilla worlds do not require conversion support for V1. Neptune should initially target newly created worlds.

## 21. Explicitly Prohibited Scope Expansion

Do not implement:

* New ores.
* New tool tiers.
* New armor tiers.
* New metal progression.
* Industrial machinery.
* Technology trees.
* Complex resource processing.
* Mandatory new crafting progression.
* Ice climbing equipment or mechanics.
* Oxygen tanks or diving suits.
* Ocean pressure damage.
* Excessive new mobs.
* Hundreds of unnecessary decorative blocks.
* Dedicated cairn blocks.
* Overpowered generated structures.
* Active volcanic disasters.
* Mandatory third-party optimization mods.
* Cloud computing requirements.
* Paid infrastructure.

Do not expand the project simply because a feature appears technically interesting.

## 22. Development Tools

Implement a standalone geographic preview and benchmarking system.

The preview system should allow inspection of geography without launching Minecraft.

Support rendering or exporting maps of:

* Continents.
* Elevation.
* Ocean bathymetry.
* Tectonic plates.
* Geological regions.
* Mountain belts.
* Rivers and drainage.
* Temperature.
* Precipitation.
* Biomes.
* Glacier coverage.
* Volcanic regions.
* Structure candidate locations.

Support regional zoom and terrain cross-sections where practical.

Provide reproducible benchmark seeds and configurations.

Record:

* Geographic initialization time.
* Regional generation time.
* GPU kernel execution time.
* GPU memory usage.
* CPU memory usage.
* CPU-to-GPU transfer overhead.
* Chunk generation throughput.
* Main-thread stalls.
* Server tick times.
* Client frame times.
* Save-file size.

Distinguish actual measured results from estimated or theoretical performance.

## 23. Implementation Roadmap

### Milestone 0 — Technical Foundation

* Initialize Fabric 1.21.10 project.
* Pin dependencies.
* Establish build and test infrastructure.
* Verify Java 21.
* Create basic mod entrypoints.
* Establish project architecture.
* Validate maximum world height.
* Test saving and loading at extreme elevations.
* Test OpenCL device detection.
* Implement a small CPU/GPU compute correctness benchmark.

Acceptance criteria:

* Gradle build succeeds.
* Minecraft launches with Neptune installed.
* Test world supports the requested vertical range.
* Extreme-height blocks survive saving and loading.
* GPU capability results are recorded accurately.
* Unsupported OpenCL configurations fail gracefully.

### Milestone 1 — Geographic Simulation Foundation

* Deterministic geographic datasets.
* Tiled storage.
* Configurable world dimensions.
* CPU reference backend.
* GPU compute backend.
* Geographic map preview.
* Memory budgeting.

Acceptance criteria:

* Same seed produces reproducible geography.
* Geographic generation fits within configured memory limits.
* CPU and GPU outputs satisfy documented consistency requirements.
* No visible tile seams.

### Milestone 2 — Continents and Tectonics

* Continental geography.
* Ocean basins.
* Tectonic plates.
* Boundary classifications.
* Mountain belt foundations.
* Volcanic regions.

Acceptance criteria:

* Generated maps contain large coherent continents.
* Ocean coverage approximately matches configuration.
* Major geographic features correlate with appropriate tectonic boundaries.

### Milestone 3 — Ocean Bathymetry and Islands

* Continental shelves.
* Submarine slopes.
* Deep basins.
* Trenches.
* Mid-ocean ridges.
* Seamounts.
* Volcanic archipelagos.

Acceptance criteria:

* Depth distribution approximately matches configuration.
* Trenches form geographically continuous structures.
* Islands have coherent underwater foundations.
* Most ocean area is substantially shallower than maximum trench depth.

### Milestone 4 — Mountains, Climate, and Hydrology

* Large mountain ranges.
* Erosion.
* Climate.
* Rainfall.
* Rivers.
* Drainage.
* Biomes.
* Local terrain refinement.

Acceptance criteria:

* Mountain ranges exhibit coherent ridges and valleys.
* Major drainage networks are geographically consistent.
* Terrain does not exhibit obvious chunk or tile seams.

### Milestone 5 — Glaciers, Snow, and Geology

* Glaciers.
* Glacial erosion.
* Crevasses.
* Snow mechanics.
* Geological strata.
* New stone families.
* Environmental blocks.

Acceptance criteria:

* Glaciers occur in plausible locations.
* Crevasses correspond to terrain and glacier characteristics.
* Powder snow is visibly identifiable and uncommon.
* Deep snow behaves as specified.
* Building blocks have complete required assets and recipes.
* No new ores or tool progression exist.

### Milestone 6 — Minecraft World Integration

* Custom chunk generator.
* Custom biome source as required.
* Geological block placement.
* Cave generation.
* Vanilla ore redistribution.
* Vanilla structure and vegetation integration.
* Parallel chunk processing.

Acceptance criteria:

* New worlds are playable.
* Chunk generation remains deterministic across exploration orders.
* World saving and loading function correctly.
* Vanilla survival progression remains accessible.
* Ore distributions pass statistical validation.

### Milestone 7 — Aquatic Content

* Jellyfish.
* Crab.
* Eel or sea-cliff ambusher.
* Barnacle.
* Bioluminescent particles.
* Hydrothermal vents.
* Underwater atmosphere.

Acceptance criteria:

* All four mobs exhibit distinct intended behaviors.
* Population limits prevent excessive mob density.
* Deep-sea ambience does not cause significant performance degradation.
* No additional full mob types are introduced.

### Milestone 8 — Structures and Atmosphere

* Expanded shipwrecks.
* Lighthouses.
* Functional vanilla redstone.
* Alpine encampments.
* Archaeology integration.
* Configurable clouds and atmospheric layers.

Acceptance criteria:

* Structures occur in geographically appropriate locations.
* Loot remains modest.
* Redstone lighthouse variants function correctly.
* Alpine camps preserve environmental storytelling.
* No dedicated cairn blocks are introduced.

### Milestone 9 — Optimization and Release

* Profile GPU and CPU workloads.
* Optimize memory usage.
* Reduce frame-time spikes.
* Reduce chunk generation stalls.
* Validate long-distance exploration.
* Validate extreme elevations and ocean depths.
* Playtest survival progression.
* Balance mob spawning.
* Balance structure rarity.
* Finalize configuration defaults.
* Produce a distributable Fabric mod JAR.

Acceptance criteria:

* Build is reproducible.
* Required functionality is implemented and tested.
* Known limitations are documented.
* Performance results are reported honestly.
* Installation instructions are complete.
* No prohibited scope expansion is present.

## 24. Code Quality Requirements

* Use modular, maintainable architecture.
* Separate geographic simulation from Minecraft-specific integration.
* Separate client-only code from dedicated server-compatible code.
* Avoid unnecessary dependencies.
* Use explicit braces for control flow.
* Prefer descriptive identifiers and consistent naming.
* Avoid excessive inline comments.
* Document complex algorithms and architectural decisions separately.
* Use tests rather than unsupported claims of correctness.
* Avoid duplicated implementations.
* Do not leave placeholder implementations masquerading as completed features.
* Do not suppress errors merely to make builds pass.
* Do not remove difficult requirements without documenting the blocker.
* Do not introduce destructive Git operations.

Where practical, maintain independent modules or packages for:

* Core configuration.
* Geography.
* Tectonics.
* Hydrology.
* Climate.
* Erosion.
* Glaciation.
* Geology.
* Compute abstraction.
* OpenCL kernels.
* CPU compute.
* Dataset storage.
* Chunk generation.
* Blocks.
* Entities.
* Structures.
* Client rendering.
* Testing and benchmarking.

## 25. Instructions to the Coding Agent

Treat this specification as the authoritative project requirements.

Do not attempt to implement the entire project in one uncontrolled development pass.

Begin with Milestone 0.

Inspect the repository before modifying it.

If the repository is empty, initialize the appropriate Fabric project structure.

Verify relevant Minecraft and Fabric APIs against the exact targeted versions.

Maintain the following project documents:

* SPECIFICATION.md — authoritative requirements.
* AGENTS.md — persistent development instructions.
* ROADMAP.md — milestone status and acceptance criteria.
* ARCHITECTURE.md — technical architecture and design decisions.
* BENCHMARKS.md — measured performance results.
* KNOWN_ISSUES.md — unresolved bugs, limitations, and compatibility concerns.

At the completion of every milestone:

1. Compile the project.
2. Execute available automated tests.
3. Perform relevant smoke tests.
4. Record measured results.
5. Document remaining limitations.
6. Update milestone status.
7. Report meaningful design decisions.
8. Produce a working, reviewable checkpoint.

If local hardware or the development environment prevents a test, explicitly report it as unverified.

Do not claim that Minecraft launches, GPU acceleration works, or performance requirements are satisfied without actual supporting tests.

Make reasonable implementation decisions within the established specification without repeatedly requesting approval for minor details.

Do not silently alter major gameplay requirements.

If a fundamental technical limitation prevents a requested feature, document the limitation and propose alternatives.

The final objective is a genuinely playable Fabric mod, not merely a collection of architectural scaffolding or demonstration code.

Begin implementation of Milestone 0 now.
