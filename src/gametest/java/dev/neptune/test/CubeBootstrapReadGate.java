package dev.neptune.test;

import dev.neptune.cubic.CubePosition;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Test-only physical disk-load gate; never packaged in the mod. */
public final class CubeBootstrapReadGate {
    private record Gate(Path directory, CubePosition position, CountDownLatch entered, CountDownLatch release) { }
    private static volatile Gate gate;
    private CubeBootstrapReadGate() { }
    public static void arm(Path directory, CubePosition position) {
        release(); gate = new Gate(directory.toAbsolutePath().normalize(), position, new CountDownLatch(1), new CountDownLatch(1));
    }
    public static boolean entered() { var current = gate; return current != null && current.entered().getCount() == 0 && current.release().getCount() != 0; }
    public static void release() { var current = gate; if (current != null) { current.release().countDown(); } }
    public static void beforeRead(Path directory, CubePosition position) {
        var current = gate;
        if (current == null || !current.directory().equals(directory) || !current.position().equals(position)) { return; }
        current.entered().countDown();
        try {
            if (!current.release().await(20, TimeUnit.SECONDS)) { throw new IllegalStateException("Test disk-read gate was not released"); }
        } catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException("Interrupted test disk-read gate", failure); }
    }
}
