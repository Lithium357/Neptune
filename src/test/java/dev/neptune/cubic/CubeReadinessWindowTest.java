package dev.neptune.cubic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CubeReadinessWindowTest {
    @Test void exactSixteenBoundaryIncludesTheNeighborAndKeepsDeterministicImmutableOrder() {
        var cubes = CubeReadinessWindow.required(16, 16, 16, 16.6, 17.8, 16.6, 0, 0, 0, 0, 8).orElseThrow();
        assertEquals(List.of(new CubePosition(0, 0, 0), new CubePosition(1, 0, 0),
            new CubePosition(0, 0, 1), new CubePosition(1, 0, 1), new CubePosition(0, 1, 0),
            new CubePosition(1, 1, 0), new CubePosition(0, 1, 1), new CubePosition(1, 1, 1)), cubes);
        assertThrows(UnsupportedOperationException.class, () -> cubes.add(new CubePosition(2, 2, 2)));
        assertTrue(CubeReadinessWindow.required(16, 16, 16, 16.6, 17.8, 16.6, 0, 0, 0, 0, 7).isEmpty());
    }

    @Test void twoBlockPaddingAndEpsilonIncludeTheCubeBelowAnExactPaddedEdge() {
        var cubes = CubeReadinessWindow.required(18, 8, 8, 18.6, 9.8, 8.6, 0, 0, 0, 0, 2).orElseThrow();
        assertEquals(List.of(new CubePosition(0, 0, 0), new CubePosition(1, 0, 0)), cubes,
            "18 minus2 minus epsilon reaches below16 into cube zero");
        var justAbove = CubeReadinessWindow.required(18.000001, 8, 8, 18.6, 9.8, 8.6, 0, 0, 0, 0, 1).orElseThrow();
        assertEquals(List.of(new CubePosition(1, 0, 0)), justAbove);
        var upper = CubeReadinessWindow.required(8, 8, 8, 13.99999995, 9.8, 8.6, 0, 0, 0, 0, 2).orElseThrow();
        assertEquals(List.of(new CubePosition(0, 0, 0), new CubePosition(1, 0, 0)), upper,
            "Upper padding plus epsilon reaches16");
    }

    @Test void negativeCoordinatesUseFloorDivisionRatherThanTruncatingTowardZero() {
        var cubes = CubeReadinessWindow.required(-16, -16, -16, -15.4, -14.2, -15.4, 0, 0, 0, 0, 8).orElseThrow();
        assertEquals(List.of(new CubePosition(-2, -2, -2), new CubePosition(-1, -2, -2),
            new CubePosition(-2, -2, -1), new CubePosition(-1, -2, -1), new CubePosition(-2, -1, -2),
            new CubePosition(-1, -1, -2), new CubePosition(-2, -1, -1), new CubePosition(-1, -1, -1)), cubes);
    }

    @Test void positiveAndNegativeTargetHeightsRemainDistinctFullIntegerCubes() {
        var high = CubeReadinessWindow.required(8, 9048, 8, 8.6, 9049.8, 8.6, 0, 0, 0, 0, 1).orElseThrow();
        var low = CubeReadinessWindow.required(8, -10952, 8, 8.6, -10950.2, 8.6, 0, 0, 0, 0, 1).orElseThrow();
        assertEquals(List.of(CubePosition.fromBlock(8, 9048, 8)), high);
        assertEquals(List.of(CubePosition.fromBlock(8, -10952, 8)), low);
        assertNotEquals(high, low);
        assertNotEquals(CubePosition.fromBlock(8, 856, 8), high.getFirst());
        assertNotEquals(CubePosition.fromBlock(8, 1336, 8), low.getFirst());
    }

    @Test void sweptUpwardDownwardHorizontalAndStepMovementIncludesIntermediateSupport() {
        assertEquals(List.of(new CubePosition(0, 0, 0), new CubePosition(0, 1, 0)),
            CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 0, 16, 0, 0, 2).orElseThrow());
        assertEquals(List.of(new CubePosition(0, -1, 0), new CubePosition(0, 0, 0)),
            CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 0, -16, 0, 0, 2).orElseThrow());
        assertEquals(List.of(new CubePosition(0, 0, 0), new CubePosition(0, 1, 0)),
            CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 0, 0, 0, 16, 2).orElseThrow());
        assertEquals(List.of(new CubePosition(-1, 0, 0), new CubePosition(0, 0, 0),
            new CubePosition(-1, 0, 1), new CubePosition(0, 0, 1)),
            CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, -16, 0, 16, 0, 4).orElseThrow());
        var longSweep = CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 0, 48, 0, 0, 4).orElseThrow();
        assertEquals(List.of(new CubePosition(0, 0, 0), new CubePosition(0, 1, 0),
            new CubePosition(0, 2, 0), new CubePosition(0, 3, 0)), longSweep);
    }

    @Test void maximumCountIsCheckedBeforeEnumerationAndExactLimitCanSucceed() {
        var cubes = CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 65520, 0, 0, 0, 4096).orElseThrow();
        assertEquals(4096, cubes.size());
        assertEquals(new CubePosition(0, 0, 0), cubes.getFirst());
        assertEquals(new CubePosition(4095, 0, 0), cubes.getLast());
        assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 65520, 0, 0, 0, 4095).isEmpty());
        assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 65536, 0, 0, 0, 4096).isEmpty());
        assertTrue(CubeReadinessWindow.required(-1000000000, -1000000000, -1000000000,
            1000000000, 1000000000, 1000000000, 0, 0, 0, 0, 4096).isEmpty(), "Overflowing three-axis count must not allocate a list");
    }

    @Test void fullIntegerRangeIsCheckedAfterPaddingWithoutOverflowOrLostEpsilon() {
        double safeBottom = (double) Integer.MIN_VALUE + 2.5;
        var low = CubeReadinessWindow.required(safeBottom, 8, 8, safeBottom + 0.25, 9.8, 8.6, 0, 0, 0, 0, 1).orElseThrow();
        assertEquals(Integer.MIN_VALUE / 16, low.getFirst().x());
        double safeTop = (double) Integer.MAX_VALUE - 2.5;
        var high = CubeReadinessWindow.required(safeTop - 0.25, 8, 8, safeTop, 9.8, 8.6, 0, 0, 0, 0, 1).orElseThrow();
        assertEquals(Integer.MAX_VALUE / 16, high.getFirst().x());
        assertTrue(CubeReadinessWindow.required((double) Integer.MIN_VALUE + 2, 8, 8,
            (double) Integer.MIN_VALUE + 2.5, 9.8, 8.6, 0, 0, 0, 0, 1).isEmpty(),
            "Epsilon at an integer lower edge remains conservative even when double subtraction would round it away");
        assertTrue(CubeReadinessWindow.required(Integer.MIN_VALUE, 8, 8, (double) Integer.MIN_VALUE + 1, 9.8, 8.6, 0, 0, 0, 0, 1).isEmpty());
        assertTrue(CubeReadinessWindow.required((double) Integer.MAX_VALUE - 1, 8, 8, Integer.MAX_VALUE, 9.8, 8.6, 0, 0, 0, 0, 1).isEmpty());
        assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, Double.MAX_VALUE, 0, 0, 0, 4096).isEmpty());
        assertTrue(CubeReadinessWindow.required(Double.MAX_VALUE / 2, 8, 8, Double.MAX_VALUE, 9.8, 8.6,
            Double.MAX_VALUE, 0, 0, 0, 4096).isEmpty());
    }

    @Test void nonfiniteInvalidBodyAndNegativeStepAreEmptyButInvalidBudgetThrows() {
        for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertTrue(CubeReadinessWindow.required(invalid, 8, 8, 8.6, 9.8, 8.6, 0, 0, 0, 0, 1).isEmpty());
            assertTrue(CubeReadinessWindow.required(8, invalid, 8, 8.6, 9.8, 8.6, 0, 0, 0, 0, 1).isEmpty());
            assertTrue(CubeReadinessWindow.required(8, 8, invalid, 8.6, 9.8, 8.6, 0, 0, 0, 0, 1).isEmpty());
            assertTrue(CubeReadinessWindow.required(8, 8, 8, invalid, 9.8, 8.6, 0, 0, 0, 0, 1).isEmpty());
            assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, invalid, 8.6, 0, 0, 0, 0, 1).isEmpty());
            assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, invalid, 0, 0, 0, 0, 1).isEmpty());
            assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, invalid, 0, 0, 0, 1).isEmpty());
            assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 0, invalid, 0, 0, 1).isEmpty());
            assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 0, 0, invalid, 0, 1).isEmpty());
            assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 0, 0, 0, invalid, 1).isEmpty());
        }
        assertTrue(CubeReadinessWindow.required(8, 8, 8, 8, 9.8, 8.6, 0, 0, 0, 0, 1).isEmpty());
        assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 8, 8.6, 0, 0, 0, 0, 1).isEmpty());
        assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 7, 0, 0, 0, 0, 1).isEmpty());
        assertTrue(CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 0, 0, 0, -0.01, 1).isEmpty());
        for (int maximum : new int[]{0, -1, 4097, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> CubeReadinessWindow.required(8, 8, 8, 8.6, 9.8, 8.6, 0, 0, 0, 0, maximum));
        }
    }
}
