package dev.neptune.network.cubic;

import dev.neptune.cubic.CubePosition;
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
