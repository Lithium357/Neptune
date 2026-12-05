package dev.neptune.blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/** Shared content definitions for registration, asset generation and completeness tests. */
public final class BlockCatalog {
    public enum Shape { CUBE, PILLAR, SLAB, STAIRS, WALL, FALLING, DEEP_SNOW }
    public enum Finish { NATURAL, POLISHED, SMOOTH, BRICKS, TILES, PILLAR }
    public record Material(String id, int color, float hardness) { }
    public record Definition(String id, String family, Shape shape, Finish finish, String source) { }

    public static final List<Material> MATERIALS = List.of(
        new Material("limestone", 0xc5bca3, 1.5f), new Material("marble", 0xd8d9d4, 1.8f),
        new Material("shale", 0x65615b, 1.0f), new Material("slate", 0x515964, 1.5f),
        new Material("gneiss", 0x89847e, 1.5f), new Material("schist", 0x777d78, 1.5f),
        new Material("quartzite", 0xc5afa9, 1.8f), new Material("travertine", 0xc8b993, 1.2f),
        new Material("scoria", 0x54443d, 0.9f), new Material("black_volcanic_sand", 0x3c3d40, 0.5f),
        new Material("volcanic_ash", 0x93918b, 0.4f), new Material("deep_snow", 0xd9e4e8, 0.2f));
    public static final List<Definition> BLOCKS = create();
    private static final Map<String, Definition> BY_ID = index();

    private BlockCatalog() { }

    private static List<Definition> create() {
        var blocks = new ArrayList<Definition>();
        finishes(blocks, "limestone", Finish.NATURAL, Finish.BRICKS, Finish.POLISHED, Finish.SMOOTH);
        forms(blocks, "limestone", true); forms(blocks, "limestone_bricks", true);
        finishes(blocks, "marble", Finish.NATURAL, Finish.POLISHED, Finish.SMOOTH, Finish.BRICKS, Finish.TILES, Finish.PILLAR);
        forms(blocks, "polished_marble", false); forms(blocks, "marble_bricks", true);
        finishes(blocks, "shale", Finish.NATURAL, Finish.BRICKS, Finish.POLISHED);
        forms(blocks, "shale", true); forms(blocks, "shale_bricks", true);
        finishes(blocks, "slate", Finish.NATURAL, Finish.TILES, Finish.POLISHED, Finish.BRICKS);
        forms(blocks, "slate", true); forms(blocks, "slate_tiles", true);
        finishes(blocks, "gneiss", Finish.NATURAL, Finish.POLISHED);
        finishes(blocks, "schist", Finish.NATURAL, Finish.POLISHED);
        finishes(blocks, "quartzite", Finish.NATURAL, Finish.SMOOTH);
        finishes(blocks, "travertine", Finish.NATURAL, Finish.BRICKS, Finish.PILLAR);
        finishes(blocks, "scoria", Finish.NATURAL);
        blocks.add(new Definition("black_volcanic_sand", "black_volcanic_sand", Shape.FALLING, Finish.NATURAL, ""));
        blocks.add(new Definition("volcanic_ash", "volcanic_ash", Shape.CUBE, Finish.NATURAL, ""));
        blocks.add(new Definition("deep_snow", "deep_snow", Shape.DEEP_SNOW, Finish.NATURAL, "minecraft:snow_block"));
        return List.copyOf(blocks);
    }

    private static void finishes(List<Definition> blocks, String family, Finish... finishes) {
        for (Finish finish : finishes) {
            String id = switch (finish) {
                case NATURAL -> family;
                case POLISHED -> "polished_" + family;
                case SMOOTH -> "smooth_" + family;
                case BRICKS -> family + "_bricks";
                case TILES -> family + "_tiles";
                case PILLAR -> family + "_pillar";
            };
            blocks.add(new Definition(id, family, finish == Finish.PILLAR ? Shape.PILLAR : Shape.CUBE, finish, family));
        }
    }

    private static void forms(List<Definition> blocks, String source, boolean wall) {
        Definition root = blocks.stream().filter(block -> block.id().equals(source)).findFirst().orElseThrow();
        String singular = source.endsWith("bricks") ? source.substring(0, source.length() - 1)
            : source.endsWith("tiles") ? source.substring(0, source.length() - 1) : source;
        blocks.add(new Definition(singular + "_slab", root.family(), Shape.SLAB, root.finish(), source));
        blocks.add(new Definition(singular + "_stairs", root.family(), Shape.STAIRS, root.finish(), source));
        if (wall) { blocks.add(new Definition(singular + "_wall", root.family(), Shape.WALL, root.finish(), source)); }
    }

    private static Map<String, Definition> index() {
        var result = new LinkedHashMap<String, Definition>();
        for (var block : BLOCKS) {
            if (result.put(block.id(), block) != null) { throw new IllegalStateException("Duplicate block " + block.id()); }
        }
        if (result.size() > 80) { throw new IllegalStateException("Block scope budget exceeded"); }
        return Map.copyOf(result);
    }

    public static Definition definition(String id) {
        var definition = BY_ID.get(id);
        if (definition == null) { throw new IllegalArgumentException("Unknown Neptune block " + id); }
        return definition;
    }

    public static Material material(String id) {
        return MATERIALS.stream().filter(material -> material.id().equals(id)).findFirst().orElseThrow();
    }
}
