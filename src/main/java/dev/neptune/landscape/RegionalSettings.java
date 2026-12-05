package dev.neptune.landscape;

import java.util.Properties;

public record RegionalSettings(int spacing, int tileCells, int erosionPasses, int cacheMiB) {
    public RegionalSettings {
        if (spacing < 4 || spacing > 64 || (spacing & (spacing - 1)) != 0
            || tileCells < 16 || tileCells > 128 || (tileCells & (tileCells - 1)) != 0
            || erosionPasses < 0 || erosionPasses > 16 || cacheMiB < 1 || cacheMiB > 4096) {
            throw new IllegalArgumentException("Invalid regional terrain settings");
        }
    }

    public static RegionalSettings defaults() { return new RegionalSettings(16, 64, 8, 16); }

    public static RegionalSettings fromProperties(Properties properties) {
        var defaults = defaults();
        return new RegionalSettings(Integer.parseInt(properties.getProperty("regional.spacing", "" + defaults.spacing())),
            Integer.parseInt(properties.getProperty("regional.tileCells", "" + defaults.tileCells())),
            Integer.parseInt(properties.getProperty("regional.erosionPasses", "" + defaults.erosionPasses())),
            Integer.parseInt(properties.getProperty("regional.cacheMiB", "" + defaults.cacheMiB())));
    }

    public int halo() { return erosionPasses * 2 + 1; }
    public int span() { return spacing * tileCells; }
    public int sideWithHalo() { return tileCells + 1 + halo() * 2; }
}
