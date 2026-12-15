package dev.neptune.geography;

import java.util.Properties;

public record OceanProfile(int shelfPermille, int slopePermille, int abyssPermille, int basinPermille,
                           int deepPermille, int trenchPermille, int maximumDepth, int hotspotChains, int islandScalePermille) {
    public OceanProfile {
        if (shelfPermille < 0 || slopePermille < 0 || abyssPermille < 0 || basinPermille < 0 || deepPermille < 0
            || trenchPermille < 0 || shelfPermille + slopePermille + abyssPermille + basinPermille + deepPermille + trenchPermille != 1000) {
            throw new IllegalArgumentException("Ocean depth fractions must be nonnegative and sum to 1000 permille");
        }
        if (maximumDepth < 1401 || maximumDepth > 11000 || maximumDepth > 2000 && maximumDepth <= 6000 || hotspotChains < 0 || hotspotChains > 16
            || islandScalePermille < 250 || islandScalePermille > 2000) {
            throw new IllegalArgumentException("Invalid ocean maximum depth, hotspot count, or island scale");
        }
    }

    public static OceanProfile defaults() {
        return new OceanProfile(200, 350, 300, 100, 40, 10, 1950, 5, 1000);
    }

    public static OceanProfile cubicDefaults() { return new OceanProfile(150, 200, 250, 250, 130, 20, 11000, 5, 1000); }

    public int depthBand(int band, boolean cubic) {
        return switch (band) {
            case 0 -> 50; case 1 -> 200; case 2 -> cubic ? 1000 : 400;
            case 3 -> cubic ? 4000 : 800; case 4 -> cubic ? 6000 : 1400;
            case 5 -> maximumDepth;
            default -> throw new IllegalArgumentException("Unknown ocean depth band");
        };
    }

    public static OceanProfile fromProperties(Properties properties) {
        return fromProperties(properties, defaults());
    }

    public static OceanProfile fromProperties(Properties properties, OceanProfile defaults) {
        return new OceanProfile(value(properties, "shelfPermille", defaults.shelfPermille()),
            value(properties, "slopePermille", defaults.slopePermille()), value(properties, "abyssPermille", defaults.abyssPermille()),
            value(properties, "basinPermille", defaults.basinPermille()), value(properties, "deepPermille", defaults.deepPermille()),
            value(properties, "trenchPermille", defaults.trenchPermille()), value(properties, "maximumDepth", defaults.maximumDepth()),
            value(properties, "hotspotChains", defaults.hotspotChains()), value(properties, "islandScalePermille", defaults.islandScalePermille()));
    }

    public int[] packed() {
        return new int[]{shelfPermille, slopePermille, abyssPermille, basinPermille, deepPermille, trenchPermille,
            maximumDepth, hotspotChains, islandScalePermille};
    }

    private static int value(Properties properties, String key, int fallback) {
        return Integer.parseInt(properties.getProperty("ocean." + key, Integer.toString(fallback)));
    }
}
