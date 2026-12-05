package dev.neptune.landscape;

public enum LandscapeBiome {
    OCEAN, DEEP_OCEAN, FROZEN_OCEAN, BEACH, SNOWY_PLAINS, TAIGA, MEADOW,
    PLAINS, FOREST, BIRCH_FOREST, DESERT, SAVANNA, JUNGLE, SWAMP, ALPINE, SNOWY_PEAKS,
    RIVER, FROZEN_RIVER;

    public static LandscapeBiome classify(int elevation, int seaLevel, int temperature, int rain, int roughness) {
        if (elevation < seaLevel) {
            return temperature < 0 ? FROZEN_OCEAN : seaLevel - elevation > 200 ? DEEP_OCEAN : OCEAN;
        }
        if (elevation < seaLevel + 5 && temperature > 0) {
            return BEACH;
        }
        if (elevation > seaLevel + 1000 && temperature < 20) {
            return SNOWY_PEAKS;
        }
        if (elevation > seaLevel + 900 || roughness > 400) {
            return ALPINE;
        }
        if (temperature < 0) {
            return SNOWY_PLAINS;
        }
        if (temperature < 70) {
            return rain > 400 ? TAIGA : MEADOW;
        }
        if (temperature > 210 && rain < 300) {
            return DESERT;
        }
        if (temperature > 190 && rain < 650) {
            return SAVANNA;
        }
        if (temperature > 210 && rain > 1200) {
            return JUNGLE;
        }
        if (elevation < seaLevel + 35 && rain > 1100 && roughness < 30) {
            return SWAMP;
        }
        return rain > 900 ? FOREST : rain > 600 ? BIRCH_FOREST : PLAINS;
    }
}
