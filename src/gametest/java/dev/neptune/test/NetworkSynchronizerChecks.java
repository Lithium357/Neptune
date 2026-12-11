package dev.neptune.test;

import dev.neptune.NeptuneMod;
import net.fabricmc.fabric.impl.client.gametest.threading.NetworkSynchronizer;
import net.minecraft.util.thread.ThreadExecutor;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/** Exercises the actual patched Fabric class on an isolated instance, never a live/global barrier. */
public final class NetworkSynchronizerChecks {
    private NetworkSynchronizerChecks() { }

    public static void verifyLostWakeup() {
        require(!Boolean.getBoolean("fabric.client.gametest.disableNetworkSynchronizer"), "Network race gate requires enabled Fabric synchronization");
        var isolated = new NetworkSynchronizer();
        var failure = new AtomicReference<Throwable>();
        var waiter = new Thread(() -> {
            try {
                var executor = new ThreadExecutor<Runnable>("Neptune isolated packet executor") {
                    private final Thread owningThread = Thread.currentThread();
                    @Override protected boolean canExecute(Runnable task) { throw new AssertionError("Isolated barrier must not execute a task"); }
                    @Override protected Thread getThread() { return owningThread; }
                    @Override public Runnable createTask(Runnable task) { throw new AssertionError("Isolated barrier must not enqueue a task"); }
                };
                // Fabric still calls runTasks after leaving its inner wait loop; its stop predicate is already true.
                isolated.waitForPacketHandlers(executor);
            } catch (Throwable thrown) { failure.set(thrown); }
        }, "Neptune isolated Fabric packet race");
        waiter.setDaemon(true);
        ReentrantLock lock;
        try {
            var field = NetworkSynchronizer.class.getDeclaredField("morePacketsLock");
            field.setAccessible(true);
            lock = (ReentrantLock) field.get(isolated);
        } catch (ReflectiveOperationException invalidApi) {
            throw new AssertionError("Pinned Fabric network barrier lock is unavailable", invalidApi);
        }
        boolean locked = false;
        try {
            lock.lock();
            locked = true;
            isolated.preSendPacket();
            waiter.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (!lock.hasQueuedThread(waiter)) {
                require(waiter.isAlive(), "Isolated waiter must reach the lock before the receiver drains its packet");
                require(System.nanoTime() < deadline, "Isolated waiter reaches Fabric lock within two seconds");
                Thread.sleep(1);
            }
            // The outer predicate was true, but its last packet is drained/signalled before await can begin.
            isolated.preNettyHandlePacket();
            isolated.postNettyHandlePacket();
            long releasedAt = System.nanoTime();
            lock.unlock();
            locked = false;
            waiter.join(2000);
            require(!waiter.isAlive(), "Fabric lost-wakeup gate: already-drained waiter must complete within two seconds; baseline="
                + Boolean.getBoolean("neptune.test.networkRaceBaseline"));
            require(failure.get() == null, "Isolated Fabric waiter completed without failure: " + failure.get());
            require(System.nanoTime() - releasedAt < TimeUnit.SECONDS.toNanos(2), "Already-drained Fabric waiter completes below two seconds");
            NeptuneMod.LOGGER.info("FABRIC NETWORK LOST-WAKEUP PASS: actual isolated native barrier, signal-before-await forced, synchronization enabled, completionMilliseconds={}",
                (System.nanoTime() - releasedAt) / 1e6);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted isolated Fabric barrier regression", interrupted);
        } finally {
            if (locked) { lock.unlock(); }
            if (waiter.isAlive()) {
                waiter.interrupt();
                boolean restoreInterrupt = Thread.interrupted();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (waiter.isAlive() && System.nanoTime() < deadline) {
                    try { waiter.join(10); }
                    catch (InterruptedException interrupted) { restoreInterrupt = true; }
                }
                if (restoreInterrupt) { Thread.currentThread().interrupt(); }
                require(!waiter.isAlive(), "Isolated Fabric regression waiter must terminate during cleanup");
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }
}
