package dev.neptune.config;

/** Explicit owner admission/work limits; a future gameplay source must persist its selected values. */
public record CubeBlockEntitySettings(int maximumCubes, int maximumEntities, long instanceBytes,
    int restoreEntriesPerTick, int captureEntriesPerTick, int saveTicks) {
    public CubeBlockEntitySettings {
        if (maximumCubes < 1 || maximumCubes > 4096 || maximumEntities < 1 || maximumEntities > 65536
            || instanceBytes < 1048576 || instanceBytes > 8L * 1024 * 1048576
            || restoreEntriesPerTick < 1 || restoreEntriesPerTick > 64
            || captureEntriesPerTick < 1 || captureEntriesPerTick > 64 || saveTicks < 1 || saveTicks > 1200) {
            throw new IllegalArgumentException("Invalid native block-entity owner budget");
        }
    }
    public static CubeBlockEntitySettings defaults() { return new CubeBlockEntitySettings(128, 2048, 256L * 1048576, 8, 4, 100); }
    /** Includes one capture/restore/write workspace plus conservative owner indexes. */
    public long reservedBytes() { return Math.addExact(instanceBytes, 32L * 1048576 + maximumCubes * 1024L + maximumEntities * 256L); }
    public static long entityBytes(int encodedBytes) {
        if (encodedBytes < 0) { throw new IllegalArgumentException("Negative native block-entity size"); }
        return Math.addExact(4096L, Math.multiplyExact(16L, encodedBytes));
    }
}
