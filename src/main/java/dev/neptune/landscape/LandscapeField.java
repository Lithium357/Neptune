package dev.neptune.landscape;

public enum LandscapeField {
    BASE_ELEVATION,
    THERMAL_DELTA,
    TEMPERATURE,
    PRECIPITATION,
    RECEIVER,
    ACCUMULATION,
    SPILL_HEIGHT,
    CHANNEL_WATER,
    BIOME,
    ROUGHNESS;

    public static final int COUNT = values().length;
}
