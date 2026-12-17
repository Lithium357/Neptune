package dev.neptune.test;

import dev.neptune.cubic.CubePosition;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Scoped physical-write delay/fault for workspace-only sky tests; excluded from the mod artifact. */
public final class CubeSkyWriteGate {
    private static final AtomicReference<Hold> active = new AtomicReference<>();
    private CubeSkyWriteGate() { }
    public static final class Hold implements AutoCloseable {
        private final Path directory;
        private final CubePosition position;
        private final boolean fail;
        private final boolean requiresIntent;
        private volatile boolean intentPrepared;
        private final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        private Hold(Path directory, CubePosition position, boolean fail, boolean requiresIntent) { this.directory = directory.toAbsolutePath().normalize(); this.position = position; this.fail = fail; this.requiresIntent = requiresIntent; }
        public boolean awaitEntered() throws InterruptedException { return entered.await(10, TimeUnit.SECONDS); }
        public boolean entered() { return entered.getCount() == 0; }
        @Override public void close() { active.compareAndSet(this, null); release.countDown(); }
    }
    public static Hold arm(Path directory, CubePosition position, boolean fail) {
        var hold = new Hold(directory, position, fail, false);
        if (!active.compareAndSet(null, hold)) { throw new IllegalStateException("Sky write gate already armed"); }
        return hold;
    }
    public static Hold armAfterTransferIntent(Path directory, CubePosition position, boolean fail) {
        var hold = new Hold(directory, position, fail, true);
        if (!active.compareAndSet(null, hold)) { throw new IllegalStateException("Write gate already armed"); }
        return hold;
    }
    public static void transferIntentPrepared() { var hold = active.get(); if (hold != null) { hold.intentPrepared = true; } }
    public static void beforeWrite(Path directory, CubePosition position) throws IOException {
        var hold = active.get();
        if (hold == null || !hold.directory.equals(directory) || !hold.position.equals(position) || hold.requiresIntent && !hold.intentPrepared) { return; }
        hold.entered.countDown();
        try { if (!hold.release.await(20, TimeUnit.SECONDS)) { throw new IOException("Sky write test gate timed out"); } }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IOException("Sky write test interrupted", error); }
        if (hold.fail) { throw new IOException("Injected workspace sky-record commit failure"); }
    }
}
