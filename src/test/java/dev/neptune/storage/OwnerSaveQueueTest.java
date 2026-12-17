package dev.neptune.storage;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class OwnerSaveQueueTest {
    @Test void blockedWriterDoesNotCaptureAnotherSnapshotOrBlockOwnerAndCancellationDoesNotAbortAcceptedIo() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var captured = new AtomicInteger();
        var written = Collections.synchronizedList(new ArrayList<Integer>());
        try (var queue = new OwnerSaveQueue<String>(3, 8, "save-test")) {
            try {
                var first = queue.submit("player", true, () -> { captured.incrementAndGet(); return new byte[]{1}; }, bytes -> {
                    entered.countDown(); waitFor(release); written.add((int) bytes[0]);
                });
                queue.pump(); assertTrue(entered.await(5, TimeUnit.SECONDS));
                var second = queue.submit("player", true, () -> { captured.incrementAndGet(); return new byte[]{2}; }, bytes -> written.add((int) bytes[0]));
                first.cancel(false);
                for (int tick = 0; tick < 200; tick++) { queue.pump(); }
                assertEquals(1, captured.get()); assertFalse(second.isDone()); assertTrue(queue.metrics().writing());
                assertThrows(IOException.class, () -> queue.await(second, TimeUnit.MILLISECONDS.toNanos(5)));
                assertTrue(queue.metrics().writing());
                release.countDown(); queue.await(second, TimeUnit.SECONDS.toNanos(5));
                assertEquals(List.of(1, 2), written); assertEquals(2, captured.get());
            } finally { release.countDown(); }
        }
    }
    @Test void onlyUncapturedOrdinarySavesCoalesceAndReceiptsRemainFifo() throws Exception {
        var order = new ArrayList<Integer>(); var captures = new ArrayList<Integer>();
        try (var queue = new OwnerSaveQueue<String>(3, 8, "save-test")) {
            var superseded = queue.submit("player", false, () -> { fail("Superseded ordinary save must never capture"); return new byte[0]; }, bytes -> fail());
            var receipt = queue.submit("player", true, () -> { captures.add(1); return new byte[]{1}; }, bytes -> order.add(1));
            var latest = queue.submit("player", false, () -> { captures.add(2); return new byte[]{2}; }, bytes -> order.add(2));
            assertTrue(superseded.isCompletedExceptionally()); assertFalse(receipt.isDone()); assertTrue(captures.isEmpty());
            queue.await(latest, TimeUnit.SECONDS.toNanos(5));
            assertTrue(receipt.isDone()); assertEquals(List.of(1, 2), order); assertEquals(List.of(1, 2), captures);
        }
    }
    @Test void failureRemainsObservableUntilAReplacementForTheSamePlayerSucceeds() throws Exception {
        try (var queue = new OwnerSaveQueue<String>(2, 4, "save-test")) {
            var bad = queue.submit("player", true, () -> new byte[]{1}, bytes -> { throw new IOException("disk fault"); });
            assertThrows(IOException.class, () -> queue.await(bad, TimeUnit.SECONDS.toNanos(5)));
            assertThrows(IOException.class, () -> queue.drain(TimeUnit.SECONDS.toNanos(5)));
            var other = queue.submit("other", true, () -> new byte[]{1}, bytes -> { }); queue.await(other, TimeUnit.SECONDS.toNanos(5));
            assertEquals(1, queue.metrics().failedKeys());
            var recovery = queue.submit("player", true, () -> new byte[]{2}, bytes -> { }); queue.await(recovery, TimeUnit.SECONDS.toNanos(5));
            assertEquals(0, queue.metrics().failedKeys());
        }
    }
    @Test void capacityAndEncodingFailuresRejectWithoutWritingAndOwnerCallsCannotRunOnWorkers() throws Exception {
        try (var queue = new OwnerSaveQueue<String>(1, 4, "save-test")) {
            var oversized = queue.submit("player", true, () -> new byte[5], bytes -> fail("Oversized snapshot cannot write"));
            assertThrows(RejectedExecutionException.class, () -> queue.submit("player", true, () -> new byte[1], bytes -> fail()));
            assertThrows(IOException.class, () -> queue.await(oversized, TimeUnit.SECONDS.toNanos(5)));
            assertThrows(CompletionException.class, () -> CompletableFuture.runAsync(queue::pump).join());
            var recovery = queue.submit("player", true, () -> new byte[1], bytes -> { }); queue.await(recovery, TimeUnit.SECONDS.toNanos(5));
        }
    }
    private static void waitFor(CountDownLatch latch) throws IOException {
        try { if (!latch.await(5, TimeUnit.SECONDS)) { throw new IOException("Gate timed out"); } }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IOException(failure); }
    }
}
