package dev.neptune.cubic;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;

class RefreshingCubeCacheTest {
    private static final CubeWorldDefinition WORLD = CubeWorldDefinition.proposedPrimary(47, "refreshing-metadata-test-v1");
    private static final CubePosition A = CubePosition.fromBlock(0, 9048, 0), B = new CubePosition(A.x() + 1, A.y(), A.z()), C = new CubePosition(A.x() + 2, A.y(), A.z());
    private record Value(long version, long bytes) { }
    private static CubeResidency.Limits limits(long resident) { return new CubeResidency.Limits(resident, 10, 20, 10, 2, 8, 32); }
    private static void await(CountDownLatch latch) { try { assertTrue(latch.await(10, TimeUnit.SECONDS)); } catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); } }
    private static void until(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) { Thread.sleep(1); }
        assertTrue(condition.getAsBoolean());
    }
    @Test void duplicateLoadsAreSharedAndOneCancelledCallerRetainsItsPhysicalChargeUntilCompletion() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        try (var cache = new RefreshingCubeCache<Value>(WORLD, limits(40), 100, key -> { entered.countDown(); await(release); return new Value(1, 10); }, value -> true, Value::bytes)) {
            var first = cache.acquire(A); await(entered); var second = cache.acquire(A);
            try { assertTrue(first.cancel(false)); assertEquals(20, cache.metrics().retainedBytes()); assertEquals(1, cache.metrics().scans()); }
            finally { release.countDown(); }
            try (var lease = second.get(10, TimeUnit.SECONDS).orElseThrow()) { assertEquals(1, lease.value().version()); assertTrue(lease.current()); }
            until(() -> cache.metrics().retainedBytes() == 0); assertTrue(first.isCancelled()); assertEquals(1, cache.metrics().scans());
        } finally { release.countDown(); }
    }
    @Test void staleRefreshIsSharedAndExistingLeasesKeepTheirImmutableVersion() throws Exception {
        var version = new AtomicLong(1); var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        try (var cache = new RefreshingCubeCache<Value>(WORLD, limits(60), 320, key -> {
            long current = version.get(); if (current == 2) { entered.countDown(); await(release); } return new Value(current, 10);
        }, value -> value.version() == version.get(), Value::bytes)) {
            try (var old = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow()) {
                version.set(2); var next = new ArrayList<CompletableFuture<java.util.Optional<RefreshingCubeCache.Lease<Value>>>>();
                next.add(cache.acquire(A)); await(entered);
                for (int count = 0; count < 5; count++) { next.add(cache.acquire(A)); }
                try { assertEquals(1, old.value().version()); assertFalse(old.current()); assertEquals(1, cache.metrics().refreshes()); }
                finally { release.countDown(); }
                for (var future : next) { try (var fresh = future.get(10, TimeUnit.SECONDS).orElseThrow()) { assertEquals(2, fresh.value().version()); assertTrue(fresh.current()); } }
                assertEquals(2, cache.metrics().scans()); assertEquals(1, old.value().version());
                assertEquals(0, cache.metrics().residency().committedWrites()); assertEquals(1, cache.metrics().residency().metadataReplacements());
            }
            assertEquals(0, cache.metrics().retainedBytes());
        } finally { release.countDown(); }
    }
    @Test void temporaryUnavailabilityAndIoFailureRemainDistinctAndRetryCanRecover() throws Exception {
        var mode = new AtomicInteger();
        try (var cache = new RefreshingCubeCache<Value>(WORLD, limits(40), 100, key -> {
            if (mode.get() == 0) { throw new RefreshingCubeCache.UnavailableException("pending source write"); }
            if (mode.get() == 1) { throw new IOException("bad record"); } return new Value(1, 10);
        }, value -> true, Value::bytes)) {
            assertTrue(cache.acquire(A).get(10, TimeUnit.SECONDS).isEmpty()); mode.set(1);
            var failure = assertThrows(java.util.concurrent.ExecutionException.class, () -> cache.acquire(A).get(10, TimeUnit.SECONDS));
            assertInstanceOf(IOException.class, failure.getCause()); mode.set(2);
            try (var lease = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow()) { assertTrue(lease.current()); }
            assertEquals(3, cache.metrics().scans()); assertEquals(0, cache.metrics().retainedBytes());
        }
    }
    @Test void retainedBudgetAndCloseRefusalPreserveOutstandingOwnership() throws Exception {
        var cache = new RefreshingCubeCache<Value>(WORLD, limits(40), 10, key -> new Value(1, 10), value -> true, Value::bytes);
        try {
            var lease = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow();
            try {
                var failure = assertThrows(java.util.concurrent.ExecutionException.class, () -> cache.acquire(B).get(10, TimeUnit.SECONDS));
                assertInstanceOf(CubeResidency.CapacityException.class, failure.getCause());
                assertThrows(IOException.class, cache::close); assertFalse(cache.metrics().closed()); assertTrue(lease.current());
            } finally { lease.close(); }
            lease.close(); assertFalse(lease.current()); assertThrows(IllegalStateException.class, lease::value);
            assertTrue(cache.evict(A));
            try (var fresh = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow()) { assertTrue(fresh.current()); }
            assertEquals(2, cache.metrics().scans());
        } finally { cache.close(); }
        assertEquals(0, cache.metrics().retainedBytes()); assertEquals(0, cache.metrics().residency().activeLeases());
    }
    @Test void lruCacheEvictsOnlyUnpinnedMetadataWithinItsReservation() throws Exception {
        try (var cache = new RefreshingCubeCache<Value>(WORLD, limits(20), 100, key -> new Value(1, 10), value -> true, Value::bytes)) {
            for (var key : new CubePosition[]{A, B, C, A}) { try (var lease = cache.acquire(key).get(10, TimeUnit.SECONDS).orElseThrow()) { assertTrue(lease.current()); } }
            assertEquals(4, cache.metrics().scans()); assertTrue(cache.metrics().residency().peakResidentAndReservedBytes() <= 20);
            try (var pinned = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow()) { assertThrows(IllegalStateException.class, () -> cache.evict(A)); }
        }
    }
    @Test void closingDrainsCancelledPhysicalLoadsWithoutResettingClaims() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var cache = new RefreshingCubeCache<Value>(WORLD, limits(40), 100, key -> { entered.countDown(); await(release); return new Value(1, 10); }, value -> true, Value::bytes);
        var pending = cache.acquire(A); await(entered); pending.cancel(false);
        var closing = CompletableFuture.runAsync(() -> { try { cache.close(); } catch (IOException error) { throw new java.util.concurrent.CompletionException(error); } });
        try { until(() -> cache.metrics().closed()); assertFalse(closing.isDone()); assertEquals(10, cache.metrics().retainedBytes()); }
        finally { release.countDown(); }
        closing.get(10, TimeUnit.SECONDS); assertEquals(0, cache.metrics().retainedBytes()); assertEquals(0, cache.metrics().residency().pendingLoads());
    }
    @Test void aSupersededResultDefersWithoutAHiddenRetryLoop() throws Exception {
        var version = new AtomicLong(1); var changing = new java.util.concurrent.atomic.AtomicBoolean(true);
        try (var cache = new RefreshingCubeCache<Value>(WORLD, limits(40), 100, key -> {
            long prior = version.get(); if (changing.get()) { version.incrementAndGet(); } return new Value(prior, 10);
        }, value -> value.version() == version.get(), Value::bytes)) {
            assertTrue(cache.acquire(A).get(10, TimeUnit.SECONDS).isEmpty()); assertEquals(2, cache.metrics().scans());
            changing.set(false); try (var lease = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow()) { assertTrue(lease.current()); }
            assertEquals(3, cache.metrics().scans()); assertEquals(0, cache.metrics().retainedBytes());
        }
    }
    @Test void closingAlsoDrainsAnAcceptedRefreshAfterItsCallerCancels() throws Exception {
        var version = new AtomicLong(1); var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var cache = new RefreshingCubeCache<Value>(WORLD, limits(40), 100, key -> {
            long current = version.get(); if (current == 2) { entered.countDown(); await(release); } return new Value(current, 10);
        }, value -> value.version() == version.get(), Value::bytes);
        try (var initial = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow()) { assertTrue(initial.current()); }
        version.set(2); var pending = cache.acquire(A); await(entered); pending.cancel(false);
        var closing = CompletableFuture.runAsync(() -> { try { cache.close(); } catch (IOException error) { throw new java.util.concurrent.CompletionException(error); } });
        try { until(() -> cache.metrics().closed()); assertFalse(closing.isDone()); assertEquals(10, cache.metrics().retainedBytes()); }
        finally { release.countDown(); }
        closing.get(10, TimeUnit.SECONDS); assertEquals(0, cache.metrics().retainedBytes()); assertEquals(0, cache.metrics().refreshingKeys());
    }
    @Test void rejectedLoaderAndRefreshThreadCloseCannotRetireTheOwningCache() throws Exception {
        var owner = new java.util.concurrent.atomic.AtomicReference<RefreshingCubeCache<Value>>(); var version = new AtomicLong(1);
        try (var cache = new RefreshingCubeCache<Value>(WORLD, limits(40), 100, key -> {
            var failure = assertThrows(IOException.class, () -> owner.get().close());
            assertTrue(failure.getMessage().contains("owning controller")); assertFalse(owner.get().metrics().closed());
            return new Value(version.get(), 10);
        }, value -> value.version() == version.get(), Value::bytes)) {
            owner.set(cache);
            try (var first = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow()) { assertTrue(first.current()); }
            version.set(2);
            try (var refreshed = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow()) { assertEquals(2, refreshed.value().version()); assertTrue(refreshed.current()); }
            assertEquals(2, cache.metrics().scans()); assertFalse(cache.metrics().closed());
        }
    }
    @Test void everyResidentSlotMayRemainPinnedWhileMetadataRefreshesInPlace() throws Exception {
        var version = new AtomicLong(1);
        try (var cache = new RefreshingCubeCache<Value>(WORLD, limits(20), 100, key -> new Value(version.get(), 10), value -> value.version() == version.get(), Value::bytes);
             var oldA = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow(); var oldB = cache.acquire(B).get(10, TimeUnit.SECONDS).orElseThrow()) {
            version.set(2);
            try (var nextA = cache.acquire(A).get(10, TimeUnit.SECONDS).orElseThrow(); var nextB = cache.acquire(B).get(10, TimeUnit.SECONDS).orElseThrow()) {
                assertTrue(nextA.current() && nextB.current()); assertFalse(oldA.current() || oldB.current());
                assertEquals(1, oldA.value().version()); assertEquals(1, oldB.value().version());
                assertEquals(20, cache.metrics().residency().residentBytes()); assertTrue(cache.metrics().residency().peakResidentAndReservedBytes() <= 20);
                assertEquals(40, cache.metrics().retainedBytes()); assertEquals(2, cache.metrics().residency().metadataReplacements());
            }
        }
    }
}
