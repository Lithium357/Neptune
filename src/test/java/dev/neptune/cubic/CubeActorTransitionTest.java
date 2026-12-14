package dev.neptune.cubic;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static dev.neptune.cubic.CubeActorTransition.Event.*;
import static dev.neptune.cubic.CubeActorTransition.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

class CubeActorTransitionTest {
    private static final UUID ACTOR = UUID.fromString("43d60cef-2ed3-4ead-b3a5-bbc573388029");

    @Test void everyIndependentAcknowledgementFenceIsRequiredBeforeLive() {
        var transition = new CubeActorTransition(3, 7, ACTOR, 100, 100);
        assertEquals(3, transition.session()); assertEquals(7, transition.token()); assertEquals(ACTOR, transition.actor());
        assertEquals(HOLDING, transition.phase()); assertTrue(transition.failure().isEmpty());
        transition.advance(101, HOLD_ACK); assertEquals(LOADING, transition.phase());
        assertThrows(IllegalStateException.class, () -> transition.advance(102, TELEPORT_CONFIRMED));
        assertEquals(LOADING, transition.phase());
        transition.advance(103, PHYSICS_READY); assertEquals(BINDING, transition.phase());
        transition.advance(104, BIND_ACK); assertEquals(TELEPORTING, transition.phase());
        assertThrows(IllegalStateException.class, () -> transition.advance(105, RELEASE_ACK));
        assertEquals(TELEPORTING, transition.phase());
        transition.advance(106, TELEPORT_CONFIRMED); assertEquals(RELEASING, transition.phase());
        transition.advance(107, RELEASE_ACK); assertEquals(LIVE, transition.phase());
        assertFalse(transition.checkTimeout(1000));
        transition.cancel(); transition.close();
        assertEquals(LIVE, transition.phase()); assertTrue(transition.failure().isEmpty());
        assertThrows(IllegalStateException.class, () -> transition.advance(1001, RELEASE_ACK));
    }

    @Test void wrongAndDuplicateEventsCannotAdvanceOrRewriteTheCurrentFence() {
        var transition = new CubeActorTransition(1, 1, ACTOR, 0, 100);
        for (var event : CubeActorTransition.Event.values()) {
            if (event != HOLD_ACK) { assertThrows(IllegalStateException.class, () -> transition.advance(0, event)); }
            assertEquals(HOLDING, transition.phase());
        }
        transition.advance(1, HOLD_ACK);
        assertThrows(IllegalStateException.class, () -> transition.advance(2, HOLD_ACK));
        assertEquals(LOADING, transition.phase()); assertTrue(transition.failure().isEmpty());
        transition.advance(2, PHYSICS_READY);
        assertEquals(BINDING, transition.phase());
        assertThrows(NullPointerException.class, () -> transition.advance(3, null));
        assertEquals(BINDING, transition.phase());
    }

    @Test void deadlineRejectsEvenTheCorrectEventAndCannotBeRevivedByLateAcknowledgements() {
        var transition = new CubeActorTransition(1, 2, ACTOR, -20, 10);
        assertFalse(transition.checkTimeout(-11));
        assertThrows(IllegalStateException.class, () -> transition.advance(-10, HOLD_ACK));
        assertEquals(FAILED, transition.phase()); assertTrue(transition.failure().orElseThrow().contains("timed out"));
        String failure = transition.failure().orElseThrow();
        transition.cancel("replace failure"); transition.close();
        assertEquals(FAILED, transition.phase()); assertEquals(failure, transition.failure().orElseThrow());
        assertTrue(transition.checkTimeout(0));
        assertThrows(IllegalStateException.class, () -> transition.advance(1, PHYSICS_READY));
        assertEquals(FAILED, transition.phase());
        var polled = new CubeActorTransition(1, 3, ACTOR, 0, 1);
        assertTrue(polled.checkTimeout(1)); assertEquals(FAILED, polled.phase());
    }

    @Test void backwardsTimeRejectsWithoutChangingPhaseAndExactDeadlineArithmeticIsChecked() {
        var transition = new CubeActorTransition(1, 1, ACTOR, 100, 100);
        assertThrows(IllegalArgumentException.class, () -> transition.checkTimeout(99));
        assertThrows(IllegalArgumentException.class, () -> transition.advance(99, HOLD_ACK));
        assertEquals(HOLDING, transition.phase());
        transition.advance(100, HOLD_ACK);
        transition.checkTimeout(150);
        assertThrows(IllegalArgumentException.class, () -> transition.advance(149, PHYSICS_READY));
        assertEquals(LOADING, transition.phase());
        transition.advance(150, PHYSICS_READY); assertEquals(BINDING, transition.phase());
        var boundary = new CubeActorTransition(1, 1, ACTOR, Long.MAX_VALUE - 1, 1);
        assertFalse(boundary.checkTimeout(Long.MAX_VALUE - 1));
        assertTrue(boundary.checkTimeout(Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> new CubeActorTransition(1, 1, ACTOR, Long.MAX_VALUE, 1));
        assertDoesNotThrow(() -> new CubeActorTransition(1, 1, ACTOR, Long.MIN_VALUE, Long.MAX_VALUE));
    }

    @Test void cancellationAndCloseAreTerminalWithoutRewritingTheFirstReason() {
        var transition = new CubeActorTransition(1, 1, ACTOR, 0, 10);
        transition.advance(1, HOLD_ACK); transition.cancel("Actor changed world");
        transition.cancel("later reason"); transition.close();
        assertEquals(CANCELLED, transition.phase()); assertEquals("Actor changed world", transition.failure().orElseThrow());
        assertFalse(transition.checkTimeout(100));
        assertThrows(IllegalStateException.class, () -> transition.advance(101, PHYSICS_READY));
        assertEquals(CANCELLED, transition.phase());
        var closed = new CubeActorTransition(2, 2, ACTOR, 0, 10);
        closed.close(); assertEquals(CANCELLED, closed.phase());
    }

    @Test void constructorRejectsMissingIdentityAndNonpositiveLimits() {
        assertThrows(IllegalArgumentException.class, () -> new CubeActorTransition(0, 1, ACTOR, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeActorTransition(1, -1, ACTOR, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeActorTransition(1, 1, ACTOR, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new CubeActorTransition(1, 1, ACTOR, 0, Long.MIN_VALUE));
        assertThrows(NullPointerException.class, () -> new CubeActorTransition(1, 1, null, 0, 1));
    }

    @Test void everyPublicOperationBelongsToTheCreatingThread() throws Exception {
        var transition = new CubeActorTransition(1, 1, ACTOR, 0, 100);
        var failed = new AtomicReference<Throwable>();
        var worker = new Thread(() -> {
            try {
                assertThrows(IllegalStateException.class, () -> transition.advance(1, HOLD_ACK));
                assertThrows(IllegalStateException.class, () -> transition.checkTimeout(1));
                assertThrows(IllegalStateException.class, transition::cancel);
                assertThrows(IllegalStateException.class, () -> transition.cancel("foreign"));
                assertThrows(IllegalStateException.class, transition::close);
                assertThrows(IllegalStateException.class, transition::phase);
                assertThrows(IllegalStateException.class, transition::session);
                assertThrows(IllegalStateException.class, transition::token);
                assertThrows(IllegalStateException.class, transition::actor);
                assertThrows(IllegalStateException.class, transition::failure);
            } catch (Throwable problem) { failed.set(problem); }
        }, "Foreign actor transition caller");
        worker.setDaemon(true); worker.start(); worker.join(3000);
        assertFalse(worker.isAlive()); assertNull(failed.get());
        assertEquals(HOLDING, transition.phase()); assertTrue(transition.failure().isEmpty());
        transition.advance(1, HOLD_ACK); assertEquals(LOADING, transition.phase());
    }
}
