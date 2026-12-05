package dev.neptune.config;

import java.util.Properties;

public record ClientMemorySettings(boolean enabled, int maximumRenderDistance, int maximumSimulationDistance, int pressurePercent) {
    public ClientMemorySettings {
        if (maximumRenderDistance != 0 && (maximumRenderDistance < 2 || maximumRenderDistance > 32)
            || maximumSimulationDistance != 0 && (maximumSimulationDistance < 5 || maximumSimulationDistance > 32)
            || pressurePercent < 75 || pressurePercent > 95) { throw new IllegalArgumentException("Invalid client memory budget"); }
    }
    public static ClientMemorySettings defaults() { return new ClientMemorySettings(true, 0, 0, 88); }
    public static ClientMemorySettings fromProperties(Properties properties) {
        String enabled = properties.getProperty("client.memorySafety", "true").trim();
        if (!enabled.equalsIgnoreCase("true") && !enabled.equalsIgnoreCase("false")) {
            throw new IllegalArgumentException("client.memorySafety must explicitly be true or false");
        }
        return new ClientMemorySettings(Boolean.parseBoolean(enabled),
            Integer.parseInt(properties.getProperty("client.memory.maxRenderDistance", "0")),
            Integer.parseInt(properties.getProperty("client.memory.maxSimulationDistance", "0")),
            Integer.parseInt(properties.getProperty("client.memory.pressurePercent", "88")));
    }
    public void write(Properties properties) {
        properties.setProperty("client.memorySafety", Boolean.toString(enabled));
        properties.setProperty("client.memory.maxRenderDistance", Integer.toString(maximumRenderDistance));
        properties.setProperty("client.memory.maxSimulationDistance", Integer.toString(maximumSimulationDistance));
        properties.setProperty("client.memory.pressurePercent", Integer.toString(pressurePercent));
    }
}
