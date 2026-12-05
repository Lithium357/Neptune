package dev.neptune.hydrology;

import dev.neptune.erosion.ThermalErosion;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class DrainageTest {
    @Test
    void closedBasinFillsToSpillAndRoutesEveryDropWithoutCycles() {
        int width = 9;
        int[] heights = new int[81];
        Arrays.fill(heights, 20);
        for (int z = 2; z <= 6; z++) {
            for (int x = 2; x <= 6; x++) {
                heights[z * width + x] = 4;
            }
        }
        heights[4 * width] = 0;
        heights[4 * width + 1] = 12;
        int[] rain = new int[81];
        Arrays.fill(rain, 800);
        var network = DrainageNetwork.calculate(width, width, heights, rain, 0);
        assertEquals(12, network.spillHeight(4 * width + 4));
        long outlets = 0;
        boolean[] popped = new boolean[81];
        for (int step = 0; step < 81; step++) {
            int cell = network.orderedCell(step);
            assertFalse(popped[cell]);
            int parent = network.receiver(cell);
            if (parent >= 0) {
                assertTrue(popped[parent]);
                assertTrue(network.spillHeight(parent) <= network.spillHeight(cell));
                assertTrue(Math.abs(parent % width - cell % width) <= 1);
                assertTrue(Math.abs(parent / width - cell / width) <= 1);
            } else {
                outlets += network.accumulation(cell);
            }
            popped[cell] = true;
        }
        assertEquals(80 * 8, network.runoff());
        assertEquals(network.runoff(), outlets);
        var repeated = DrainageNetwork.calculate(width, width, heights, rain, 0);
        for (int cell = 0; cell < 81; cell++) {
            assertEquals(network.receiver(cell), repeated.receiver(cell));
            assertEquals(network.accumulation(cell), repeated.accumulation(cell));
        }
    }

    @Test
    void talusRelaxationConservesMaterialAndReducesIsolatedPeak() {
        int[] input = new int[81];
        Arrays.fill(input, 100);
        input[40] = 1000;
        int[] output = ThermalErosion.apply(input, 9, 9, 16, 16, 0);
        assertEquals(Arrays.stream(input).asLongStream().sum(), Arrays.stream(output).asLongStream().sum());
        assertTrue(output[40] < input[40]);
        assertTrue(output[39] > input[39]);
        assertEquals(1000, input[40]);
        assertArrayEquals(output, ThermalErosion.apply(input, 9, 9, 16, 16, 0));
    }

    @Test
    void downslopeRoutingUsesSlopeRatherThanFloodVisitOrder() {
        int[] height = new int[25];
        Arrays.fill(height, 200);
        for (int index = 0; index < height.length; index++) {
            if (index % 5 == 0 || index % 5 == 4 || index / 5 == 0 || index / 5 == 4) {
                height[index] = 0;
            }
        }
        height[12] = 100;
        height[7] = 90;
        height[6] = 87;
        int[] rain = new int[25];
        Arrays.fill(rain, 800);
        var network = DrainageNetwork.calculate(5, 5, height, rain, 0);
        assertEquals(7, network.receiver(12));
    }
}
