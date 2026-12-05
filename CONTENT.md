# Building content — Milestone 5 development

The current selected roster has 53 blocks. New Normal worlds receive Neptune geographic terrain, geological strata and glacier ice. Chunk algorithm 2 adds initial natural crevasses, snow deposits and gravel moraines; broader morphology and distribution validation remain in progress.

| Family | Registered blocks | Selected finishes/forms |
| --- | ---: | --- |
| Limestone | 10 | Natural, bricks, polished, smooth; natural/brick slabs, stairs and walls |
| Marble | 11 | Natural, polished, smooth, bricks, tiles, pillar; polished slabs/stairs and brick slabs/stairs/walls |
| Shale | 9 | Natural, bricks, polished; natural/brick slabs, stairs and walls |
| Slate | 10 | Natural, tiles, polished, bricks; natural/tile slabs, stairs and walls |
| Gneiss | 2 | Natural and polished |
| Schist | 2 | Natural and polished |
| Quartzite | 2 | Natural and smooth |
| Travertine | 3 | Natural, bricks and pillar |
| Scoria | 1 | Natural |
| Environment | 3 | Deep snow, black volcanic sand and volcanic ash |

The nine natural geological stones support ordinary vanilla stone-tool and stone-crafting recipes. No new ore, tool tier or processing machine is added. Mining tags and tool requirements are tested in Minecraft.

Building finishes use simple shaped crafting and stonecutting. Stonecutting returns one chosen block per input, or two slabs. Slab/stair/wall crafting uses vanilla output counts. Smooth finishes also have ordinary furnace recipes. Deep snow can be crafted from snow blocks and converted back without multiplying material. There are 84 loaded recipes, with recipe-book advancements.

Deep snow has full solid collision, a 0.4 movement multiplier comparable to soul sand, and no sinking or freezing. Leather boots negate its penalty; other boots do not. Existing powder-snow mechanics remain vanilla. Its resource texture has a brighter clustered pattern, distinct from the denser drift pattern of deep snow. Initial natural snow/crevasse placement passes actual engine checks; wider distribution and physical behavior remain M5/M6 validation work.

All block/item definitions, shapes, textures, loot, names and tags are present. Textures are original deterministic 16x16 pixel art. Standard Minecraft block model parents supply native slab/stair/wall/pillar geometry. Rebuild these checked-in assets after changing BlockCatalog with:

```text
gradlew.bat generateBlockAssets build
```

The generator uses Java 21, Gson and the independent content catalog; it requires no image service or Python. The current ordinary Minecraft client/integrated-world and production initialization tests pass. See BENCHMARKS.md and evidence/milestone5-blocks for precise scope and measured limitations. Full V1 remains unfinished.
