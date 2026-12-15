package dev.neptune.erosion;

import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeResult;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ErosionTest {
    @Test void expandedAdmissionRetainsLegacyBoundsAndConservesWideRangeSediment() {
        int[] heights = {9048, 9000, -10952, -10900}, water = {Integer.MIN_VALUE, Integer.MIN_VALUE, 48, 48};
        assertThrows(IllegalArgumentException.class, () -> new ErosionRequest(heights, water, 2, 2, 16, 8, 48));
        var request = new ErosionRequest(heights, water, 2, 2, 16, 8, 48, -12288, 12287);
        int[] result = ThermalErosion.apply(request);
        assertEquals(java.util.Arrays.stream(heights).asLongStream().sum(), java.util.Arrays.stream(result).asLongStream().sum());
        assertTrue(result[0] < heights[0]); assertTrue(result[2] > heights[2]);
        assertThrows(IllegalArgumentException.class, () -> new ErosionRequest(new int[]{12288, 0, 0, 0}, water, 2, 2, 16, 8, 48, -12288, 12287));
    }
    @Test
    void shoreProtectionAndWetBedsPreserveWaterContainmentAndMass() {
        int[] height = new int[81];
        int[] water = new int[81];
        Arrays.fill(height, 200);
        Arrays.fill(water, Integer.MIN_VALUE);
        height[40] = 50;
        water[40] = 180;
        var request = new ErosionRequest(height, water, 9, 9, 16, 16, 48);
        int[] result = ThermalErosion.apply(request);
        assertEquals(Arrays.stream(height).asLongStream().sum(), Arrays.stream(result).asLongStream().sum());
        for (int z = 3; z <= 5; z++) {
            for (int x = 3; x <= 5; x++) {
                if (x != 4 || z != 4) { assertTrue(result[z * 9 + x] >= 180); }
            }
        }
        assertTrue(result[40] >= 50);
        height[40] = 4000;
        water[40] = -4000;
        assertArrayEquals(result, ThermalErosion.apply(request));
        assertArrayEquals(request.elevations(), ThermalErosion.apply(new ErosionRequest(request.elevations(), request.waterLevels(), 9, 9, 16, 0, 48)));
    }

    @Test
    void thermalFallbackRetriesErosionRatherThanAnotherComputeOperation() {
        int[] height = {100, 200, 1000, 100};
        int[] water = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        var request = new ErosionRequest(height, water, 2, 2, 16, 8, 48);
        boolean[] closed = {false};
        ComputeBackend unsupported = new ComputeBackend() {
            public String name() { return "GPU without thermal support"; }
            public ComputeResult hash(int[] values, int seed) { throw new AssertionError("Wrong operation"); }
            public void close() { closed[0] = true; }
        };
        try (var backend = ComputeSelection.open(ComputeOptions.defaults(), () -> unsupported, ignored -> { })) {
            assertArrayEquals(ThermalErosion.apply(request), backend.thermal(request).values());
            assertTrue(closed[0]);
            assertEquals("CPU reference", backend.name());
        }
    }
}
