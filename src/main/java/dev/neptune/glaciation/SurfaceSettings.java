package dev.neptune.glaciation;

import java.util.Properties;

public record SurfaceSettings(int openPercent, int partialPercent, int coveredPercent, int fractureSpacing,
                              int fractureWidth, int minimumSpeed, int minimumIceDepth, int maximumCrevasseDepth,
                              int icefallSpeed, int shelteredPowderPermille) {
    public SurfaceSettings {
        if (openPercent < 0 || openPercent > 100 || partialPercent < 0 || partialPercent > 100 || coveredPercent < 0 || coveredPercent > 100
            || openPercent + partialPercent + coveredPercent != 100
            || fractureSpacing < 16 || fractureSpacing > 128 || fractureWidth < 1 || fractureWidth > 4
            || minimumSpeed < 0 || minimumSpeed > 1000 || minimumIceDepth < 6 || minimumIceDepth > 64
            || maximumCrevasseDepth < 6 || maximumCrevasseDepth > 128 || icefallSpeed < minimumSpeed || icefallSpeed > 1000
            || shelteredPowderPermille < 0 || shelteredPowderPermille > 50) {
            throw new IllegalArgumentException("Invalid glacial fracture/snow settings");
        }
    }

    public static SurfaceSettings defaults() { return new SurfaceSettings(80, 15, 5, 48, 2, 120, 12, 40, 700, 1); }

    public static SurfaceSettings fromProperties(Properties properties) {
        var defaults = defaults();
        return new SurfaceSettings(property(properties, "snow.crevasseOpenPercent", defaults.openPercent()),
            property(properties, "snow.crevassePartialPercent", defaults.partialPercent()),
            property(properties, "snow.crevasseCoveredPercent", defaults.coveredPercent()),
            property(properties, "snow.fractureSpacing", defaults.fractureSpacing()),
            property(properties, "snow.fractureWidth", defaults.fractureWidth()),
            property(properties, "snow.crevasseMinimumSpeed", defaults.minimumSpeed()),
            property(properties, "snow.crevasseMinimumIceDepth", defaults.minimumIceDepth()),
            property(properties, "snow.maximumCrevasseDepth", defaults.maximumCrevasseDepth()),
            property(properties, "snow.icefallSpeed", defaults.icefallSpeed()),
            property(properties, "snow.shelteredPowderPermille", defaults.shelteredPowderPermille()));
    }

    public void write(Properties properties) {
        properties.setProperty("snow.crevasseOpenPercent", Integer.toString(openPercent));
        properties.setProperty("snow.crevassePartialPercent", Integer.toString(partialPercent));
        properties.setProperty("snow.crevasseCoveredPercent", Integer.toString(coveredPercent));
        properties.setProperty("snow.fractureSpacing", Integer.toString(fractureSpacing));
        properties.setProperty("snow.fractureWidth", Integer.toString(fractureWidth));
        properties.setProperty("snow.crevasseMinimumSpeed", Integer.toString(minimumSpeed));
        properties.setProperty("snow.crevasseMinimumIceDepth", Integer.toString(minimumIceDepth));
        properties.setProperty("snow.maximumCrevasseDepth", Integer.toString(maximumCrevasseDepth));
        properties.setProperty("snow.icefallSpeed", Integer.toString(icefallSpeed));
        properties.setProperty("snow.shelteredPowderPermille", Integer.toString(shelteredPowderPermille));
    }

    private static int property(Properties properties, String name, int fallback) { return Integer.parseInt(properties.getProperty(name, "" + fallback)); }
}
