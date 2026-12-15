package dev.neptune.geography;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CubicMorphologyTest {
    @Test void deformedBoundaryPathsRemainOnTheActualClassifiedBoundary() {
        var plan = GeographicPlan.create(GenerationSettings.cubicDefaults(1313165396));
        int[] packed = plan.packed(), point = new int[GeoField.COUNT];
        int start = GeographicPlan.HEADER + packed[6] * 5 + packed[7] * 5, checked = 0;
        double maximumBend = 0;
        for (int edge = 0; edge < packed[8]; edge++) {
            int at = start + edge * 6;
            var first = GeographicPlan.worldFromBoundarySpace(packed[at], packed[at + 1], plan.settings().seed(), true);
            var last = GeographicPlan.worldFromBoundarySpace(packed[at + 2], packed[at + 3], plan.settings().seed(), true);
            double dx = last[0] - (double) first[0], dz = last[1] - (double) first[1], length = StrictMath.hypot(dx, dz);
            for (int step = 1; step < 32; step++) {
                int x = packed[at] + (int) ((packed[at + 2] - (long) packed[at]) * step / 32);
                int z = packed[at + 1] + (int) ((packed[at + 3] - (long) packed[at + 1]) * step / 32);
                var world = GeographicPlan.worldFromBoundarySpace(x, z, plan.settings().seed(), true);
                if (!plan.settings().contains(world[0], world[1])) { continue; }
                plan.sample(world[0], world[1], point, 0);
                assertTrue(point[GeoField.BOUNDARY_DISTANCE.ordinal()] <= 4, "Feature paths must use the classification deformation");
                checked++;
                if (length > 0) { maximumBend = Math.max(maximumBend, Math.abs((world[0] - first[0]) * dz - (world[1] - first[1]) * dx) / length); }
            }
        }
        assertTrue(checked > 100);
        assertTrue(maximumBend > 1000, "Paths bend visibly over continental distances");
    }

    @Test void largePlateDeformationAndContinentalShearsHaveExactSignedCoordinateInverses() {
        var random = new java.util.Random(1313165396);
        for (long seed : new long[]{1313165396, 177, -123456789012345L}) {
            int maximumOffset = 0;
            for (int index = 0; index < 2000; index++) {
                int x = random.nextInt(60000001) - 30000000, z = random.nextInt(60000001) - 30000000;
                var boundary = GeographicPlan.boundarySpace(x, z, seed, true);
                assertArrayEquals(new int[]{x, z}, GeographicPlan.worldFromBoundarySpace(boundary[0], boundary[1], seed, true));
                int sx = CubicMorphology.shapeX(x, z, seed), sz = CubicMorphology.shapeZ(sx, z, seed);
                assertArrayEquals(new int[]{x, z}, CubicMorphology.worldFromShape(sx, sz, seed));
                maximumOffset = Math.max(maximumOffset, Math.max(Math.abs(boundary[0] - x), Math.abs(boundary[1] - z)));
            }
            assertTrue(maximumOffset > 10000, "Boundary deformation is substantial at continental map scale");
        }
    }
}
