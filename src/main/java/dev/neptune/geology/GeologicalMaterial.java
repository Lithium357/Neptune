package dev.neptune.geology;

public enum GeologicalMaterial {
    AIR("minecraft:air", 0x101923), STONE("minecraft:stone", 0x808080),
    DEEPSLATE("minecraft:deepslate", 0x48484e), GRANITE("minecraft:granite", 0x9a6b5b),
    DIORITE("minecraft:diorite", 0xb5b5b0), ANDESITE("minecraft:andesite", 0x777e7c),
    BASALT("minecraft:basalt", 0x444549), TUFF("minecraft:tuff", 0x6e7365),
    CALCITE("minecraft:calcite", 0xd6d9cc), SANDSTONE("minecraft:sandstone", 0xd7c58c),
    LIMESTONE("neptune:limestone", 0xc5bca3), MARBLE("neptune:marble", 0xd8d9d4),
    SHALE("neptune:shale", 0x65615b), SLATE("neptune:slate", 0x515964),
    GNEISS("neptune:gneiss", 0x89847e), SCHIST("neptune:schist", 0x777d78),
    QUARTZITE("neptune:quartzite", 0xc5afa9), TRAVERTINE("neptune:travertine", 0xc8b993),
    SCORIA("neptune:scoria", 0x54443d), BLACK_VOLCANIC_SAND("neptune:black_volcanic_sand", 0x3c3d40),
    VOLCANIC_ASH("neptune:volcanic_ash", 0x93918b);

    private final String blockId;
    private final int color;

    GeologicalMaterial(String blockId, int color) {
        this.blockId = blockId;
        this.color = color;
    }

    public String blockId() { return blockId; }
    public int color() { return color; }
}
