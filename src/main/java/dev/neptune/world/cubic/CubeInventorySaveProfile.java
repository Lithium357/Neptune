package dev.neptune.world.cubic;

import dev.neptune.NeptuneMod;

/** Owner-thread measurements scoped to one native inventory receipt, never an ordinary autosave. */
public final class CubeInventorySaveProfile implements AutoCloseable {
    public enum Stage { CAPTURE, COMPRESS, REPLACE, STATISTICS, ADVANCEMENTS, READBACK, HOST_VERIFY }

    private static final boolean enabled = Boolean.getBoolean("neptune.profile.inventorySaves");
    private static final ThreadLocal<CubeInventorySaveProfile> active = new ThreadLocal<>();
    private final long started = System.nanoTime();
    private final long[] nanos = new long[Stage.values().length];
    private final int[] calls = new int[Stage.values().length];
    private final boolean pending;
    private boolean verified;

    private CubeInventorySaveProfile(boolean pending) { this.pending = pending; }

    static CubeInventorySaveProfile begin(boolean pending) {
        if (!enabled) { return null; }
        if (active.get() != null) { throw new IllegalStateException("Nested inventory receipt save"); }
        var profile = new CubeInventorySaveProfile(pending);
        active.set(profile);
        return profile;
    }

    public static long startStage() { return active.get() == null ? 0 : System.nanoTime(); }

    public static void finishStage(Stage stage, long started) {
        var profile = active.get();
        if (profile != null && started != 0) {
            profile.nanos[stage.ordinal()] += System.nanoTime() - started;
            profile.calls[stage.ordinal()]++;
        }
    }

    void verified() { verified = true; }

    @Override public void close() {
        if (active.get() != this) { throw new IllegalStateException("Inventory profile owner mismatch"); }
        active.remove();
        long total = System.nanoTime() - started;
        long accounted = 0;
        for (long stage : nanos) { accounted += stage; }
        NeptuneMod.LOGGER.info("CUBE INVENTORY SAVE PROFILE: pending={} verified={} totalNanos={} captureNanos={} compressNanos={} replaceNanos={} statisticsNanos={} advancementsNanos={} readbackNanos={} hostVerifyNanos={} otherNanos={} captureCalls={} compressCalls={} replaceCalls={} statisticsCalls={} advancementsCalls={}",
            pending, verified, total, nanos[0], nanos[1], nanos[2], nanos[3], nanos[4], nanos[5], nanos[6], total - accounted,
            calls[0], calls[1], calls[2], calls[3], calls[4]);
    }
}
