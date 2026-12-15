package dev.neptune.geography;

import java.util.Properties;

public record GenerationSettings(long seed, int width, int length, int minY, int height, int seaLevel,
                                 int continents, int plates, int oceanPermille, int tileCells,
                                 int cacheMiB, int workingMiB, int systemBudgetMiB, int workers, long storageBudgetMiB,
                                 OceanProfile ocean, boolean cubic) {
    public GenerationSettings {
        java.util.Objects.requireNonNull(ocean, "Ocean settings");
        if (width < 4096 || length < 4096 || width > 59_999_968 || length > 59_999_968) {
            throw new IllegalArgumentException("World dimensions must be 4096..59999968 blocks");
        }
        int lowerLimit = cubic ? -12288 : -2032, upperLimit = cubic ? 12288 : 2032;
        if (minY < lowerLimit || minY % 16 != 0 || height < 16 || height > upperLimit - lowerLimit || height % 16 != 0
            || (long) minY + height > upperLimit || seaLevel <= minY + 16 || seaLevel >= (long) minY + height - 16
            || ocean.maximumDepth() > (cubic ? 11000 : 2000) || cubic && ocean.maximumDepth() <= 6000) {
            throw new IllegalArgumentException("Invalid vertical profile or sea level");
        }
        if (continents < 1 || continents > 32 || plates < 2 || plates > 128 || oceanPermille < 100 || oceanPermille > 950) {
            throw new IllegalArgumentException("Invalid continent/plate count or ocean coverage");
        }
        if (tileCells < 16 || tileCells > 256 || (tileCells & (tileCells - 1)) != 0) {
            throw new IllegalArgumentException("Tile cells must be a power of two in 16..256");
        }
        if (cacheMiB < 1 || workingMiB < 4 || systemBudgetMiB < 512
            || (long) cacheMiB + workingMiB + 256 > systemBudgetMiB || workers < 1 || workers > 64 || storageBudgetMiB < 1) {
            throw new IllegalArgumentException("Invalid memory, worker, or storage budget");
        }
        long tileBytes = (long) (tileCells + 1) * (tileCells + 1) * GeoField.COUNT * Integer.BYTES;
        if (tileBytes > cacheMiB * 1048576L || tileBytes * 4 > workingMiB * 1048576L) {
            throw new IllegalArgumentException("Tile does not fit configured cache/working budget");
        }
    }

    public GenerationSettings(long seed, int width, int length, int minY, int height, int seaLevel,
                              int continents, int plates, int oceanPermille, int tileCells,
                              int cacheMiB, int workingMiB, int systemBudgetMiB, int workers, long storageBudgetMiB, OceanProfile ocean) {
        this(seed, width, length, minY, height, seaLevel, continents, plates, oceanPermille, tileCells,
            cacheMiB, workingMiB, systemBudgetMiB, workers, storageBudgetMiB, ocean, false);
    }

    public GenerationSettings(long seed, int width, int length, int minY, int height, int seaLevel,
                              int continents, int plates, int oceanPermille, int tileCells,
                              int cacheMiB, int workingMiB, int systemBudgetMiB, int workers, long storageBudgetMiB) {
        this(seed, width, length, minY, height, seaLevel, continents, plates, oceanPermille, tileCells,
            cacheMiB, workingMiB, systemBudgetMiB, workers, storageBudgetMiB, OceanProfile.defaults());
    }

    public static GenerationSettings defaults(long seed) {
        return new GenerationSettings(seed, 250000, 250000, -2032, 4064, 48, 5, 24, 750, 128,
            256, 256, 24576, Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors() / 2)), 16384);
    }

    /** Separate geographic identity for independent cubes; never a taller vanilla dimension profile. */
    public static GenerationSettings cubicDefaults(long seed) {
        var old = defaults(seed);
        return new GenerationSettings(seed, old.width(), old.length(), -12288, 24576, 48, old.continents(), old.plates(),
            old.oceanPermille(), old.tileCells(), old.cacheMiB(), old.workingMiB(), old.systemBudgetMiB(), old.workers(),
            old.storageBudgetMiB(), OceanProfile.cubicDefaults(), true);
    }

    public static GenerationSettings fromProperties(Properties properties, long seed) {
        String profile = properties.getProperty("geography.cubic", "false");
        if (!profile.equals("true") && !profile.equals("false")) { throw new IllegalArgumentException("geography.cubic must be true or false"); }
        boolean cubic = Boolean.parseBoolean(profile);
        var defaults = cubic ? cubicDefaults(seed) : defaults(seed);
        return new GenerationSettings(seed, property(properties, "world.width", defaults.width()),
            property(properties, "world.length", defaults.length()), property(properties, "world.minY", defaults.minY()),
            property(properties, "world.height", defaults.height()), property(properties, "world.seaLevel", defaults.seaLevel()),
            property(properties, "geography.continents", defaults.continents()), property(properties, "geography.plates", defaults.plates()),
            property(properties, "geography.oceanPermille", defaults.oceanPermille()), property(properties, "geography.tileCells", defaults.tileCells()),
            property(properties, "geography.cacheMiB", defaults.cacheMiB()), property(properties, "geography.workingMiB", defaults.workingMiB()),
            property(properties, "system.memoryBudgetMiB", defaults.systemBudgetMiB()), property(properties, "geography.workers", defaults.workers()),
            Long.parseLong(properties.getProperty("geography.storageMiB", Long.toString(defaults.storageBudgetMiB()))),
            OceanProfile.fromProperties(properties, defaults.ocean()), cubic);
    }

    public GenerationSettings withSeed(long worldSeed) {
        return new GenerationSettings(worldSeed, width, length, minY, height, seaLevel, continents, plates, oceanPermille,
            tileCells, cacheMiB, workingMiB, systemBudgetMiB, workers, storageBudgetMiB, ocean, cubic);
    }

    private static int property(Properties properties, String key, int fallback) {
        return Integer.parseInt(properties.getProperty(key, Integer.toString(fallback)));
    }

    public int maximumY() {
        return minY + height - 1;
    }

    public int maximumTerrainY() { return Math.min(maximumY() - 16, seaLevel + (cubic ? 9000 : 1950)); }

    public boolean contains(int x, int z) {
        return x >= -width / 2 && x < -width / 2 + width && z >= -length / 2 && z < -length / 2 + length;
    }
}
