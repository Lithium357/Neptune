package dev.neptune.network.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeRole;
import dev.neptune.cubic.CubeWorldDefinition;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CubeStreamStateTest {
    private static final CubeWorldDefinition WORLD = CubeWorldDefinition.proposedPrimary(47, "cube-stream-test-v1");
    private static final CubePosition HIGH = CubePosition.fromBlock(-17, 9048, -1);
    private static final CubePosition LOW = CubePosition.fromBlock(-17, -10952, -1);
    private static final CubePosition THIRD = new CubePosition(HIGH.x() + 1, HIGH.y(), HIGH.z());
    private record Value(String label, long bytes) { }

    @Test void controlsAdvanceTheSharedWatermarkWithoutChangingEitherRoleOrCallingWeight() {
        var weights = new AtomicInteger();
        var scene = new CubeStreamState<Value>(2, 20, value -> { weights.incrementAndGet(); return value.bytes(); });
        scene.begin("minecraft:overworld", 1, WORLD);
        var visual = new Value("visual", 8); var physics = new Value("physics", 12);
        scene.put(1, 1, HIGH, visual);
        scene.put(1, 2, CubeRole.PHYSICS, HIGH, physics);
        var metrics = scene.metrics();
        var visualMetrics = scene.metrics(CubeRole.VISUAL); var physicsMetrics = scene.metrics(CubeRole.PHYSICS);
        assertTrue(scene.control(1, 3));
        assertEquals(3, scene.lastSequence());
        assertEquals(metrics, scene.metrics());
        assertEquals(visualMetrics, scene.metrics(CubeRole.VISUAL));
        assertEquals(physicsMetrics, scene.metrics(CubeRole.PHYSICS));
        assertSame(visual, scene.get(HIGH).orElseThrow());
        assertSame(physics, scene.get(CubeRole.PHYSICS, HIGH).orElseThrow());
        assertEquals(2, weights.get());
        assertFalse(scene.control(1, 3));
        assertFalse(scene.control(1, 2));
        assertFalse(scene.control(2, 4));
        assertFalse(scene.control(0, 4));
        assertThrows(IllegalStateException.class, () -> scene.control(1, 5));
        assertEquals(3, scene.lastSequence()); assertEquals(metrics, scene.metrics());
        assertThrows(IllegalStateException.class, () -> scene.put(1, 5, HIGH, new Value("gap", 1)));
        assertTrue(scene.put(1, 4, HIGH, new Value("replacement after control", 7)));
        assertEquals(new CubeStreamState.Metrics(2, 19), scene.metrics());
        assertSame(physics, scene.get(CubeRole.PHYSICS, HIGH).orElseThrow());
        assertTrue(scene.control(1, 5));
        assertTrue(scene.forget(1, 6, CubeRole.PHYSICS, HIGH));
        assertEquals(new CubeStreamState.Metrics(1, 7), scene.metrics());
        assertEquals(3, weights.get());
    }

    @Test void controlsRequireAnActiveSessionAndRespectEndNewBeginAndReset() {
        var scene = new CubeStreamState<Value>(2, 20, Value::bytes);
        assertFalse(scene.control(1, 1));
        scene.begin("minecraft:overworld", 5, WORLD);
        assertTrue(scene.control(5, 1));
        assertTrue(scene.put(5, 2, CubeRole.PHYSICS, LOW, new Value("support", 6)));
        assertTrue(scene.control(5, 3));
        assertTrue(scene.end(5, 4));
        assertFalse(scene.control(5, 5));
        assertEquals(4, scene.lastSequence());
        assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics());
        assertFalse(scene.begin("minecraft:overworld", 5, WORLD));
        assertTrue(scene.begin("minecraft:overworld", 6, WORLD));
        assertEquals(0, scene.lastSequence());
        assertFalse(scene.control(5, 1));
        assertTrue(scene.control(6, 1));
        scene.reset();
        assertEquals(0, scene.lastSequence()); assertFalse(scene.control(6, 2));
        assertTrue(scene.begin("minecraft:overworld", 1, WORLD));
        assertTrue(scene.control(1, 1));
        assertTrue(scene.put(1, 2, HIGH, new Value("fresh visual", 5)));
        assertEquals(new CubeStreamState.Metrics(1, 5), scene.metrics(CubeRole.VISUAL));
        assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics(CubeRole.PHYSICS));
    }

    @Test void rolesOwnTheSamePositionIndependentlyAndShareOneSequence() {
        var scene = new CubeStreamState<Value>(4, 40, Value::bytes);
        scene.begin("minecraft:overworld", 1, WORLD);
        var visual = new Value("visual", 8);
        var physics = new Value("physics", 9);
        scene.put(1, 1, HIGH, visual);
        scene.put(1, 2, CubeRole.PHYSICS, HIGH, physics);
        assertSame(visual, scene.get(HIGH).orElseThrow());
        assertSame(physics, scene.get(CubeRole.PHYSICS, HIGH).orElseThrow());
        assertEquals(new CubeStreamState.Metrics(2, 17), scene.metrics());
        assertEquals(new CubeStreamState.Metrics(1, 8), scene.metrics(CubeRole.VISUAL));
        assertEquals(new CubeStreamState.Metrics(1, 9), scene.metrics(CubeRole.PHYSICS));
        assertThrows(IllegalStateException.class,
            () -> scene.forget(1, 4, CubeRole.PHYSICS, HIGH));
        assertEquals(2, scene.lastSequence());
        assertTrue(scene.forget(1, 3, HIGH));
        assertTrue(scene.get(HIGH).isEmpty());
        assertSame(physics, scene.get(CubeRole.PHYSICS, HIGH).orElseThrow());
        assertEquals(new CubeStreamState.Metrics(1, 9), scene.metrics());
        assertTrue(scene.forget(1, 4, CubeRole.PHYSICS, HIGH));
        assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics());
    }

    @Test void combinedBudgetsChargeBothRolesAndOnlyReuseTheReplacedRolesCharge() {
        var scene = new CubeStreamState<Value>(2, 20, Value::bytes);
        scene.begin("minecraft:overworld", 1, WORLD);
        var shared = new Value("same immutable snapshot", 8);
        scene.put(1, 1, HIGH, shared);
        scene.put(1, 2, CubeRole.PHYSICS, HIGH, shared);
        assertEquals(new CubeStreamState.Metrics(2, 16), scene.metrics());
        assertThrows(IllegalStateException.class,
            () -> scene.put(1, 3, CubeRole.PHYSICS, LOW, new Value("count overflow", 1)));
        assertThrows(IllegalStateException.class,
            () -> scene.put(1, 3, CubeRole.PHYSICS, HIGH, new Value("byte overflow", 13)));
        assertEquals(2, scene.lastSequence());
        assertSame(shared, scene.get(CubeRole.PHYSICS, HIGH).orElseThrow());
        assertTrue(scene.put(1, 3, CubeRole.PHYSICS, HIGH, new Value("replacement", 12)));
        assertEquals(new CubeStreamState.Metrics(2, 20), scene.metrics());
        assertEquals(new CubeStreamState.Metrics(1, 8), scene.metrics(CubeRole.VISUAL));
        assertEquals(new CubeStreamState.Metrics(1, 12), scene.metrics(CubeRole.PHYSICS));
        assertSame(shared, scene.get(HIGH).orElseThrow());
        assertEquals(8, shared.bytes());
    }

    @Test void roleValidationAndStaleOperationsNeverMutateMembershipOrInvokeWeight() {
        var weights = new AtomicInteger();
        var scene = new CubeStreamState<Value>(3, 30, value -> { weights.incrementAndGet(); return value.bytes(); });
        scene.begin("minecraft:overworld", 2, WORLD);
        scene.put(2, 1, CubeRole.PHYSICS, HIGH, new Value("support", 10));
        assertFalse(scene.put(2, 1, CubeRole.VISUAL, HIGH, new Value("duplicate other role", 10)));
        assertFalse(scene.put(1, 2, CubeRole.VISUAL, LOW, new Value("stale session", 10)));
        assertFalse(scene.forget(2, 1, CubeRole.PHYSICS, HIGH));
        assertThrows(NullPointerException.class, () -> scene.put(2, 2, null, HIGH, new Value("null role", 1)));
        assertThrows(NullPointerException.class, () -> scene.forget(2, 2, null, HIGH));
        assertThrows(NullPointerException.class, () -> scene.get(null, HIGH));
        assertThrows(NullPointerException.class, () -> scene.metrics(null));
        assertThrows(NullPointerException.class, () -> scene.positions(null));
        assertEquals(1, weights.get());
        assertEquals(1, scene.lastSequence());
        assertEquals(new CubeStreamState.Metrics(1, 10), scene.metrics());
        assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics(CubeRole.VISUAL));
        assertTrue(scene.put(2, 2, CubeRole.VISUAL, LOW, new Value("valid retry", 5)));
    }

    @Test void positionsAreDetachedImmutableAndLifecycleClearsBothRoles() {
        var scene = new CubeStreamState<Value>(4, 40, Value::bytes);
        scene.begin("minecraft:overworld", 1, WORLD);
        scene.put(1, 1, HIGH, new Value("visual", 4));
        scene.put(1, 2, CubeRole.PHYSICS, LOW, new Value("physics", 5));
        var positions = scene.positions(CubeRole.PHYSICS);
        assertEquals(java.util.Set.of(LOW), positions);
        assertEquals(java.util.Set.of(HIGH), scene.positions(CubeRole.VISUAL));
        assertThrows(UnsupportedOperationException.class, () -> positions.add(THIRD));
        scene.put(1, 3, CubeRole.PHYSICS, THIRD, new Value("more support", 6));
        assertEquals(java.util.Set.of(LOW), positions, "Previously captured ownership is unchanged");
        assertEquals(java.util.Set.of(LOW, THIRD), scene.positions(CubeRole.PHYSICS));
        assertTrue(scene.begin("minecraft:overworld", 2, WORLD));
        for (var role : CubeRole.values()) {
            assertTrue(scene.positions(role).isEmpty());
            assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics(role));
        }
        scene.put(2, 1, HIGH, new Value("visual", 4));
        scene.put(2, 2, CubeRole.PHYSICS, LOW, new Value("physics", 5));
        assertTrue(scene.end(2, 3));
        assertFalse(scene.begin("minecraft:overworld", 2, WORLD));
        assertTrue(scene.positions(CubeRole.VISUAL).isEmpty());
        assertTrue(scene.positions(CubeRole.PHYSICS).isEmpty());
        scene.begin("minecraft:overworld", 3, WORLD);
        scene.put(3, 1, HIGH, new Value("visual", 4));
        scene.put(3, 2, CubeRole.PHYSICS, LOW, new Value("physics", 5));
        scene.reset();
        assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics());
        assertTrue(scene.positions(CubeRole.VISUAL).isEmpty());
        assertTrue(scene.positions(CubeRole.PHYSICS).isEmpty());
        assertTrue(scene.begin("minecraft:overworld", 1, WORLD));
    }

    @Test void exactSignedCubesRemainIndependentAndCapturedReplacementsStayImmutable() {
        var scene = new CubeStreamState<Value>(4, 40, Value::bytes);
        assertFalse(scene.active());
        assertTrue(scene.get(HIGH).isEmpty());
        assertTrue(scene.begin("minecraft:overworld", 1, WORLD));
        assertTrue(scene.active());
        assertEquals(WORLD, scene.definition());
        assertEquals("minecraft:overworld", scene.dimension());
        assertEquals(0, scene.lastSequence());
        var captured = new Value("high-original", 8);
        var low = new Value("low", 7);
        assertTrue(scene.put(1, 1, HIGH, captured));
        assertTrue(scene.put(1, 2, LOW, low));
        assertSame(captured, scene.get(HIGH).orElseThrow());
        assertSame(low, scene.get(LOW).orElseThrow());
        assertNotEquals(HIGH.y(), LOW.y());
        assertEquals(2, scene.metrics().residentCubes());
        assertEquals(15, scene.metrics().residentBytes());
        var replacement = new Value("high-edited", 10);
        assertTrue(scene.put(1, 3, HIGH, replacement));
        assertSame(replacement, scene.get(HIGH).orElseThrow());
        assertSame(low, scene.get(LOW).orElseThrow());
        assertEquals("high-original", captured.label());
        assertEquals(17, scene.metrics().residentBytes());
        assertEquals(3, scene.lastSequence());
    }

    @Test void staleSessionsAndDuplicateOperationsCannotMutateOrChargeTheScene() {
        var weights = new AtomicInteger();
        var scene = new CubeStreamState<Value>(2, 20, value -> { weights.incrementAndGet(); return value.bytes(); });
        assertTrue(scene.begin("minecraft:overworld", 3, WORLD));
        var original = new Value("original", 10);
        assertTrue(scene.put(3, 1, HIGH, original));
        assertFalse(scene.put(3, 1, HIGH, new Value("duplicate", 10)));
        assertFalse(scene.put(3, 0, HIGH, new Value("stale", 10)));
        assertFalse(scene.put(2, 2, HIGH, new Value("old session", 10)));
        assertFalse(scene.put(4, 2, HIGH, new Value("unannounced future session", 10)));
        assertFalse(scene.forget(2, 2, HIGH));
        assertFalse(scene.forget(3, 1, HIGH));
        assertFalse(scene.end(2, 2));
        assertFalse(scene.end(3, 1));
        assertFalse(scene.begin("minecraft:the_end", 2, WORLD));
        assertFalse(scene.begin("minecraft:the_nether", 3, WORLD));
        assertEquals("minecraft:overworld", scene.dimension());
        assertSame(original, scene.get(HIGH).orElseThrow());
        assertEquals(1, scene.lastSequence());
        assertEquals(1, weights.get(), "Stale or duplicate operations never call the weight callback");
        assertEquals(new CubeStreamState.Metrics(1, 10), scene.metrics());
    }

    @Test void sequenceGapsRejectWithoutChangingAnyStateAndTheExpectedSequenceCanRetry() {
        var scene = new CubeStreamState<Value>(2, 20, Value::bytes);
        scene.begin("minecraft:overworld", 1, WORLD);
        var original = new Value("original", 8);
        scene.put(1, 1, HIGH, original);
        assertThrows(IllegalStateException.class, () -> scene.put(1, 3, LOW, new Value("gap", 5)));
        assertThrows(IllegalStateException.class, () -> scene.forget(1, 3, HIGH));
        assertThrows(IllegalStateException.class, () -> scene.end(1, 3));
        assertSame(original, scene.get(HIGH).orElseThrow());
        assertEquals(new CubeStreamState.Metrics(1, 8), scene.metrics());
        assertEquals(1, scene.lastSequence());
        assertTrue(scene.put(1, 2, LOW, new Value("expected", 5)));
        assertEquals(2, scene.lastSequence());
    }

    @Test void countAndByteLimitsRejectBeforeMutationButReplacementCanReuseItsOwnCharge() {
        var scene = new CubeStreamState<Value>(2, 20, Value::bytes);
        scene.begin("minecraft:overworld", 1, WORLD);
        var high = new Value("high", 10);
        scene.put(1, 1, HIGH, high);
        scene.put(1, 2, LOW, new Value("low", 9));
        assertThrows(IllegalStateException.class, () -> scene.put(1, 3, THIRD, new Value("count overflow", 1)));
        assertThrows(IllegalStateException.class, () -> scene.put(1, 3, HIGH, new Value("byte overflow", 12)));
        assertEquals(2, scene.lastSequence());
        assertSame(high, scene.get(HIGH).orElseThrow());
        assertEquals(new CubeStreamState.Metrics(2, 19), scene.metrics());
        assertTrue(scene.put(1, 3, HIGH, new Value("smaller replacement", 5)));
        assertEquals(new CubeStreamState.Metrics(2, 14), scene.metrics());
        assertTrue(scene.forget(1, 4, LOW));
        assertTrue(scene.put(1, 5, THIRD, new Value("new after forget", 15)));
        assertEquals(new CubeStreamState.Metrics(2, 20), scene.metrics());
    }

    @Test void invalidValuesBoundsAndWeightFailuresPreserveTheExpectedSequenceAndOldValue() {
        var scene = new CubeStreamState<Value>(2, 20, value -> {
            if (value.label().equals("weight failure")) { throw new IllegalArgumentException("Controlled weight failure"); }
            return value.bytes();
        });
        scene.begin("minecraft:overworld", 1, WORLD);
        var original = new Value("original", 10);
        scene.put(1, 1, HIGH, original);
        var outside = CubePosition.fromBlock(0, WORLD.maxYInclusive() + 1, 0);
        assertThrows(IllegalArgumentException.class, () -> scene.put(1, 2, outside, new Value("outside", 1)));
        assertThrows(IllegalArgumentException.class, () -> scene.forget(1, 2, outside));
        assertThrows(NullPointerException.class, () -> scene.put(1, 2, HIGH, null));
        assertThrows(IllegalArgumentException.class, () -> scene.put(1, 2, HIGH, new Value("zero", 0)));
        assertThrows(IllegalArgumentException.class, () -> scene.put(1, 2, HIGH, new Value("negative", -1)));
        assertThrows(IllegalArgumentException.class, () -> scene.put(1, 2, HIGH, new Value("oversize", 21)));
        assertThrows(IllegalArgumentException.class, () -> scene.put(1, 2, HIGH, new Value("weight failure", 1)));
        assertSame(original, scene.get(HIGH).orElseThrow());
        assertEquals(1, scene.lastSequence());
        assertEquals(new CubeStreamState.Metrics(1, 10), scene.metrics());
        assertTrue(scene.put(1, 2, HIGH, new Value("retry", 8)));
        assertEquals(8, scene.metrics().residentBytes());
    }

    @Test void forgetIsOrderedEvenForMissingCubesAndEndKeepsSessionWatermark() {
        var scene = new CubeStreamState<Value>(2, 20, Value::bytes);
        scene.begin("minecraft:overworld", 4, WORLD);
        scene.put(4, 1, HIGH, new Value("high", 10));
        assertTrue(scene.forget(4, 2, LOW), "An ordered forget of an absent cube still advances delivery sequence");
        assertEquals(1, scene.metrics().residentCubes());
        assertTrue(scene.forget(4, 3, HIGH));
        assertTrue(scene.get(HIGH).isEmpty());
        assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics());
        scene.put(4, 4, LOW, new Value("low", 6));
        assertTrue(scene.end(4, 5));
        assertFalse(scene.active());
        assertTrue(scene.get(LOW).isEmpty());
        assertEquals(4, scene.session());
        assertEquals(5, scene.lastSequence());
        assertFalse(scene.begin("minecraft:overworld", 4, WORLD));
        assertFalse(scene.begin("minecraft:overworld", 3, WORLD));
        assertFalse(scene.put(4, 6, HIGH, new Value("resurrection", 5)));
        assertTrue(scene.begin("minecraft:overworld", 5, WORLD));
        assertTrue(scene.active());
        assertEquals(0, scene.lastSequence());
        assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics());
    }

    @Test void newWorldSessionAndExplicitResetRemovePreviousWorldIdentityAndValues() {
        var scene = new CubeStreamState<Value>(2, 20, Value::bytes);
        scene.begin("minecraft:overworld", 8, WORLD);
        scene.put(8, 1, HIGH, new Value("old world", 10));
        var newWorld = CubeWorldDefinition.proposedPrimary(99, "cube-stream-other-world-v1");
        assertTrue(scene.begin("neptune:other_scene", 9, newWorld));
        assertTrue(scene.get(HIGH).isEmpty());
        assertEquals(newWorld, scene.definition());
        assertEquals("neptune:other_scene", scene.dimension());
        assertFalse(scene.put(8, 2, HIGH, new Value("stale old world", 10)));
        assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics());
        scene.put(9, 1, LOW, new Value("new world", 6));
        scene.reset();
        assertFalse(scene.active());
        assertNull(scene.definition());
        assertNull(scene.dimension());
        assertEquals(0, scene.session());
        assertEquals(0, scene.lastSequence());
        assertEquals(new CubeStreamState.Metrics(0, 0), scene.metrics());
        assertTrue(scene.get(LOW).isEmpty());
        assertTrue(scene.begin("minecraft:overworld", 1, WORLD), "A different connection can restart its positive session IDs");
    }

    @Test void invalidBeginCannotDestroyAnExistingValidSceneAndBudgetsAvoidOverflow() {
        var scene = new CubeStreamState<Value>(2, Long.MAX_VALUE, Value::bytes);
        scene.begin("minecraft:overworld", 1, WORLD);
        var original = new Value("large charge", Long.MAX_VALUE - 1);
        scene.put(1, 1, HIGH, original);
        assertThrows(IllegalArgumentException.class, () -> scene.begin("", 2, WORLD));
        assertThrows(IllegalArgumentException.class, () -> scene.begin("minecraft:overworld", 0, WORLD));
        assertThrows(NullPointerException.class, () -> scene.begin("minecraft:overworld", 2, null));
        assertThrows(IllegalStateException.class, () -> scene.put(1, 2, LOW, new Value("overflow", 2)));
        assertSame(original, scene.get(HIGH).orElseThrow());
        assertEquals(Long.MAX_VALUE - 1, scene.metrics().residentBytes());
        assertEquals(1, scene.session());
        assertEquals(1, scene.lastSequence());
        assertThrows(IllegalArgumentException.class, () -> new CubeStreamState<Value>(0, 1, Value::bytes));
        assertThrows(IllegalArgumentException.class, () -> new CubeStreamState<Value>(1, 0, Value::bytes));
    }
}
