package dev.neptune.cubic;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class CubeInterestControllerTest {
    @Test void explicitInvalidationDoesNotWaitForASparseRetirementCursorSweep() {
        try (var fixture = new Fixture(limits(65536, 1, 1, 1, 1, 4, 1, 20))) {
            fixture.controller.request(List.of(HIGH)); fixture.controller.tick(); fixture.finishLoad(0, "old");
            tickUntil(fixture, () -> fixture.puts.size() == 1); fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            var retired = fixture.controller.invalidate(HIGH); fixture.controller.tick();
            assertEquals(1, fixture.forgets.size(), "An explicitly invalidated visible value is considered in the next bounded tick");
            assertFalse(retired.isDone()); fixture.forgets.getFirst().future.complete(null); fixture.controller.tick(); retired.join();
        }
    }
    @Test void retirementCannotReportSuccessWhenItsSourceLeaseFailsToClose() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 4, 4, 1, 20))) {
            fixture.controller.request(List.of(HIGH)); fixture.controller.tick(); var resource = fixture.finishLoad(0, "old");
            tickUntil(fixture, () -> fixture.puts.size() == 1); fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            resource.failClose = true; var retired = fixture.controller.invalidate(HIGH);
            tickUntil(fixture, () -> fixture.forgets.size() == 1); fixture.forgets.getFirst().future.complete(null); fixture.controller.tick();
            assertTrue(retired.isCompletedExceptionally()); assertThrows(CompletionException.class, retired::join);
            assertEquals(CubeInterestController.Status.FAILED, fixture.controller.metrics().status());
            assertEquals(1, resource.closes.get());
        }
    }
    @Test void drainDuringReplacementWaitsForBothDataAndForgetReceipts() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 4, 4, 1, 20))) {
            fixture.controller.request(List.of(HIGH)); fixture.controller.tick(); var resource = fixture.finishLoad(0, "old");
            tickUntil(fixture, () -> fixture.puts.size() == 1); fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            var replacement = fixture.controller.replace(HIGH, "replacement").orElseThrow();
            var retired = fixture.controller.invalidate(HIGH); fixture.controller.drain(); fixture.controller.tick();
            assertEquals(Optional.of("old"), fixture.controller.appliedValue(HIGH));
            assertTrue(fixture.forgets.isEmpty()); assertFalse(retired.isDone()); assertFalse(replacement.isDone());
            fixture.puts.get(1).future.complete(null); tickUntil(fixture, () -> fixture.forgets.size() == 1);
            replacement.join(); assertFalse(retired.isDone()); assertEquals(0, resource.closes.get());
            fixture.forgets.getFirst().future.complete(null); fixture.controller.tick(); retired.join();
            assertEquals(CubeInterestController.Status.CLOSED, fixture.controller.metrics().status());
            assertEquals(0, fixture.controller.metrics().clientBytes()); assertEquals(1, resource.closes.get());
        }
    }
    @Test void acknowledgedReplacementRetainsOldQuerySupportWithoutForgetOrAdditionalLoad() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 4, 4, 1, 20))) {
            fixture.controller.request(List.of(HIGH)); fixture.controller.tick(); var resource = fixture.finishLoad(0, "old");
            tickUntil(fixture, () -> fixture.puts.size() == 1); fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            var replaced = fixture.controller.replace(HIGH, "larger value").orElseThrow();
            assertEquals(Optional.of("old"), fixture.controller.appliedValue(HIGH));
            assertEquals(1, fixture.controller.metrics().clientCubes()); assertEquals(12, fixture.controller.metrics().clientBytes());
            assertTrue(fixture.forgets.isEmpty()); assertEquals(1, fixture.loads.size()); assertEquals(0, resource.closes.get());
            assertTrue(fixture.controller.replace(HIGH, "busy").isEmpty());
            fixture.puts.get(1).future.complete(null); fixture.controller.tick(); replaced.join();
            assertEquals(Optional.of("larger value"), fixture.controller.appliedValue(HIGH));
            var shrink = fixture.controller.replace(HIGH, "x").orElseThrow();
            assertEquals(12, fixture.controller.metrics().clientBytes());
            fixture.puts.get(2).future.complete(null); fixture.controller.tick(); shrink.join();
            assertEquals(1, fixture.controller.metrics().clientBytes()); assertEquals(1, fixture.controller.metrics().visibleDesiredCubes());
            fixture.controller.request(List.of()); tickUntil(fixture, () -> fixture.forgets.size() == 1);
            fixture.forgets.getFirst().future.complete(null); fixture.controller.tick(); assertEquals(1, resource.closes.get());
        }
    }
    @Test void replacementAdmissionAndFailureRespectByteBudgetAndCancellationOwnership() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 4, 4, 1, 5))) {
            fixture.controller.request(List.of(HIGH)); fixture.controller.tick(); var resource = fixture.finishLoad(0, "abc");
            tickUntil(fixture, () -> fixture.puts.size() == 1); fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            fixture.acceptPut = false;
            assertTrue(fixture.controller.replace(HIGH, "abcd").isEmpty()); assertEquals(3, fixture.controller.metrics().clientBytes());
            assertThrows(IllegalArgumentException.class, () -> fixture.controller.replace(HIGH, "123456"));
            fixture.acceptPut = true; var result = fixture.controller.replace(HIGH, "abcd").orElseThrow();
            result.cancel(false); assertEquals(0, resource.closes.get());
            fixture.puts.get(1).future.complete(null); fixture.controller.tick();
            assertEquals(Optional.of("abcd"), fixture.controller.appliedValue(HIGH));
            var failed = fixture.controller.replace(HIGH, "a").orElseThrow();
            fixture.puts.get(2).future.completeExceptionally(new IOException("controlled replacement rejection")); fixture.controller.tick();
            assertTrue(failed.isCompletedExceptionally()); assertEquals(CubeInterestController.Status.FAILED, fixture.controller.metrics().status());
            assertEquals(1, resource.closes.get());
        }
    }
    @Test void invalidationReceiptWaitsForActualOldValueRetirementAndFailsOnAbort() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 4, 4, 1, 20))) {
            fixture.controller.request(List.of(HIGH)); fixture.controller.tick(); fixture.finishLoad(0, "old");
            tickUntil(fixture, () -> fixture.puts.size() == 1); fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            var retired = fixture.controller.invalidate(HIGH);
            tickUntil(fixture, () -> fixture.forgets.size() == 1); assertFalse(retired.isDone());
            fixture.forgets.getFirst().future.complete(null); fixture.controller.tick(); retired.join();
            tickUntil(fixture, () -> fixture.loads.size() == 2); fixture.finishLoad(1, "new");
            tickUntil(fixture, () -> fixture.puts.size() == 2); fixture.puts.get(1).future.complete(null); fixture.controller.tick();
            var stopped = fixture.controller.invalidate(HIGH); fixture.controller.abort(new IOException("stop")); assertTrue(stopped.isCompletedExceptionally());
        }
    }
    @Test void refreshRetainsOldOwnershipUntilForgetReceiptThenReacquiresWithoutChangingDemand() {
        try (var fixture = new Fixture(limits(2, 1, 1, 2, 4, 4, 1, 20))) {
            fixture.controller.request(List.of(HIGH)); fixture.controller.tick();
            var old = fixture.finishLoad(0, "old");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            fixture.controller.invalidate(HIGH); fixture.controller.invalidate(HIGH);
            tickUntil(fixture, () -> fixture.forgets.size() == 1);
            assertEquals(0, fixture.controller.metrics().visibleDesiredCubes());
            assertEquals(1, fixture.controller.metrics().clientCubes()); assertEquals(0, old.closes.get());
            assertEquals(1, fixture.loads.size());
            fixture.controller.request(List.of()); fixture.controller.request(List.of(HIGH));
            fixture.forgets.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.loads.size() == 2);
            assertEquals(1, old.closes.get());
            fixture.finishLoad(1, "new"); tickUntil(fixture, () -> fixture.puts.size() == 2);
            fixture.puts.get(1).future.complete(null); fixture.controller.tick();
            assertEquals(Optional.of("new"), fixture.controller.appliedValue(HIGH));
            assertEquals(1, fixture.controller.metrics().visibleDesiredCubes());
            assertEquals(CubeInterestController.Status.RUNNING, fixture.controller.metrics().status());
        }
    }
    @Test void invalidateDuringLoadingOrSendingDoesNotPublishAnOldValueAgain() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 4, 4, 1, 20))) {
            fixture.controller.request(List.of(HIGH)); fixture.controller.tick();
            fixture.controller.invalidate(HIGH);
            var old = fixture.finishLoad(0, "old load");
            tickUntil(fixture, () -> fixture.loads.size() == 2);
            assertEquals(1, old.closes.get()); assertTrue(fixture.puts.isEmpty());
            var sending = fixture.finishLoad(1, "sending");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.controller.invalidate(HIGH);
            fixture.puts.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.forgets.size() == 1);
            assertEquals(0, sending.closes.get());
            fixture.forgets.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.loads.size() == 3);
            assertEquals(1, sending.closes.get());
            assertEquals(0, fixture.controller.metrics().visibleDesiredCubes());
        }
    }
    private static final CubeWorldDefinition WORLD = CubeWorldDefinition.proposedPrimary(47, "cube-interest-controller-test-v1");
    private static final CubePosition HIGH = CubePosition.fromBlock(-17, 9048, -1);
    private static final CubePosition LOW = CubePosition.fromBlock(-17, -10952, -1);

    @Test void exactNonrectangularDemandPreservesOrderAndTracksEveryOwnershipPhaseUntilForgetAck() {
        try (var fixture = new Fixture(limits(2, 2, 2, 2, 4, 4, 2, 100))) {
            var demand = new ArrayList<>(List.of(LOW, HIGH));
            fixture.controller.request(demand); demand.clear();
            fixture.controller.tick();
            assertEquals(List.of(LOW, HIGH), fixture.loadPositions(), "Explicit demand order survives caller mutation");
            assertEquals(2, fixture.controller.metrics().desiredCubes());
            var loading = fixture.controller.positions();
            assertEquals(java.util.Set.of(LOW, HIGH), loading);
            assertFalse(loading.contains(CubePosition.fromBlock(-17, 48, -1)), "Disconnected demand creates no vertical bridge");
            assertThrows(UnsupportedOperationException.class, loading::clear);
            var low = fixture.finishLoad(0, "low");
            var high = fixture.finishLoad(1, "high");
            tickUntil(fixture, () -> fixture.puts.size() == 2);
            assertEquals(List.of(LOW, HIGH), fixture.puts.stream().map(Delivery::position).toList());
            assertEquals(java.util.Set.of(LOW, HIGH), fixture.controller.positions(), "Pending puts remain tracked");
            assertEquals(0, fixture.controller.metrics().visibleDesiredCubes());
            fixture.puts.forEach(delivery -> delivery.future.complete(null)); fixture.controller.tick();
            assertEquals(2, fixture.controller.metrics().visibleDesiredCubes());
            assertEquals(Optional.of("low"), fixture.controller.appliedValue(LOW));
            assertEquals(Optional.of("high"), fixture.controller.appliedValue(HIGH));
            fixture.controller.request(List.of(HIGH));
            assertEquals(1, fixture.controller.metrics().visibleDesiredCubes());
            tickUntil(fixture, () -> fixture.forgets.size() == 1);
            assertEquals(LOW, fixture.forgets.getFirst().position);
            assertEquals(java.util.Set.of(LOW, HIGH), fixture.controller.positions(), "Accepted Forget still owns a tracked pin");
            assertEquals(0, low.closes.get());
            fixture.forgets.getFirst().future.complete(null); fixture.controller.tick();
            assertEquals(java.util.Set.of(HIGH), fixture.controller.positions());
            assertEquals(java.util.Set.of(LOW, HIGH), loading, "Previously captured ownership is detached");
            assertEquals(1, low.closes.get()); assertEquals(0, high.closes.get());
            fixture.controller.request(List.of());
            assertEquals(0, fixture.controller.metrics().desiredCubes());
            tickUntil(fixture, () -> fixture.forgets.size() == 2);
            fixture.forgets.get(1).future.complete(null); fixture.controller.tick();
            assertTrue(fixture.controller.positions().isEmpty());
            assertEquals(1, high.closes.get());
            assertEquals(CubeInterestController.Status.RUNNING, fixture.controller.metrics().status());
            assertEquals(2, fixture.loads.size(), "Exact demand never implicitly acquires intermediate cubes");
        }
    }

    @Test void invalidExplicitDemandPreservesCurrentDesiredVisibleValuesAndOwnershipAtomically() {
        try (var fixture = new Fixture(limits(3, 2, 2, 3, 4, 4, 2, 100))) {
            fixture.controller.request(List.of(HIGH)); fixture.controller.tick();
            var original = fixture.finishLoad(0, "current");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            var before = fixture.controller.metrics();
            var third = new CubePosition(HIGH.x() + 1, HIGH.y(), HIGH.z());
            var outside = CubePosition.fromBlock(0, WORLD.maxYInclusive() + 1, 0);
            assertThrows(NullPointerException.class, () -> fixture.controller.request(null));
            assertThrows(NullPointerException.class, () -> fixture.controller.request(java.util.Arrays.asList(HIGH, null)));
            assertThrows(IllegalArgumentException.class, () -> fixture.controller.request(List.of(HIGH, HIGH)));
            assertThrows(IllegalArgumentException.class, () -> fixture.controller.request(List.of(HIGH, outside)));
            assertThrows(IllegalArgumentException.class, () -> fixture.controller.request(List.of(HIGH, LOW, third)),
                "Tracked capacity alone cannot override the negotiated client count");
            var oversized = new java.util.AbstractList<CubePosition>() {
                @Override public int size() { return 4; }
                @Override public CubePosition get(int index) { throw new AssertionError("Reject tracked overflow before copying"); }
            };
            assertThrows(IllegalArgumentException.class, () -> fixture.controller.request(oversized));
            assertEquals(before, fixture.controller.metrics());
            assertEquals(java.util.Set.of(HIGH), fixture.controller.positions());
            assertEquals(Optional.of("current"), fixture.controller.appliedValue(HIGH));
            fixture.controller.tick();
            assertEquals(1, fixture.loads.size()); assertTrue(fixture.forgets.isEmpty());
            assertEquals(0, original.closes.get());
            fixture.controller.request(List.of(LOW, HIGH));
            assertEquals(2, fixture.controller.metrics().desiredCubes());
            assertEquals(1, fixture.controller.metrics().visibleDesiredCubes());
            tickUntil(fixture, () -> fixture.loads.size() == 2);
            assertEquals(LOW, fixture.loads.get(1).position);
            assertEquals(java.util.Set.of(HIGH, LOW), fixture.controller.positions());
        }
    }

    @Test void appliedValueRequiresOwnerProcessedPutAcknowledgementAndEndsAtAcceptedForget() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            assertTrue(fixture.controller.appliedValue(HIGH).isEmpty());
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            assertTrue(fixture.controller.appliedValue(HIGH).isEmpty());
            var resource = fixture.finishLoad(0, "support");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            assertTrue(fixture.controller.appliedValue(HIGH).isEmpty(), "Accepted Data is not yet applied");
            fixture.puts.getFirst().future.complete(null);
            assertTrue(fixture.controller.appliedValue(HIGH).isEmpty(), "Completion must pass through the owner handoff");
            fixture.controller.tick();
            assertEquals(Optional.of("support"), fixture.controller.appliedValue(HIGH));
            assertTrue(fixture.controller.appliedValue(LOW).isEmpty());
            fixture.controller.drain();
            tickUntil(fixture, () -> fixture.forgets.size() == 1);
            assertTrue(fixture.controller.appliedValue(HIGH).isEmpty(), "An accepted Forget removes applied authority before its ACK");
            assertEquals(0, resource.closes.get(), "The pending Forget still owns its resource");
            fixture.forgets.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.controller.drained().isDone());
            assertTrue(fixture.controller.appliedValue(HIGH).isEmpty());
            assertEquals(1, resource.closes.get());
        }
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.immediateLoads = true; fixture.immediateTransfers = true;
            fixture.controller.move(HIGH, 0, 0);
            tickUntil(fixture, () -> fixture.controller.appliedValue(HIGH).isPresent());
            fixture.controller.close();
            assertTrue(fixture.controller.appliedValue(HIGH).isEmpty(), "Forced stop cannot expose old applied values");
        }
    }

    @Test void wrappedRepositoryCapacityFailureReleasesAdmissionAndRetriesWithoutLosingVisiblePins() {
        try (var fixture = new Fixture(limits(3, 1, 1, 3, 1, 1, 3, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var original = fixture.finishLoad(0, "current");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            fixture.controller.move(HIGH, 0, 1);
            tickUntil(fixture, () -> fixture.loads.size() == 2);
            long deferrals = fixture.controller.metrics().admissionDeferrals();
            var refused = fixture.loads.get(1);
            refused.future.completeExceptionally(new CompletionException(
                new CubeResidency.CapacityException("Controlled repository lease cap")));
            fixture.controller.tick();
            assertEquals(CubeInterestController.Status.RUNNING, fixture.controller.metrics().status());
            assertTrue(fixture.controller.failure().isEmpty());
            assertFalse(fixture.controller.drained().isDone());
            assertEquals(deferrals + 1, fixture.controller.metrics().admissionDeferrals());
            assertEquals(Optional.of("current"), fixture.controller.appliedValue(HIGH));
            assertEquals(0, original.closes.get());
            assertTrue(fixture.forgets.isEmpty());
            tickUntil(fixture, () -> fixture.loads.size() == 3);
            assertEquals(1, fixture.controller.metrics().pendingLoads(), "The failed load relinquished the only load slot for a retry");
            assertTrue(fixture.controller.metrics().trackedCubes() <= 3);
            for (int tick = 0; tick < 100 && fixture.controller.metrics().visibleDesiredCubes() < 3; tick++) {
                for (int index = 2; index < fixture.loads.size(); index++) {
                    if (!fixture.loads.get(index).future.isDone()) { fixture.finishLoad(index, "new"); }
                }
                for (var put : fixture.puts) { put.future.complete(null); }
                fixture.controller.tick();
                assertTrue(fixture.controller.metrics().pendingLoads() <= 1);
                assertTrue(fixture.controller.metrics().trackedCubes() <= 3);
            }
            assertEquals(3, fixture.controller.metrics().visibleDesiredCubes());
            assertEquals(4, fixture.loads.size(), "One rejected acquisition and exactly three successful cubes");
            assertEquals(0, fixture.controller.metrics().pendingLoads());
            assertEquals(3, fixture.controller.metrics().trackedCubes());
            assertTrue(fixture.controller.appliedValue(refused.position).isPresent(), "The refused cube was retried without a missing desired key");
            assertEquals(Optional.of("current"), fixture.controller.appliedValue(HIGH));
            assertTrue(fixture.resources.stream().allMatch(resource -> resource.closes.get() == 0));
            fixture.immediateTransfers = true;
            fixture.controller.drain(); tickUntil(fixture, () -> fixture.controller.drained().isDone());
            fixture.controller.drained().join();
            assertEmpty(fixture.controller);
            assertTrue(fixture.resources.stream().allMatch(resource -> resource.closes.get() == 1));
        }
    }

    @Test void capacityNamedFailureAfterAcceptedPutRemainsFatalRatherThanRetryingPublication() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var resource = fixture.finishLoad(0, "owned");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.puts.getFirst().future.completeExceptionally(new CompletionException(
                new CubeResidency.CapacityException("Failure after transport already accepted Data")));
            fixture.controller.tick();
            assertFailed(fixture.controller);
            assertEquals(1, fixture.loads.size());
            assertEquals(1, fixture.puts.size());
            assertEquals(1, resource.closes.get());
            assertTrue(fixture.controller.appliedValue(HIGH).isEmpty());
            assertEmpty(fixture.controller);
        }
    }

    @Test void sameSizedMovementReportsOnlyVisibleCubesFromTheNewDesiredKeys() {
        try (var fixture = new Fixture(limits(2, 2, 2, 2, 4, 4, 2, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            fixture.finishLoad(0, "high");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            assertEquals(1, fixture.controller.metrics().visibleDesiredCubes());
            assertEquals(1, fixture.controller.metrics().clientCubes());
            fixture.controller.move(LOW, 0, 0);
            assertEquals(1, fixture.controller.metrics().desiredCubes());
            assertEquals(0, fixture.controller.metrics().visibleDesiredCubes(),
                "Equal window sizes do not establish that any new desired key is visible");
            assertEquals(1, fixture.controller.metrics().clientCubes(), "The old client cube still exists until its forget acknowledgement");
            tickUntil(fixture, () -> fixture.loads.size() == 2);
            fixture.finishLoad(1, "low");
            tickUntil(fixture, () -> fixture.puts.size() == 2);
            assertEquals(LOW, fixture.puts.get(1).position);
            assertEquals(0, fixture.controller.metrics().visibleDesiredCubes(), "Accepted Data is not application acknowledgement");
            fixture.puts.get(1).future.complete(null); fixture.controller.tick();
            assertEquals(1, fixture.controller.metrics().visibleDesiredCubes());
        }
    }

    @Test void staleAcceptedLoadAfterMovementClosesItsResourceWithoutPublishingIt() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.controller.move(HIGH, 0, 0);
            fixture.controller.tick();
            assertEquals(List.of(HIGH), fixture.loadPositions());
            fixture.controller.move(LOW, 0, 0);
            fixture.controller.tick();
            assertEquals(1, fixture.loads.size(), "Accepted old acquisition still owns its only tracked/load slot");
            assertFalse(fixture.loads.getFirst().future.isCancelled());
            var stale = fixture.finishLoad(0, "old");
            fixture.controller.tick();
            assertEquals(1, stale.closes.get());
            assertTrue(fixture.puts.isEmpty(), "Stale loaded cube cannot reach transport");
            assertEquals(List.of(HIGH, LOW), fixture.loadPositions());
            var current = fixture.finishLoad(1, "new");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            assertEquals(LOW, fixture.puts.getFirst().position);
            assertEquals(0, current.closes.get());
        }
    }

    @Test void movementWaitsForPutAckThenForgetAckAndReacquiresWhenInterestReturns() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var original = fixture.finishLoad(0, "first");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.controller.move(LOW, 0, 0); fixture.controller.tick();
            assertTrue(fixture.forgets.isEmpty(), "Accepted put must settle before retirement can be sent");
            assertEquals(0, original.closes.get());
            fixture.puts.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.forgets.size() == 1);
            assertEquals(HIGH, fixture.forgets.getFirst().position);
            assertEquals(0, original.closes.get(), "Visible/forgetting cube retains its repository lease");
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            assertEquals(1, fixture.loads.size(), "An accepted forget cannot be retracted or replaced early");
            assertEquals(1, fixture.puts.size());
            fixture.forgets.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.loads.size() == 2);
            assertEquals(1, original.closes.get());
            assertEquals(HIGH, fixture.loads.get(1).position);
            fixture.finishLoad(1, "second");
            tickUntil(fixture, () -> fixture.puts.size() == 2);
            assertEquals(List.of("put:" + HIGH, "forget:" + HIGH, "put:" + HIGH), fixture.acceptedEvents());
        }
    }

    @Test void leaseRemainsPinnedAfterVisibilityAndUntilForgetApplicationAcknowledgement() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var resource = fixture.finishLoad(0, "cube");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            assertEquals(0, resource.closes.get());
            fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            assertEquals(1, fixture.controller.metrics().appliedCubes());
            assertEquals(1, fixture.controller.metrics().clientCubes());
            assertEquals(4, fixture.controller.metrics().clientBytes());
            assertEquals(0, resource.closes.get());
            fixture.controller.drain();
            tickUntil(fixture, () -> fixture.forgets.size() == 1);
            assertEquals(CubeInterestController.Status.DRAINING, fixture.controller.metrics().status());
            assertFalse(fixture.controller.drained().isDone());
            assertEquals(0, resource.closes.get());
            fixture.forgets.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.controller.drained().isDone());
            fixture.controller.drained().join();
            assertEquals(CubeInterestController.Status.CLOSED, fixture.controller.metrics().status());
            assertEquals(1, resource.closes.get());
            assertEmpty(fixture.controller);
        }
    }

    @Test void immediateCallbacksStayInBoundedHandoffAndEveryTickRespectsAdmissionAndActionLimits() {
        var configuration = limits(9, 2, 1, 2, 2, 1, 9, 100);
        try (var fixture = new Fixture(configuration)) {
            fixture.immediateLoads = true; fixture.immediateTransfers = true;
            fixture.controller.move(new CubePosition(0, 0, 0), 1, 0);
            fixture.controller.tick();
            assertEquals(2, fixture.loads.size());
            assertEquals(0, fixture.controller.metrics().completedLoads(), "Inline callback only hands off, never mutates controller phase");
            assertEquals(2, fixture.controller.metrics().queuedCompletions());
            assertTrue(fixture.puts.isEmpty());
            for (int tick = 0; tick < 200 && fixture.controller.metrics().appliedCubes() < 9; tick++) {
                int beforeActions = fixture.loads.size() + fixture.puts.size() + fixture.forgets.size();
                long beforeLoads = fixture.controller.metrics().completedLoads();
                fixture.controller.tick();
                var metrics = fixture.controller.metrics();
                int actions = fixture.loads.size() + fixture.puts.size() + fixture.forgets.size() - beforeActions;
                assertTrue(actions <= configuration.actionsPerTick());
                assertTrue(metrics.completedLoads() - beforeLoads <= configuration.completionsPerTick());
                assertTrue(metrics.pendingLoads() <= configuration.maximumPendingLoads());
                assertTrue(metrics.pendingTransfers() <= configuration.maximumTransfers());
                assertTrue(metrics.trackedCubes() <= configuration.maximumTrackedCubes());
                assertTrue(metrics.queuedCompletions() <= configuration.maximumPendingLoads() + configuration.maximumTransfers());
                assertEquals(CubeInterestController.Status.RUNNING, metrics.status());
            }
            assertEquals(9, fixture.controller.metrics().appliedCubes());
            assertEquals(9, fixture.loads.size());
            assertEquals(9, fixture.puts.size());
            fixture.controller.drain();
            tickUntil(fixture, () -> fixture.controller.drained().isDone());
            assertEmpty(fixture.controller);
            assertTrue(fixture.resources.stream().allMatch(resource -> resource.closes.get() == 1));
        }
    }

    @Test void finiteTickScansBoundDeferredTransportAttemptsWithoutRepeatedAcceptedOperations() {
        try (var fixture = new Fixture(limits(9, 9, 9, 1, 16, 16, 9, 100))) {
            fixture.immediateLoads = true; fixture.acceptPut = false;
            fixture.controller.move(new CubePosition(0, 0, 0), 1, 0);
            for (int tick = 0; tick < 40; tick++) {
                int beforeLoads = fixture.loads.size(), beforeAttempts = fixture.putAttempts;
                fixture.controller.tick();
                assertTrue(fixture.loads.size() - beforeLoads <= 1, "Candidate scan budget bounds new acquisitions");
                assertTrue(fixture.putAttempts - beforeAttempts <= 1, "Deferred puts cannot cause an unbounded per-tick retry loop");
                assertTrue(fixture.controller.metrics().trackedCubes() <= 9);
            }
            assertEquals(9, fixture.loads.size());
            assertTrue(fixture.puts.isEmpty());
            assertEquals(0, fixture.controller.metrics().pendingTransfers());
            assertTrue(fixture.controller.metrics().admissionDeferrals() > 0);
        }
    }

    @Test void negotiatedCountAndActualPaletteByteBudgetsRejectBeforeUnsupportedPublication() {
        try (var fixture = new Fixture(limits(9, 3, 1, 9, 9, 9, 8, 100))) {
            assertThrows(IllegalArgumentException.class, () -> fixture.controller.move(new CubePosition(0, 0, 0), 1, 0));
            assertEquals(0, fixture.controller.metrics().desiredCubes());
            assertTrue(fixture.loads.isEmpty());
            assertEquals(CubeInterestController.Status.RUNNING, fixture.controller.metrics().status());
        }
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 3))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var resource = fixture.finishLoad(0, "oversize");
            fixture.controller.tick();
            assertEquals(CubeInterestController.Status.FAILED, fixture.controller.metrics().status());
            assertTrue(fixture.puts.isEmpty());
            assertEquals(1, resource.closes.get());
            assertTrue(fixture.controller.failure().isPresent());
        }
        try (var fixture = new Fixture(limits(3, 3, 1, 3, 3, 3, 3, 5))) {
            fixture.immediateLoads = true; fixture.immediateTransfers = true; fixture.immediateValue = "xxx";
            fixture.controller.move(new CubePosition(0, 0, 0), 0, 1);
            tickUntil(fixture, () -> fixture.controller.metrics().status() == CubeInterestController.Status.FAILED);
            assertEquals(1, fixture.puts.size(), "Second three-byte palette cannot fit the five-byte client budget");
            assertTrue(fixture.controller.drained().isCompletedExceptionally());
            assertTrue(fixture.resources.stream().allMatch(resource -> resource.closes.get() == 1));
            assertEmpty(fixture.controller);
        }
    }

    @Test void replacementInterestWaitsForRetiringClientCreditsInsteadOfFailingOrOversubscribing() {
        try (var fixture = new Fixture(limits(2, 2, 2, 2, 4, 4, 1, 4))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var old = fixture.finishLoad(0, "high");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            fixture.controller.move(LOW, 0, 0);
            tickUntil(fixture, () -> fixture.forgets.size() == 1 && fixture.loads.size() == 2);
            var replacement = fixture.finishLoad(1, "low!"); fixture.controller.tick();
            assertEquals(CubeInterestController.Status.RUNNING, fixture.controller.metrics().status());
            assertEquals(1, fixture.puts.size(), "New cube waits while old resident credit belongs to an accepted forget");
            assertEquals(1, fixture.controller.metrics().clientCubes());
            assertEquals(4, fixture.controller.metrics().clientBytes());
            assertEquals(0, old.closes.get());
            assertEquals(0, replacement.closes.get());
            fixture.forgets.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.puts.size() == 2);
            assertEquals(1, old.closes.get());
            assertEquals(LOW, fixture.puts.get(1).position);
            assertEquals(1, fixture.controller.metrics().clientCubes());
            assertEquals(4, fixture.controller.metrics().clientBytes());
            assertEquals(0, replacement.closes.get());
        }
    }

    @Test void deferredAdmissionReservesNoTransferOrClientCreditAndRetriesWithoutOrderHoles() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.acceptPut = false;
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var resource = fixture.finishLoad(0, "cube");
            fixture.controller.tick(); fixture.controller.tick();
            assertTrue(fixture.puts.isEmpty());
            assertEquals(0, fixture.controller.metrics().pendingTransfers());
            assertEquals(0, fixture.controller.metrics().clientCubes());
            assertEquals(0, fixture.controller.metrics().clientBytes());
            assertEquals(0, resource.closes.get());
            fixture.acceptPut = true;
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            fixture.acceptForget = false; fixture.controller.drain();
            fixture.controller.tick(); fixture.controller.tick();
            assertTrue(fixture.forgets.isEmpty());
            assertEquals(0, fixture.controller.metrics().pendingTransfers());
            assertEquals(1, fixture.controller.metrics().clientCubes());
            assertEquals(0, resource.closes.get());
            fixture.acceptForget = true;
            tickUntil(fixture, () -> fixture.forgets.size() == 1);
            fixture.forgets.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.controller.drained().isDone());
            assertEquals(List.of("put:" + HIGH, "forget:" + HIGH), fixture.acceptedEvents());
            assertEquals(1, resource.closes.get());
            assertEmpty(fixture.controller);
        }
    }

    @Test void forceCloseDisposesLateWorkerAcquisitionWithoutRequiringAnotherOwnerTick() throws Exception {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            fixture.controller.close();
            assertTrue(fixture.controller.drained().isCompletedExceptionally());
            assertFalse(fixture.loads.getFirst().future.isCancelled());
            var resource = fixture.newResource("late");
            var workerFailure = new AtomicReference<Throwable>();
            var worker = new Thread(() -> {
                try { fixture.loads.getFirst().future.complete(resource); }
                catch (Throwable failure) { workerFailure.set(failure); }
            }, "Controlled late cube acquisition");
            worker.setDaemon(true); worker.start(); worker.join(3000);
            assertFalse(worker.isAlive());
            assertNull(workerFailure.get());
            assertEquals(1, resource.closes.get());
            assertEquals(CubeInterestController.Status.FAILED, fixture.controller.metrics().status());
            assertEmpty(fixture.controller);
            assertTrue(fixture.puts.isEmpty());
        }
    }

    @Test void gracefulDrainWaitsForStaleAcceptedLoadPutAndForgetAcknowledgements() {
        try (var fixture = new Fixture(limits(2, 2, 1, 2, 4, 4, 2, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            fixture.controller.move(LOW, 0, 0); fixture.controller.tick();
            assertEquals(2, fixture.loads.size());
            var visible = fixture.finishLoad(1, "visible");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.controller.drain(); fixture.controller.tick();
            assertFalse(fixture.controller.drained().isDone());
            assertEquals(1, fixture.controller.metrics().pendingLoads());
            assertEquals(1, fixture.controller.metrics().pendingTransfers());
            var stale = fixture.finishLoad(0, "stale"); fixture.controller.tick();
            assertEquals(1, stale.closes.get());
            assertEquals(0, fixture.controller.metrics().pendingLoads());
            assertFalse(fixture.controller.drained().isDone());
            fixture.puts.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.forgets.size() == 1);
            assertEquals(0, visible.closes.get());
            assertFalse(fixture.controller.drained().isDone());
            fixture.forgets.getFirst().future.complete(null);
            tickUntil(fixture, () -> fixture.controller.drained().isDone());
            fixture.controller.drained().join();
            assertEquals(1, visible.closes.get());
            assertEquals(CubeInterestController.Status.CLOSED, fixture.controller.metrics().status());
            assertEmpty(fixture.controller);
        }
    }

    @Test void loaderAndTransportFailuresAreExplicitAndCloseEveryOwnedResource() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var failure = new IOException("Controlled acquisition failure");
            fixture.loads.getFirst().future.completeExceptionally(failure); fixture.controller.tick();
            assertFailed(fixture.controller);
            assertTrue(fixture.puts.isEmpty());
            assertEmpty(fixture.controller);
        }
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var resource = fixture.finishLoad(0, "owned");
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.puts.getFirst().future.completeExceptionally(new IOException("Controlled application failure"));
            fixture.controller.tick();
            assertFailed(fixture.controller);
            assertEquals(1, resource.closes.get());
            assertEmpty(fixture.controller);
        }
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.throwOnAcquire = true;
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick(); fixture.controller.tick();
            assertFailed(fixture.controller);
            assertEmpty(fixture.controller);
        }
    }

    @Test void resourceCloseFailurePreventsFalseSuccessfulDrain() {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            fixture.controller.move(HIGH, 0, 0); fixture.controller.tick();
            var resource = fixture.finishLoad(0, "owned"); resource.failClose = true;
            tickUntil(fixture, () -> fixture.puts.size() == 1);
            fixture.puts.getFirst().future.complete(null); fixture.controller.tick();
            fixture.controller.drain(); tickUntil(fixture, () -> fixture.forgets.size() == 1);
            fixture.forgets.getFirst().future.complete(null); fixture.controller.tick();
            assertFailed(fixture.controller);
            assertEquals(1, resource.closes.get(), "A failing close is not repeatedly invoked against the same resource");
        }
    }

    @Test void ownerThreadGuardsRejectControlCallsWhileWorkerCompletionsRemainAllowed() throws Exception {
        try (var fixture = new Fixture(limits(1, 1, 1, 1, 2, 2, 1, 100))) {
            var failure = new AtomicReference<Throwable>();
            var worker = new Thread(() -> {
                try {
                    assertThrows(IllegalStateException.class, () -> fixture.controller.move(HIGH, 0, 0));
                    assertThrows(IllegalStateException.class, () -> fixture.controller.request(List.of(HIGH, LOW)));
                    assertThrows(IllegalStateException.class, fixture.controller::positions);
                    assertThrows(IllegalStateException.class, fixture.controller::tick);
                    assertThrows(IllegalStateException.class, fixture.controller::drain);
                    assertThrows(IllegalStateException.class, fixture.controller::metrics);
                    assertThrows(IllegalStateException.class, () -> fixture.controller.appliedValue(HIGH));
                    assertThrows(IllegalStateException.class, () -> fixture.controller.abort(new IOException("foreign")));
                    assertThrows(IllegalStateException.class, fixture.controller::close);
                } catch (Throwable problem) { failure.set(problem); }
            }, "Controlled foreign cube controller thread");
            worker.setDaemon(true); worker.start(); worker.join(3000);
            assertFalse(worker.isAlive()); assertNull(failure.get());
            assertEquals(CubeInterestController.Status.RUNNING, fixture.controller.metrics().status());
            fixture.controller.drain(); fixture.controller.tick();
            assertEquals(CubeInterestController.Status.CLOSED, fixture.controller.metrics().status());
            assertThrows(IllegalStateException.class, () -> fixture.controller.move(HIGH, 0, 0));
        }
    }

    private static void assertFailed(CubeInterestController<?> controller) {
        assertEquals(CubeInterestController.Status.FAILED, controller.metrics().status());
        assertTrue(controller.failure().isPresent());
        assertTrue(controller.drained().isCompletedExceptionally());
    }
    private static void assertEmpty(CubeInterestController<?> controller) {
        var metrics = controller.metrics();
        assertEquals(0, metrics.trackedCubes()); assertEquals(0, metrics.pendingLoads());
        assertEquals(0, metrics.pendingTransfers()); assertEquals(0, metrics.queuedCompletions());
        assertEquals(0, metrics.clientCubes()); assertEquals(0, metrics.clientBytes());
    }
    private static void tickUntil(Fixture fixture, BooleanSupplier done) {
        for (int tick = 0; tick < 1000 && !done.getAsBoolean(); tick++) { fixture.controller.tick(); }
        assertTrue(done.getAsBoolean(), "Bounded controller pump reached the controlled checkpoint");
    }
    private static CubeInterestController.Limits limits(int tracked, int loads, int transfers, int scans, int actions,
                                                         int completions, int cubes, long bytes) {
        return new CubeInterestController.Limits(tracked, loads, transfers, scans, actions, completions, cubes, bytes);
    }
    private record Load(CubePosition position, CompletableFuture<CubeInterestController.Resource<String>> future) { }
    private record Delivery(CubePosition position, String value, CompletableFuture<Void> future) { }
    private static final class TrackedResource implements CubeInterestController.Resource<String> {
        final String value;
        final AtomicInteger closes = new AtomicInteger();
        boolean failClose;
        TrackedResource(String value) { this.value = value; }
        @Override public String value() { return value; }
        @Override public void close() {
            closes.incrementAndGet();
            if (failClose) { throw new IllegalStateException("Controlled resource close failure"); }
        }
    }
    private static final class Fixture implements AutoCloseable {
        final Thread owner = Thread.currentThread();
        final List<Load> loads = new ArrayList<>();
        final List<Delivery> puts = new ArrayList<>(), forgets = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        final List<TrackedResource> resources = new CopyOnWriteArrayList<>();
        final CubeInterestController<String> controller;
        boolean immediateLoads, immediateTransfers, throwOnAcquire;
        boolean acceptPut = true, acceptForget = true;
        String immediateValue = "x";
        int putAttempts;
        Fixture(CubeInterestController.Limits configuration) {
            controller = new CubeInterestController<>(WORLD, configuration, position -> {
                assertSame(owner, Thread.currentThread());
                if (throwOnAcquire) { throw new IllegalStateException("Controlled loader admission failure"); }
                var result = new CompletableFuture<CubeInterestController.Resource<String>>();
                loads.add(new Load(position, result));
                if (immediateLoads) { result.complete(newResource(immediateValue)); }
                return result;
            }, new CubeInterestController.Transport<>() {
                @Override public Optional<CompletableFuture<Void>> put(CubePosition position, String value) {
                    assertSame(owner, Thread.currentThread()); putAttempts++;
                    if (!acceptPut) { return Optional.empty(); }
                    var result = new CompletableFuture<Void>();
                    puts.add(new Delivery(position, value, result)); events.add("put:" + position);
                    if (immediateTransfers) { result.complete(null); }
                    return Optional.of(result);
                }
                @Override public Optional<CompletableFuture<Void>> forget(CubePosition position) {
                    assertSame(owner, Thread.currentThread());
                    if (!acceptForget) { return Optional.empty(); }
                    var result = new CompletableFuture<Void>();
                    forgets.add(new Delivery(position, null, result)); events.add("forget:" + position);
                    if (immediateTransfers) { result.complete(null); }
                    return Optional.of(result);
                }
            }, String::length);
        }
        TrackedResource newResource(String value) {
            var resource = new TrackedResource(value); resources.add(resource); return resource;
        }
        TrackedResource finishLoad(int index, String value) {
            var resource = newResource(value);
            assertTrue(loads.get(index).future.complete(resource));
            return resource;
        }
        List<CubePosition> loadPositions() { return loads.stream().map(Load::position).toList(); }
        List<String> acceptedEvents() { return List.copyOf(events); }
        @Override public void close() {
            controller.close();
            for (var load : loads) {
                if (!load.future.isDone()) { load.future.complete(newResource("cleanup")); }
            }
            for (var delivery : puts) { delivery.future.complete(null); }
            for (var delivery : forgets) { delivery.future.complete(null); }
        }
    }
}
