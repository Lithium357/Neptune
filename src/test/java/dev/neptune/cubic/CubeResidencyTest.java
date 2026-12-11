package dev.neptune.cubic;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class CubeResidencyTest {
    private static final CubeWorldDefinition WORLD = CubeWorldDefinition.proposedPrimary(47, "cube-residency-test-v1");
    private static final CubePosition HIGH = CubePosition.fromBlock(7, 9048, 11);
    private static final CubePosition LOW = CubePosition.fromBlock(7, -10952, 11);
    private static final CubePosition THIRD = new CubePosition(HIGH.x() + 1, HIGH.y(), HIGH.z());
    private record Value(CubePosition position, long bytes) { }

    @Test void duplicatePendingRequestsLoadOnceAndIndependentLeasesPinTheSameImmutableValue() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var loads = new AtomicInteger();
        try (var residency = new CubeResidency<>(WORLD, limits(40, 10, 10, 5, 2, 4, 8), position -> {
            loads.incrementAndGet(); entered.countDown(); await(release); return new Value(position, 6);
        }, Value::bytes)) {
            try {
                var first = residency.acquire(HIGH);
                await(entered);
                var duplicate = residency.acquire(HIGH);
                assertEquals(1, loads.get());
                assertEquals(1, residency.metrics().pendingLoads());
                assertEquals(2, residency.metrics().pendingRequests());
                assertEquals(10, residency.metrics().reservedResidentBytes());
                assertTrue(residency.peek(HIGH).isEmpty(), "Pending acquisition is never exposed as resident data");
                release.countDown();
                try (var firstLease = get(first); var secondLease = get(duplicate)) {
                    assertEquals(HIGH, firstLease.position());
                    assertSame(firstLease.value(), secondLease.value());
                    assertSame(firstLease.value(), residency.peek(HIGH).orElseThrow());
                    assertEquals(2, residency.metrics().activeLeases());
                    firstLease.close();
                    assertThrows(IllegalStateException.class, firstLease::value);
                    assertTrue(residency.peek(HIGH).isPresent(), "Other lease keeps data visible");
                    assertThrows(IllegalStateException.class, () -> residency.evict(HIGH));
                }
                assertTrue(residency.peek(HIGH).isEmpty(), "Unleased cached data is not exposed to native queries");
                assertEquals(0, residency.metrics().activeLeases());
                assertEquals(1, residency.metrics().loadedCubes());
                assertEquals(6, residency.metrics().residentBytes());
                assertIdle(residency);
            } finally { release.countDown(); }
        }
    }

    @Test void residentCapacityIsReservedBeforeIoAndPinsCannotBeEvictedToMakeRoom() throws Exception {
        var loads = new AtomicInteger();
        try (var residency = new CubeResidency<>(WORLD, limits(10, 10, 5, 5, 1, 2, 8), position -> {
            loads.incrementAndGet(); return new Value(position, 10);
        }, Value::bytes)) {
            var high = get(residency.acquire(HIGH));
            try {
                assertThrows(IllegalStateException.class, () -> residency.evict(HIGH));
                failed(residency.acquire(LOW), CubeResidency.CapacityException.class);
                assertEquals(1, loads.get(), "Capacity rejection happens before loader allocates/reads another cube");
                assertEquals(10, residency.metrics().residentBytes());
                assertEquals(10, residency.metrics().peakResidentAndReservedBytes());
                assertIdle(residency);
            } finally { high.close(); high.close(); }
            assertEquals(0, residency.metrics().activeLeases(), "Lease release is idempotent");
            assertTrue(residency.evict(HIGH));
            assertFalse(residency.evict(HIGH));
            try (var low = get(residency.acquire(LOW))) {
                assertEquals(LOW, low.value().position());
                assertEquals(2, loads.get());
                assertTrue(residency.metrics().peakResidentAndReservedBytes() <= 10);
            }
        }
    }

    @Test void releasedCacheEntryCanBeEvictedAutomaticallyWithoutAnyColumnNeighborRequest() throws Exception {
        var loads = new AtomicInteger();
        try (var residency = new CubeResidency<>(WORLD, limits(10, 10, 5, 5, 1, 2, 8), position -> {
            loads.incrementAndGet(); return new Value(position, 10);
        }, Value::bytes)) {
            try (var high = get(residency.acquire(HIGH))) { assertEquals(HIGH, high.position()); }
            try (var low = get(residency.acquire(LOW))) {
                assertTrue(residency.peek(HIGH).isEmpty());
                assertEquals(1, residency.metrics().residentCubes());
                assertEquals(2, loads.get(), "Only the two explicitly requested distant cubes are loaded");
            }
        }
    }

    @Test void boundedQueueAndTotalRequestLeaseAdmissionRejectExplicitlyWithoutDroppingAcceptedWaiters() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var loads = new AtomicInteger();
        try (var residency = new CubeResidency<>(WORLD, limits(100, 10, 5, 5, 1, 1, 3), position -> {
            loads.incrementAndGet();
            if (position.equals(HIGH)) { entered.countDown(); await(release); }
            return new Value(position, 10);
        }, Value::bytes)) {
            try {
                var first = residency.acquire(HIGH);
                await(entered);
                var queued = residency.acquire(LOW);
                failed(residency.acquire(THIRD), RejectedExecutionException.class);
                var duplicate = residency.acquire(HIGH);
                failed(residency.acquire(HIGH), CubeResidency.CapacityException.class);
                assertEquals(2, residency.metrics().pendingLoads());
                assertEquals(3, residency.metrics().pendingRequests());
                assertEquals(1, loads.get());
                release.countDown();
                try (var firstLease = get(first); var queuedLease = get(queued); var duplicateLease = get(duplicate)) {
                    assertSame(firstLease.value(), duplicateLease.value());
                    assertEquals(LOW, queuedLease.position());
                    assertEquals(2, loads.get(), "Rejected queue work never calls the loader");
                    assertEquals(3, residency.metrics().activeLeases());
                    failed(residency.acquire(HIGH), CubeResidency.CapacityException.class);
                    firstLease.close();
                    try (var replacement = get(residency.acquire(HIGH))) {
                        assertSame(duplicateLease.value(), replacement.value());
                        assertEquals(2, loads.get(), "Released admission slot is reusable without duplicate IO");
                    }
                    assertIdle(residency);
                }
                assertEquals(0, residency.metrics().activeLeases());
            } finally { release.countDown(); }
        }
    }

    @Test void cancelledWaiterCannotLeaveAnInvisiblePinAfterSharedLoadCompletes() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var residency = new CubeResidency<>(WORLD, limits(20, 10, 5, 5, 1, 2, 8), position -> {
            entered.countDown(); await(release); return new Value(position, 10);
        }, Value::bytes)) {
            try {
                var cancelled = residency.acquire(HIGH);
                await(entered);
                var accepted = residency.acquire(HIGH);
                assertTrue(cancelled.cancel(true));
                release.countDown();
                try (var lease = get(accepted)) {
                    assertEquals(HIGH, lease.position());
                    assertTrue(cancelled.isCancelled());
                    assertEquals(1, residency.metrics().activeLeases(), "Cancelled completion refunds its reserved pin");
                }
                assertEquals(0, residency.metrics().activeLeases());
                assertTrue(residency.evict(HIGH));
                assertEquals(0, residency.metrics().residentBytes());
                assertIdle(residency);
            } finally { release.countDown(); }
        }
    }

    @Test void loaderFailureRefundsReservationsAndAllowsSameCubeToRetry() throws Exception {
        var attempts = new AtomicInteger();
        try (var residency = new CubeResidency<>(WORLD, limits(10, 10, 5, 5, 1, 2, 8), position -> {
            if (attempts.incrementAndGet() == 1) { throw new IOException("Controlled cube read failure"); }
            return new Value(position, 7);
        }, Value::bytes)) {
            failed(residency.acquire(HIGH), IOException.class);
            assertEquals(0, residency.metrics().residentBytes());
            assertEquals(0, residency.metrics().activeLeases());
            assertIdle(residency);
            try (var retried = get(residency.acquire(HIGH))) {
                assertEquals(7, retried.value().bytes());
                assertEquals(2, attempts.get());
                assertEquals(1, residency.metrics().loadedCubes());
                assertTrue(residency.metrics().peakWorkingBytes() <= 5);
            }
        }
    }

    @Test void oversizedLoadedValueNeverBecomesVisibleAndRefundsWeightReservationForRetry() throws Exception {
        var attempts = new AtomicInteger();
        try (var residency = new CubeResidency<>(WORLD, limits(10, 10, 5, 5, 1, 2, 8), position ->
            new Value(position, attempts.incrementAndGet() == 1 ? 11 : 8), Value::bytes)) {
            failed(residency.acquire(HIGH), IOException.class);
            assertTrue(residency.peek(HIGH).isEmpty());
            assertEquals(0, residency.metrics().residentCubes());
            assertEquals(0, residency.metrics().loadedCubes());
            assertIdle(residency);
            try (var retried = get(residency.acquire(HIGH))) {
                assertEquals(8, retried.value().bytes());
                assertEquals(2, attempts.get());
                assertTrue(residency.metrics().peakResidentAndReservedBytes() <= 10);
            }
        }
    }

    @Test void workingBudgetSerializesTwoAdmittedWorkersAndDoesNotHoldMoreThanItsDeclaredLease() throws Exception {
        var firstEntered = new CountDownLatch(1);
        var firstRelease = new CountDownLatch(1);
        var secondEntered = new CountDownLatch(1);
        var active = new AtomicInteger();
        var peakActive = new AtomicInteger();
        try (var residency = new CubeResidency<>(WORLD, limits(40, 10, 5, 5, 2, 2, 8), position -> {
            int running = active.incrementAndGet();
            peakActive.accumulateAndGet(running, Math::max);
            try {
                if (position.equals(HIGH)) { firstEntered.countDown(); await(firstRelease); }
                else { secondEntered.countDown(); }
                return new Value(position, 10);
            } finally { active.decrementAndGet(); }
        }, Value::bytes)) {
            try {
                var high = residency.acquire(HIGH);
                await(firstEntered);
                var low = residency.acquire(LOW);
                awaitState(() -> residency.metrics().reservedResidentBytes() == 20);
                assertEquals(1, secondEntered.getCount(), "Second worker is admitted but cannot enter loader without working memory");
                assertEquals(1, active.get());
                assertEquals(5, residency.metrics().peakWorkingBytes());
                firstRelease.countDown();
                await(secondEntered);
                try (var highLease = get(high); var lowLease = get(low)) {
                    assertEquals(HIGH, highLease.position());
                    assertEquals(LOW, lowLease.position());
                    assertEquals(1, peakActive.get());
                    assertEquals(5, residency.metrics().peakWorkingBytes());
                    assertTrue(residency.metrics().peakResidentAndReservedBytes() <= 40);
                    assertIdle(residency);
                }
            } finally { firstRelease.countDown(); }
        }
    }

    @Test void closeFailsQueuedAndInflightWaitersAndReturnsAllAdmissionReservations() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var closeFailure = new AtomicReference<Throwable>();
        var closed = new CountDownLatch(1);
        var residency = new CubeResidency<>(WORLD, limits(30, 10, 5, 5, 1, 2, 8), position -> {
            entered.countDown(); await(release); return new Value(position, 10);
        }, Value::bytes);
        Thread closer = null;
        try {
            var inflight = residency.acquire(HIGH);
            await(entered);
            var queued = residency.acquire(LOW);
            closer = new Thread(() -> {
                try { residency.close(); }
                catch (Throwable failure) { closeFailure.set(failure); }
                finally { closed.countDown(); }
            }, "Cube residency controlled close test");
            closer.setDaemon(true);
            closer.start();
            awaitState(() -> {
                try { residency.peek(HIGH); return false; }
                catch (IllegalStateException closing) { return true; }
            });
            assertThrows(IllegalStateException.class, () -> residency.acquire(THIRD));
            release.countDown();
            await(closed);
            assertNull(closeFailure.get());
            failed(inflight, IllegalStateException.class);
            failed(queued, IllegalStateException.class);
            assertIdle(residency);
            assertEquals(0, residency.metrics().activeLeases());
            assertEquals(0, residency.metrics().residentCubes());
            assertEquals(0, residency.metrics().residentBytes());
            residency.close();
        } finally {
            release.countDown();
            if (closer != null) {
                closer.join(3000);
                assertFalse(closer.isAlive(), "Test-owned close thread must terminate");
            }
            residency.close();
        }
    }

    @Test void closingOwnerInvalidatesOutstandingLeaseAndLateIdempotentReleaseRefundsItsPin() throws Exception {
        var residency = new CubeResidency<>(WORLD, limits(10, 10, 5, 5, 1, 2, 8), position -> new Value(position, 10), Value::bytes);
        var lease = get(residency.acquire(HIGH));
        try {
            residency.close();
            assertThrows(IllegalStateException.class, lease::value);
            assertThrows(IllegalStateException.class, () -> residency.peek(HIGH));
        } finally { lease.close(); lease.close(); residency.close(); }
        assertEquals(0, residency.metrics().activeLeases());
        assertIdle(residency);
    }

    @Test void loaderCannotRecursivelyAcquireOrCloseItsOwnWorkerPool() throws Exception {
        var owner = new AtomicReference<CubeResidency<Value>>();
        try (var residency = new CubeResidency<>(WORLD, limits(20, 10, 5, 5, 1, 2, 8), position -> {
            assertThrows(IllegalStateException.class, () -> owner.get().acquire(LOW));
            assertThrows(IOException.class, () -> owner.get().close());
            return new Value(position, 10);
        }, Value::bytes)) {
            owner.set(residency);
            try (var lease = get(residency.acquire(HIGH))) { assertEquals(HIGH, lease.position()); }
            assertEquals(1, residency.metrics().loadedCubes());
            assertIdle(residency);
        }
    }

    @Test void outOfDefinitionRequestIsRejectedBeforeQueueAdmissionOrLoaderCalls() throws Exception {
        var loads = new AtomicInteger();
        try (var residency = new CubeResidency<>(WORLD, limits(10, 10, 5, 5, 1, 2, 8), position -> {
            loads.incrementAndGet(); return new Value(position, 10);
        }, Value::bytes)) {
            var outside = CubePosition.fromBlock(0, WORLD.maxYInclusive() + 1, 0);
            assertThrows(IllegalArgumentException.class, () -> residency.acquire(outside));
            assertEquals(0, loads.get());
            assertEquals(0, residency.metrics().residentCubes());
            assertIdle(residency);
        }
    }

    @Test void concurrentAcquireAndCloseNeverLeaveAnAcceptedFutureOrReservationBehind() throws Exception {
        var actors = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            for (int iteration = 0; iteration < 128; iteration++) {
                var residency = new CubeResidency<>(WORLD, limits(20, 10, 5, 5, 1, 2, 8),
                    position -> new Value(position, 10), Value::bytes);
                var start = new CountDownLatch(1);
                var accepted = new AtomicReference<CompletableFuture<CubeResidency.Lease<Value>>>();
                try {
                    var acquiring = actors.submit(() -> {
                        await(start);
                        try { accepted.set(residency.acquire(HIGH)); }
                        catch (IllegalStateException closed) { }
                        return null;
                    });
                    var closing = actors.submit(() -> { await(start); residency.close(); return null; });
                    start.countDown();
                    acquiring.get(3, TimeUnit.SECONDS);
                    closing.get(3, TimeUnit.SECONDS);
                    var future = accepted.get();
                    if (future != null) {
                        assertTrue(future.isDone(), "Close must settle every accepted acquisition");
                        try { future.get(3, TimeUnit.SECONDS).close(); }
                        catch (ExecutionException closedBeforeLoad) {
                            assertInstanceOf(IllegalStateException.class, closedBeforeLoad.getCause());
                        }
                    }
                    assertIdle(residency);
                    assertEquals(0, residency.metrics().activeLeases());
                } finally { start.countDown(); residency.close(); }
            }
        } finally {
            actors.shutdownNow();
            assertTrue(actors.awaitTermination(3, TimeUnit.SECONDS));
        }
    }

    private static CubeResidency.Limits limits(long resident, long maximumCube, long working, long perLoad,
        int workers, int queued, int requests) {
        return new CubeResidency.Limits(resident, maximumCube, working, perLoad, workers, queued, requests);
    }
    private static <T> CubeResidency.Lease<T> get(CompletableFuture<CubeResidency.Lease<T>> future) throws Exception {
        return future.get(3, TimeUnit.SECONDS);
    }
    private static void failed(CompletableFuture<?> future, Class<? extends Throwable> expected) {
        var failure = assertThrows(ExecutionException.class, () -> future.get(3, TimeUnit.SECONDS));
        assertInstanceOf(expected, failure.getCause());
    }
    private static void await(CountDownLatch latch) throws InterruptedException {
        assertTrue(latch.await(3, TimeUnit.SECONDS), "Controlled concurrency checkpoint completes within three seconds");
    }
    private static void awaitState(BooleanSupplier predicate) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!predicate.getAsBoolean()) {
            if (Thread.currentThread().isInterrupted() || System.nanoTime() >= deadline) {
                fail("Controlled residency state was not reached before the test deadline");
            }
            Thread.yield();
        }
    }
    private static void assertIdle(CubeResidency<?> residency) {
        var metrics = residency.metrics();
        assertEquals(0, metrics.pendingLoads());
        assertEquals(0, metrics.pendingRequests());
        assertEquals(0, metrics.reservedResidentBytes());
    }
}
