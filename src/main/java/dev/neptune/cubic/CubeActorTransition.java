package dev.neptune.cubic;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Owner-thread acknowledgement fences for one bounded actor/session handoff. */
public final class CubeActorTransition implements AutoCloseable {
    public enum Phase { HOLDING, LOADING, BINDING, TELEPORTING, RELEASING, LIVE, FAILED, CANCELLED }
    public enum Event { HOLD_ACK, PHYSICS_READY, BIND_ACK, TELEPORT_CONFIRMED, RELEASE_ACK }

    private final Thread owner = Thread.currentThread();
    private final long session, token, deadline;
    private final UUID actor;
    private long lastNanos;
    private Phase phase = Phase.HOLDING;
    private String failure;

    public CubeActorTransition(long session, long token, UUID actor, long startedNanos, long timeoutNanos) {
        if (session < 1 || token < 1 || timeoutNanos < 1) {
            throw new IllegalArgumentException("Actor transition requires positive session, token and timeout");
        }
        this.actor = Objects.requireNonNull(actor, "Transition actor");
        try { deadline = Math.addExact(startedNanos, timeoutNanos); }
        catch (ArithmeticException overflow) { throw new IllegalArgumentException("Actor transition deadline overflow", overflow); }
        this.session = session; this.token = token; lastNanos = startedNanos;
    }

    public void advance(long now, Event event) {
        checkOwner();
        Objects.requireNonNull(event, "Actor transition event");
        if (checkTimeout(now)) { throw new IllegalStateException(failure); }
        Event expected = switch (phase) {
            case HOLDING -> Event.HOLD_ACK;
            case LOADING -> Event.PHYSICS_READY;
            case BINDING -> Event.BIND_ACK;
            case TELEPORTING -> Event.TELEPORT_CONFIRMED;
            case RELEASING -> Event.RELEASE_ACK;
            default -> throw new IllegalStateException("Actor transition is terminal: " + phase);
        };
        if (event != expected) { throw new IllegalStateException("Expected " + expected + " while " + phase + ", received " + event); }
        phase = switch (phase) {
            case HOLDING -> Phase.LOADING;
            case LOADING -> Phase.BINDING;
            case BINDING -> Phase.TELEPORTING;
            case TELEPORTING -> Phase.RELEASING;
            case RELEASING -> Phase.LIVE;
            default -> throw new IllegalStateException("Actor transition is terminal: " + phase);
        };
    }

    /** The deadline is exclusive; terminal success/cancellation cannot later become a timeout. */
    public boolean checkTimeout(long now) {
        checkOwner();
        if (now < lastNanos) { throw new IllegalArgumentException("Actor transition time moved backwards"); }
        lastNanos = now;
        if (!terminal() && now >= deadline) {
            phase = Phase.FAILED; failure = "Actor transition timed out";
        }
        return phase == Phase.FAILED;
    }

    public void cancel(String reason) {
        checkOwner();
        Objects.requireNonNull(reason, "Actor transition cancellation reason");
        if (!terminal()) { phase = Phase.CANCELLED; failure = reason; }
    }
    public void cancel() { cancel("Actor transition cancelled"); }
    @Override public void close() { cancel(); }

    public Phase phase() { checkOwner(); return phase; }
    public long session() { checkOwner(); return session; }
    public long token() { checkOwner(); return token; }
    public UUID actor() { checkOwner(); return actor; }
    public Optional<String> failure() { checkOwner(); return Optional.ofNullable(failure); }
    private boolean terminal() { return phase == Phase.LIVE || phase == Phase.FAILED || phase == Phase.CANCELLED; }
    private void checkOwner() {
        if (Thread.currentThread() != owner) { throw new IllegalStateException("Actor transition belongs to its creating thread"); }
    }
}
