package dev.neptune.geography;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BoundaryCurveTest {
    @Test
    void inverseCoordinatesKeepVolcanicArcsOnTheSameCurvedTectonicFramework() {
        for (long seed : new long[]{1313165396, 0, -1, Long.MIN_VALUE + 57}) {
            int minimumZ = Integer.MAX_VALUE;
            int maximumZ = Integer.MIN_VALUE;
            for (int x = -100000; x <= 100000; x += 1000) {
                int z = -40000;
                int[] point = GeographicPlan.worldFromBoundarySpace(x, z, seed);
                int reconstructedX = point[0] + GeographicPlan.boundaryDisplacement(point[0], point[1], false, seed);
                int reconstructedZ = point[1] + GeographicPlan.boundaryDisplacement(point[0], point[1], true, seed);
                assertTrue(Math.abs(reconstructedX - x) <= 2);
                assertTrue(Math.abs(reconstructedZ - z) <= 2);
                minimumZ = Math.min(minimumZ, point[1]);
                maximumZ = Math.max(maximumZ, point[1]);
                assertTrue(Math.abs(point[0] - x) <= 2458 && Math.abs(point[1] - z) <= 2458);
            }
            assertTrue(maximumZ - minimumZ > 256, "Long arcs must exhibit actual curvature");
        }
    }
}
