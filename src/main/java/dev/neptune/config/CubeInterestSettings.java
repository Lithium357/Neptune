package dev.neptune.config;

import dev.neptune.cubic.CubeInterestController;
import java.util.Properties;

/** Runtime cube distances are independent of the historical column render setting. */
public record CubeInterestSettings(int horizontalDistance, int verticalDistance, int maximumTrackedCubes,
                                   int pendingLoads, int transfers, int scansPerTick, int actionsPerTick,
                                   int completionsPerTick) {
    public CubeInterestSettings {
        if (horizontalDistance < 0 || horizontalDistance > 1024 || verticalDistance < 0 || verticalDistance > 1024
            || (2L * horizontalDistance + 1) * (2L * horizontalDistance + 1) * (2L * verticalDistance + 1) > maximumTrackedCubes) {
            throw new IllegalArgumentException("Independent cube distances exceed the tracked cube budget");
        }
        new CubeInterestController.Limits(maximumTrackedCubes, pendingLoads, transfers, scansPerTick, actionsPerTick,
            completionsPerTick, Integer.MAX_VALUE, Long.MAX_VALUE);
    }
    public static CubeInterestSettings defaults() { return new CubeInterestSettings(4, 2, 1024, 2, 4, 64, 8, 16); }
    public static CubeInterestSettings simulationDefaults() { return new CubeInterestSettings(1, 1, 128, 2, 4, 64, 8, 16); }
    public CubeInterestController.Limits limits(int clientCubes, long clientBytes) {
        return new CubeInterestController.Limits(maximumTrackedCubes, pendingLoads, transfers, scansPerTick, actionsPerTick,
            completionsPerTick, clientCubes, clientBytes);
    }
    public static CubeInterestSettings fromProperties(Properties properties) {
        return fromProperties(properties, "cubes.interest.", defaults());
    }
    public static CubeInterestSettings fromProperties(Properties properties, String prefix, CubeInterestSettings d) {
        Properties values = new Properties();
        for (String key : properties.stringPropertyNames()) {
            if (key.startsWith(prefix)) { values.setProperty("cubes.interest." + key.substring(prefix.length()), properties.getProperty(key)); }
        }
        return new CubeInterestSettings(value(values, "horizontalDistance", d.horizontalDistance), value(values, "verticalDistance", d.verticalDistance),
            value(values, "maximumTrackedCubes", d.maximumTrackedCubes), value(values, "pendingLoads", d.pendingLoads),
            value(values, "transfers", d.transfers), value(values, "scansPerTick", d.scansPerTick),
            value(values, "actionsPerTick", d.actionsPerTick), value(values, "completionsPerTick", d.completionsPerTick));
    }
    private static int value(Properties properties, String key, int fallback) {
        return Integer.parseInt(properties.getProperty("cubes.interest." + key, "" + fallback));
    }
    public void write(Properties properties) {
        properties.setProperty("cubes.interest.horizontalDistance", "" + horizontalDistance);
        properties.setProperty("cubes.interest.verticalDistance", "" + verticalDistance);
        properties.setProperty("cubes.interest.maximumTrackedCubes", "" + maximumTrackedCubes);
        properties.setProperty("cubes.interest.pendingLoads", "" + pendingLoads);
        properties.setProperty("cubes.interest.transfers", "" + transfers);
        properties.setProperty("cubes.interest.scansPerTick", "" + scansPerTick);
        properties.setProperty("cubes.interest.actionsPerTick", "" + actionsPerTick);
        properties.setProperty("cubes.interest.completionsPerTick", "" + completionsPerTick);
    }
    public void write(Properties properties, String prefix) {
        Properties values = new Properties(); write(values);
        for (String key : values.stringPropertyNames()) { properties.setProperty(prefix + key.substring("cubes.interest.".length()), values.getProperty(key)); }
    }
}
