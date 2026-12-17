package dev.neptune.config;

import java.util.Properties;

/** Persisted operational limits for the explicitly versioned inventory/edit recovery layer. */
public record CubePlayerEditSettings(int format, long diskBytes, int recordBytes, long playerNbtBytes, long timeoutNanos) {
    public CubePlayerEditSettings {
        if (format != 1 || recordBytes < 4096 || recordBytes > 1048576 || diskBytes < 2L * recordBytes + 32768
            || diskBytes > 64L * 1048576 || playerNbtBytes < 1048576 || playerNbtBytes > 64L * 1048576
            || timeoutNanos < 1000000000L || timeoutNanos > 120000000000L) {
            throw new IllegalArgumentException("Invalid player edit budgets/version");
        }
    }
    public static CubePlayerEditSettings defaults() { return new CubePlayerEditSettings(1, 1048576, 65536, 16L * 1048576, 30000000000L); }
    public long workingBytes() {
        return Math.addExact(Math.multiplyExact(4L, playerNbtBytes), 32L * 1048576 + 4L * recordBytes);
    }
    public static CubePlayerEditSettings fromProperties(Properties properties) {
        var d = defaults(); String prefix = "cubes.playerEdits.";
        return new CubePlayerEditSettings(1, Long.parseLong(properties.getProperty(prefix + "diskBytes", "" + d.diskBytes)),
            Integer.parseInt(properties.getProperty(prefix + "recordBytes", "" + d.recordBytes)),
            Long.parseLong(properties.getProperty(prefix + "playerNbtBytes", "" + d.playerNbtBytes)),
            Long.parseLong(properties.getProperty(prefix + "timeoutNanos", "" + d.timeoutNanos)));
    }
    public void write(Properties properties) {
        properties.setProperty("cubes.playerEdits.diskBytes", "" + diskBytes); properties.setProperty("cubes.playerEdits.recordBytes", "" + recordBytes);
        properties.setProperty("cubes.playerEdits.playerNbtBytes", "" + playerNbtBytes); properties.setProperty("cubes.playerEdits.timeoutNanos", "" + timeoutNanos);
    }
}
