package dev.neptune.geography;

import dev.neptune.compute.CpuBackend;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class GeographyTest {
    @Test
    void amendedSeaLevelDoesNotShiftTheZeroCenteredVerticalSpan() {
        var settings = GenerationSettings.defaults(177);
        assertEquals(48, settings.seaLevel());
        assertEquals(-2032, settings.minY());
        assertEquals(2031, settings.maximumY());
        assertEquals(4064, settings.maximumY() - settings.minY() + 1);
        assertEquals(-settings.height() / 2, settings.minY());
        assertEquals(settings.height() / 2, settings.maximumY() + 1);
    }

    @Test
    void integerSquareRootHandlesPackingAndLargeDistanceBoundaries() {
        for (long value : new long[]{0, 1, 2, 3, 4, 15, 16, 17, 9_000_000_000_000_000L, Long.MAX_VALUE}) {
            long root = FixedMath.squareRoot(value);
            assertTrue(root <= value / Math.max(1, root));
            assertTrue(root == 3037000499L || (root + 1) > value / (root + 1));
        }
    }

    @Test
    void globalPlanIsStableIndependentOfSamplingOrderAndExternalMutation() {
        var settings = GenerationSettings.defaults(-123456789012345L);
        var first = GeographicPlan.create(settings);
        var second = GeographicPlan.create(settings);
        assertArrayEquals(first.packed(), second.packed());
        int[] external = first.packed();
        external[0]++;
        assertArrayEquals(first.packed(), second.packed());
        try (var cpu = new CpuBackend()) {
            var request = new GridRequest(-32, -16, 16, 8, 8);
            int[] ordered = cpu.geography(first, request).values();
            int[] single = new int[GeoField.COUNT];
            for (int index = 63; index >= 0; index--) {
                first.sample(-32 + (index % 8) * 16, -16 + (index / 8) * 16, single, 0);
                assertArrayEquals(Arrays.copyOfRange(ordered, index * GeoField.COUNT, (index + 1) * GeoField.COUNT), single);
            }
        }
    }

    @Test
    void calibratedOceanCoverageAndHeightBoundsMatchDefaultGeography() {
        var settings = GenerationSettings.defaults(1313165396L);
        var plan = GeographicPlan.create(settings);
        int water = 0;
        int count = 0;
        int[] point = new int[GeoField.COUNT];
        for (int z = -124687; z < 125000; z += 625) {
            for (int x = -124687; x < 125000; x += 625) {
                plan.sample(x, z, point, 0);
                if (point[0] <= settings.seaLevel()) {
                    water++;
                }
                assertTrue(point[0] >= settings.minY() + 32 && point[0] <= Math.min(settings.maximumY() - 16, settings.seaLevel() + 1950));
                assertTrue(point[2] >= 0 && point[2] < settings.plates());
                count++;
            }
        }
        assertEquals(0.75, water / (double) count, 0.015);
    }

    @Test
    void invalidBudgetsWorldProfilesAndRequestsFailExplicitly() {
        assertThrows(IllegalArgumentException.class, () -> new GridRequest(0, 0, 1, 1000000, 2));
        assertThrows(IllegalArgumentException.class, () -> new GridRequest(31000001, 0, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new GenerationSettings(0, 250000, 250000, -2032, 4064, 0,
            5, 24, 750, 128, 1024, 1024, 512, 6, 1024));
    }

    @Test
    void steepContinentalShoreDoesNotQuantizeIntoRepeatedTwentyBlockSteps() {
        var plan = GeographicPlan.create(GenerationSettings.defaults(1313165396));
        int[] point = new int[GeoField.COUNT];
        plan.sample(19480, -95048, point, 0);
        int previous = point[0];
        for (int x = 19481; x <= 19700; x++) {
            plan.sample(x, -95048, point, 0);
            assertTrue(Math.abs(point[0] - previous) <= 8, "Coastal quantization at x=" + x);
            previous = point[0];
        }
        for (int x : new int[]{-31000000, 31000000}) {
            plan.sample(x, x, point, 0);
            assertTrue(point[0] >= -2000 && point[0] <= 1998);
        }
    }
}
