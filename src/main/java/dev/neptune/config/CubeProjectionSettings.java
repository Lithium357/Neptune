package dev.neptune.config;

/** Owner projection queue; gameplay bootstrap must include its total reservation in world admission. */
public record CubeProjectionSettings(int maximumJobs, long retainedBytes, int entriesPerTick) {
    public CubeProjectionSettings {
        if (maximumJobs < 1 || maximumJobs > 4096 || retainedBytes < 4L * 1048576 || retainedBytes > 8L * 1024 * 1048576
            || entriesPerTick < 1 || entriesPerTick > 64) { throw new IllegalArgumentException("Invalid public projection budget"); }
    }
    public static CubeProjectionSettings defaults() { return new CubeProjectionSettings(8, 64L * 1048576, 8); }
    public long reservedBytes() { return Math.addExact(retainedBytes, 32L * 1048576 + maximumJobs * 1024L); }
}
