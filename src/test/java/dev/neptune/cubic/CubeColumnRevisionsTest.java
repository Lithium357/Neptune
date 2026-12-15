package dev.neptune.cubic;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class CubeColumnRevisionsTest {
    private static final CubeColumnRevisions.Column A = new CubeColumnRevisions.Column(-3, 7), B = new CubeColumnRevisions.Column(9, -11);
    @Test void pendingWritesInvalidateOnlyTheirHorizontalFootprint() {
        try (var revisions = new CubeColumnRevisions(4, 2)) {
            var a = revisions.stable(A).orElseThrow(); var b = revisions.stable(B).orElseThrow();
            try (var write = revisions.beginWrite(A)) {
                assertFalse(revisions.current(a)); assertTrue(revisions.stable(A).isEmpty());
                assertTrue(revisions.current(b)); assertTrue(revisions.current(revisions.stable(B).orElseThrow()));
            }
            var next = revisions.stable(A).orElseThrow(); assertEquals(a.identity(), next.identity()); assertTrue(next.revision() > a.revision());
            assertFalse(revisions.current(a)); assertTrue(revisions.current(List.of(next, b)));
        }
    }
    @Test void overlappingWritersRemainUnavailableUntilEveryPhysicalWriteFinishes() {
        try (var revisions = new CubeColumnRevisions(2, 2)) {
            var first = revisions.beginWrite(A); var second = revisions.beginWrite(A);
            first.close(); first.close(); assertEquals(1, revisions.metrics().activeWrites()); assertTrue(revisions.stable(A).isEmpty());
            second.close(); assertEquals(0, revisions.metrics().activeWrites()); assertEquals(0, revisions.metrics().activeColumns());
            assertTrue(revisions.current(revisions.stable(A).orElseThrow()));
        }
    }
    @Test void lruRetirementCannotValidateAnOldTokenAfterTheCoordinateReturns() {
        try (var revisions = new CubeColumnRevisions(2, 1)) {
            var a = revisions.stable(A).orElseThrow(); var b = revisions.stable(B).orElseThrow(); assertTrue(revisions.current(a));
            revisions.stable(new CubeColumnRevisions.Column(12, 34)); assertFalse(revisions.current(b));
            var replacement = revisions.stable(B).orElseThrow(); assertNotEquals(b.identity(), replacement.identity()); assertFalse(revisions.current(b));
            assertEquals(2, revisions.metrics().trackedColumns()); assertTrue(revisions.metrics().evictions() >= 2);
        }
    }
    @Test void closeRetiresProofsButAcceptedWritesCanDrainWithRealAccounting() {
        var revisions = new CubeColumnRevisions(2, 2); var a = revisions.stable(A).orElseThrow(); var write = revisions.beginWrite(B);
        revisions.close(); assertFalse(revisions.current(a)); assertFalse(revisions.current(List.of(a))); assertTrue(revisions.stable(A).isEmpty());
        assertEquals(1, revisions.metrics().activeWrites()); write.close(); assertEquals(0, revisions.metrics().activeWrites());
        try (var accepted = revisions.beginWrite(A)) { assertEquals(1, revisions.metrics().activeWrites()); }
        assertEquals(0, revisions.metrics().activeWrites()); assertEquals(0, revisions.metrics().trackedColumns());
    }
    @Test void capacityRejectionDoesNotMutateAnotherColumnsVersion() {
        assertThrows(IllegalArgumentException.class, () -> new CubeColumnRevisions(0, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeColumnRevisions(2, 66));
        try (var revisions = new CubeColumnRevisions(2, 1)) {
            var b = revisions.stable(B).orElseThrow();
            try (var write = revisions.beginWrite(A)) { assertThrows(IllegalStateException.class, () -> revisions.beginWrite(B)); assertTrue(revisions.current(b)); }
            assertTrue(revisions.current(b));
        }
    }
    @Test void groupsRejectForeignAndChangedTokensWithoutDemandingEqualColumnVersions() {
        try (var first = new CubeColumnRevisions(3, 1); var other = new CubeColumnRevisions(3, 1)) {
            var a = first.stable(A).orElseThrow(); var b = first.stable(B).orElseThrow(); var foreign = other.stable(A).orElseThrow();
            assertFalse(first.current(foreign)); assertFalse(first.current(List.of(a, foreign)));
            try (var write = first.beginWrite(A)) { assertFalse(first.current(List.of(a, b))); }
            assertTrue(first.current(List.of(first.stable(A).orElseThrow(), b)));
        }
    }
    @Test void aRealConcurrentWriterDoesNotBlockAnotherColumnsRead() throws Exception {
        try (var revisions = new CubeColumnRevisions(4, 1)) {
            var b = revisions.stable(B).orElseThrow(); var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
            var writer = CompletableFuture.runAsync(() -> {
                try (var write = revisions.beginWrite(A)) {
                    entered.countDown(); try { assertTrue(release.await(10, TimeUnit.SECONDS)); } catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
                }
            });
            try { assertTrue(entered.await(10, TimeUnit.SECONDS)); assertTrue(revisions.current(b)); assertTrue(revisions.stable(A).isEmpty()); }
            finally { release.countDown(); }
            writer.get(10, TimeUnit.SECONDS); assertEquals(0, revisions.metrics().activeWrites());
        }
    }
    @Test void retiringTrackedStateDuringAWriteDoesNotLoseTheWriteBarrier() {
        try (var revisions = new CubeColumnRevisions(1, 1)) {
            var old = revisions.stable(A).orElseThrow();
            try (var write = revisions.beginWrite(A)) { revisions.stable(B); assertFalse(revisions.current(old)); assertTrue(revisions.stable(A).isEmpty()); }
            var replacement = revisions.stable(A).orElseThrow(); assertNotEquals(old.identity(), replacement.identity()); assertFalse(revisions.current(old));
        }
    }
}
