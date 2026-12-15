# Confirmed requirements update — December 5, 2026

The user supplied Neptune_Mob_Specifications.txt and then explicitly chose Minecraft 1.21.11 when asked about its vanilla-nautilus dependency. The preserved attachment is [specifications/2026-12-05-world-geography-and-mobs.txt](specifications/2026-12-05-world-geography-and-mobs.txt), SHA-256 `9d6580e69c423ff4be171711b171a2d797e4d12ffa549c30261768960094ec47`, identical to the supplied Downloads file. It was read in full. Its title accurately describes its scope: world architecture, geography and mobs. The original source is retained unchanged, including its now-superseded1.21.10 label and approximate4068 height; the actual tested intermediate span is4064.

## Supersession map

| Area | Current binding requirement |
| --- | --- |
| Minecraft target | Exactly Java 1.21.11, explicitly approved after reviewing the attachment; Fabric/Java 21 retained. Preserve ordinary vanilla1.21.11 content, including native nautiluses. No duplicate custom nautilus |
| Final vertical architecture | Independently scheduled vertical cubes; separate horizontal/vertical rendering and simulation distances; sparse uniform-air/water storage; no full-height-column loading/generation prerequisite |
| Vertical geography | Sea+48, peaks approximately9000 above sea, deepest seabed approximately11000 below sea, construction/geology headroom delegated. Old4064 range is an intermediate compatibility checkpoint |
| Migration | Stabilize/checkpoint current generation, retain practical geography/climate/drainage/erosion code, then stage cubic migration behind explicit new formats. Preserve backups; no silent conversion |
| Ecology | Climate-driven regional geography plus landform/habitat overlays and volumetric water-column/seabed placement. Measure suitability, coverage, rarity and adjacency across seeds; provisional thresholds are not fixed physical laws |
| Simulation fidelity | Deterministic geological proxies permitted; no requirement for live tectonics/glacier/current/density simulation. Undersea waterfalls dropped |
| Mob roster | Barnacle, Crab, Jellyfish, Echo Fish, Burrow Crab, Suckerfish, Glow Snail, Ventcrawler, Siltlurker, Abyssal Squid, Gulper, Eel, Iceologer, Moobloom, Vulture and lightweight Plankton entities. Meerkat explicitly removed; no whale entity required |
| Mob behavior | Full confirmed mechanics in the attachment, including Barnacle stalking/grappling without an automatic release timer, crab claw, bucket/color-preserving jellyfish, inventory/occupant-safe burrows, trails/ink collection, telegraphed predators, pollination and nesting/scavenging. Retain population limits and empty ocean; provisional combat/spawning values must be playtested |
| Blocks/items/weather | Blizzard accumulation creates uncraftable Deep Snow; leather boots negate slowdown. Placement-only claw adds6 blocks,250durability, Unbreaking/Mending only. Five-slot natural burrow/up to5crabs, generic bird nest/eggs, buttercup, palms, bounded crop-like tumbleweeds. Ink/slime are strict vanilla substitutes. Prefer vanilla materials; no coral block families |
| Structures | Revised four wreck categories, four-condition red-and-white lighthouses with working rotating vanilla-redstone light, snowy alpine tents/huts/cabins, distinct mountain Iceologer/pillager lodge. Whale falls are extremely rare bone-block seabed structures |
| Scope boundaries | All confirmed environments/features and all explicit exclusions in the attachment apply. Feature variants do not require separate biome IDs. Keep unchanged baseline prohibitions and no-cost/local-only constraints |

## Required migration gates

1. **Stabilization checkpoint:** compile/tests; retain saving-hang repair, terrain/reference correctness checks and existing evidence; resolve or explicitly track support/order defects and catch-up delays. Existing1.21.10 test results are historical, not1.21.11 proof.
2. **Exact1.21.11 foundation:** verify/pin Fabric components and mappings, port actual APIs, compile/test/launch, verify native nautilus/copper nuggets and dedicated-compatible loading. Do not retarget again implicitly.
3. **Cubic feasibility and vertical slice:** audit coordinate packing, heightmaps, lighting/skylight, fluids, collision, entities, pathfinding, redstone, scheduled ticks, networking, meshing, structures, biome lookup and persistence. Implement/test actual independently requested cubes before claiming cubic support. LOD is optional.
4. **Cubic engine acceptance:** deterministic cube-order/cross-boundary features; edit/save/reload/tick/unload at both extremes; independent distance controls; bounded RAM/VRAM and exploration profiling. No hidden column prerequisite or silent conversion.
5. **Rescaled geography and habitats:** retune actual climate/aridity/PET and geographic scales to the new bounds; validate the complete named mountain/ocean/land environments and features, volumetric assignment and rarity across seeds. Preserve existing data/model work rather than replacing it wholesale.
6. **Expanded content and release:** implement all confirmed roster/content/structure/weather behavior with original assets, complete recipes/tags/loot/translations where applicable; test population/inventory/occupant safety, vanilla survival, multiplayer/client performance and distribution. All old unmodified acceptance gates remain required.

These are additional/revised gates, not declarations that any cubic or new-content functionality exists. The full goal remains active and cannot be marked complete from the older foundation or current intermediate world.

## Verified version conflict and resolution

The exact1.21.10 named game JAR contains copper nuggets and nautilus shells but no nautilus entity. Mojang lists the nautilus as newly added in [Java 1.21.11](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-21-11). The user explicitly approved retargeting to1.21.11, resolving that conflict. This approval does not authorize automatic world conversion, other version changes or extra unlisted mobs.

## Continental geometry refinement — December15 user direction

The user reviewed the expanded atlas and explicitly requested a future geometry revision: continents currently appear too potato-shaped, evenly distributed, similarly sized and isolated. Required refinement includes more irregular continental outlines, peninsulas, inland seas, elongated continents and occasional interconnected landmasses, with stronger variation in size and spacing. Major oceans and geographic coherence remain required; uniform isolation is not a goal. Tectonic boundaries and associated trenches must have more natural irregularity at the continental map scale instead of visibly polygonal edges.

Continue the native geographic cube-source integration already underway, then revise these geographic models under a new dataset identity. Preserve existing worlds and the current reproducible checkpoints; no silent reseeding or reshaping. This direction refines the authoritative geographic requirements without removing any unchanged engine/content/performance requirements.
