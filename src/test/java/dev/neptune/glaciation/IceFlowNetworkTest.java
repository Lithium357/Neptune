package dev.neptune.glaciation;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class IceFlowNetworkTest {
    private static final long BUDGET = 64 * 1048576L;

    @Test
    void accumulationFeedsAnAblationTongueBelowTheSnowline() {
        int[] elevation = {1000, 900, 800, 700, 600};
        int[] temperature = {-100, -50, 20, 80, 200};
        int[] rain = {1000, 1000, 1000, 1000, 1000};
        var ice = IceFlowNetwork.calculate(5, 1, 256, 48, elevation, temperature, rain, BUDGET);
        assertEquals(900, ice.source(0));
        assertEquals(400, ice.source(1));
        assertEquals(580, ice.flux(2));
        assertEquals(0, ice.source(2));
        assertTrue(ice.thickness(2) > 0);
        assertEquals(0, ice.thickness(3));
        assertEquals(1300, ice.metrics().snowfallMass());
        assertEquals(1300, ice.metrics().meltedMass());
        assertEquals(1, ice.metrics().ablationCells());
        elevation[0] = 0;
        assertEquals(1, ice.receiver(0));
    }

    @Test
    void marineCalvingAndClosedCirquesPreserveTheMassBudget() {
        var marine = IceFlowNetwork.calculate(3, 1, 256, 48,
            new int[]{1000, 500, 0}, new int[]{-100, -100, -100}, new int[]{1000, 1000, 1000}, BUDGET);
        assertEquals(1800, marine.metrics().calvedMass());
        assertEquals(0, marine.thickness(2));
        assertEquals(0, marine.flux(2));
        var cirque = IceFlowNetwork.calculate(3, 1, 256, 48,
            new int[]{1000, 900, 1000}, new int[]{-100, -100, -100}, new int[]{1000, 1000, 1000}, BUDGET);
        assertEquals(-1, cirque.receiver(1));
        assertEquals(2700, cirque.metrics().retainedMass());
        assertTrue(cirque.thickness(1) > cirque.thickness(0));
    }

    @Test
    void integerBudgetIsIndependentOfReadyNodeSchedulingAndNeverFlowsUphill() {
        int width = 17, height = 19, count = width * height;
        int[] elevation = new int[count], temperature = new int[count], rain = new int[count];
        for (int cell = 0; cell < count; cell++) {
            elevation[cell] = 1500 - cell / width * 40 + Math.abs(cell % width - 8) * 20;
            temperature[cell] = -150 + cell / width * 15;
            rain[cell] = 200 + cell % 11 * 80;
        }
        var ice = IceFlowNetwork.calculate(width, height, 256, 48, elevation, temperature, rain, BUDGET);
        Integer[] order = new Integer[count];
        for (int cell = 0; cell < count; cell++) { order[cell] = cell; }
        Arrays.sort(order, (a, b) -> Integer.compare(elevation[b], elevation[a]));
        long[] flux = new long[count];
        for (int cell : order) {
            flux[cell] = Math.max(0, flux[cell] + ice.source(cell) - Math.max(0, temperature[cell] + 10) * 24 - Math.max(0, 100 - rain[cell]));
            assertEquals(flux[cell], ice.flux(cell));
            int next = ice.receiver(cell);
            if (next >= 0) {
                assertTrue(elevation[next] < elevation[cell]);
                assertTrue(Math.abs(next % width - cell % width) <= 1 && Math.abs(next / width - cell / width) <= 1);
                flux[next] += flux[cell];
            }
        }
        assertEquals(ice.metrics().snowfallMass(), ice.metrics().meltedMass() + ice.metrics().calvedMass() + ice.metrics().retainedMass());
    }

    @Test
    void warmAndDryRegionsDoNotInventGlaciersAndBudgetsFailBeforeAllocation() {
        var warm = IceFlowNetwork.calculate(2, 1, 256, 48, new int[]{500, 300}, new int[]{100, 150}, new int[]{800, 800}, BUDGET);
        assertEquals(0, warm.metrics().icyCells());
        var dry = IceFlowNetwork.calculate(2, 1, 256, 48, new int[]{500, 300}, new int[]{-100, -150}, new int[]{20, 20}, BUDGET);
        assertEquals(0, dry.metrics().icyCells());
        assertThrows(IllegalArgumentException.class, () -> IceFlowNetwork.calculate(2, 1, 256, 48,
            new int[]{500, 300}, new int[]{-100, -150}, new int[]{800, 800}, 1048576));
    }
}
