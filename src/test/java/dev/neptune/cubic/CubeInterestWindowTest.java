package dev.neptune.cubic;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CubeInterestWindowTest {
    private static final CubeWorldDefinition WORLD = CubeWorldDefinition.proposedPrimary(47, "cube-interest-test-v1");

    @Test void negativeBlockCentersUseFloorCoordinatesAndReturnTheExactHorizontalBox() {
        var center = CubePosition.fromBlock(-17, -1, -16);
        assertEquals(new CubePosition(-2, -1, -1), center);
        var cubes = CubeInterestWindow.around(WORLD, center, 1, 0, 9);
        assertEquals(9, cubes.size());
        assertEquals(center, cubes.getFirst());
        var expected = new HashSet<CubePosition>();
        for (int z = -2; z <= 0; z++) {
            for (int x = -3; x <= -1; x++) { expected.add(new CubePosition(x, -1, z)); }
        }
        assertEquals(expected, new HashSet<>(cubes));
    }

    @Test void horizontalAndVerticalDistancesAreIndependentAndZeroRadiusStillIncludesCenter() {
        var center = new CubePosition(0, 0, 0);
        var vertical = CubeInterestWindow.around(WORLD, center, 0, 2, 5);
        assertEquals(List.of(center, new CubePosition(0, -1, 0), new CubePosition(0, 1, 0),
            new CubePosition(0, -2, 0), new CubePosition(0, 2, 0)), vertical);
        var horizontal = CubeInterestWindow.around(WORLD, center, 2, 0, 25);
        assertEquals(25, horizontal.size());
        assertTrue(horizontal.stream().allMatch(position -> position.y() == 0));
        assertTrue(horizontal.contains(new CubePosition(-2, 0, 2)));
        assertTrue(horizontal.contains(new CubePosition(2, 0, -2)));
        assertEquals(List.of(center), CubeInterestWindow.around(WORLD, center, 0, 0, 1));
        assertEquals(75, CubeInterestWindow.around(WORLD, center, 2, 1, 75).size());
    }

    @Test void oddFiniteHorizontalBoundsIncludeIntersectingPartialEdgeCubesOnly() {
        var definition = new CubeWorldDefinition(47, 17, 33, -16, 32, 0, "odd-edges-v1");
        var center = new CubePosition(-1, -1, -1);
        var cubes = CubeInterestWindow.around(definition, center, 1024, 1024, 12);
        var expected = new HashSet<CubePosition>();
        for (int y = -1; y <= 0; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 0; x++) { expected.add(new CubePosition(x, y, z)); }
            }
        }
        assertEquals(expected, new HashSet<>(cubes));
        assertEquals(12, cubes.size());
        assertTrue(cubes.stream().allMatch(definition::contains));
        assertTrue(cubes.contains(new CubePosition(-1, 0, 1)), "Positive Z partial edge is included");
        assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(definition, center, 1024, 1024, 11));
        assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(definition, new CubePosition(1, 0, 0), 0, 0, 1));
    }

    @Test void exactVerticalExtremesClipAtCompleteFirstAndLastCubeWithoutAliases() {
        var high = CubePosition.fromBlock(7, WORLD.maxYInclusive(), 11);
        var low = CubePosition.fromBlock(7, WORLD.minimumY(), 11);
        var highCubes = CubeInterestWindow.around(WORLD, high, 0, 1, 2);
        var lowCubes = CubeInterestWindow.around(WORLD, low, 0, 1, 2);
        assertEquals(List.of(high, new CubePosition(high.x(), high.y() - 1, high.z())), highCubes);
        assertEquals(List.of(low, new CubePosition(low.x(), low.y() + 1, low.z())), lowCubes);
        assertNotEquals(high.y(), low.y());
        assertEquals(WORLD.minimumY(), low.minBlockY());
        assertEquals(WORLD.maxYInclusive(), high.minBlockY() + 15);
        assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(WORLD,
            new CubePosition(high.x(), high.y() + 1, high.z()), 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(WORLD,
            new CubePosition(low.x(), low.y() - 1, low.z()), 0, 0, 1));
    }

    @Test void nearFirstOrderingUsesSquaredThreeDimensionalDistanceThenYZX() {
        var center = new CubePosition(0, 0, 0);
        var cubes = CubeInterestWindow.around(WORLD, center, 1, 1, 27);
        assertEquals(List.of(center, new CubePosition(0, -1, 0), new CubePosition(0, 0, -1),
            new CubePosition(-1, 0, 0), new CubePosition(1, 0, 0), new CubePosition(0, 0, 1),
            new CubePosition(0, 1, 0)), cubes.subList(0, 7));
        for (int index = 1; index < cubes.size(); index++) {
            var previous = cubes.get(index - 1);
            var current = cubes.get(index);
            long previousDistance = squaredDistance(previous, center), currentDistance = squaredDistance(current, center);
            assertTrue(previousDistance <= currentDistance);
            if (previousDistance == currentDistance) {
                assertTrue(previous.y() < current.y() || previous.y() == current.y() &&
                    (previous.z() < current.z() || previous.z() == current.z() && previous.x() < current.x()));
            }
        }
        assertEquals(cubes, CubeInterestWindow.around(WORLD, center, 1, 1, 27));
        assertThrows(UnsupportedOperationException.class, () -> cubes.add(center));
        assertEquals(cubes.size(), new HashSet<>(cubes).size());
    }

    @Test void largeUnclippedBoxesRejectAgainstBudgetWhileTinyWorldsClipBeforeCounting() {
        assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(WORLD, new CubePosition(0, 0, 0), 1024, 1024, 65536));
        assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(WORLD, new CubePosition(0, 0, 0), 1, 1, 26));
        var tiny = new CubeWorldDefinition(1, 16, 16, 0, 16, 0, "tiny-interest-v1");
        var clipped = CubeInterestWindow.around(tiny, new CubePosition(0, 0, 0), 1024, 1024, 4);
        assertEquals(4, clipped.size(), "A centered16-block finite X/Z range intersects two cubes per axis");
        assertTrue(clipped.stream().allMatch(tiny::contains));
    }

    @Test void worldHeightNearIntegerExtremesUsesSafeCubeArithmetic() {
        var bottom = new CubeWorldDefinition(1, 16, 16, Integer.MIN_VALUE, 16, Integer.MIN_VALUE, "integer-bottom-v1");
        var bottomCenter = CubePosition.fromBlock(0, Integer.MIN_VALUE, 0);
        assertEquals(4, CubeInterestWindow.around(bottom, bottomCenter, 1024, 1024, 4).size());
        var top = new CubeWorldDefinition(1, 16, 16, Integer.MAX_VALUE - 15, 16, Integer.MAX_VALUE, "integer-top-v1");
        var topCenter = CubePosition.fromBlock(0, Integer.MAX_VALUE, 0);
        assertEquals(4, CubeInterestWindow.around(top, topCenter, 1024, 1024, 4).size());
    }

    @Test void invalidArgumentsRejectBeforeWindowAllocation() {
        var center = new CubePosition(0, 0, 0);
        assertThrows(NullPointerException.class, () -> CubeInterestWindow.around(null, center, 0, 0, 1));
        assertThrows(NullPointerException.class, () -> CubeInterestWindow.around(WORLD, null, 0, 0, 1));
        for (int radius : new int[]{-1, 1025, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(WORLD, center, radius, 0, 1));
            assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(WORLD, center, 0, radius, 1));
        }
        for (int count : new int[]{0, -1, 65537, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(WORLD, center, 0, 0, count));
        }
        assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.around(WORLD, new CubePosition(20000, 0, 0), 0, 0, 1));
    }

    private static long squaredDistance(CubePosition position, CubePosition center) {
        long x = (long) position.x() - center.x(), y = (long) position.y() - center.y(), z = (long) position.z() - center.z();
        return x * x + y * y + z * z;
    }

    @Test void meshSupportContainsEveryFiniteNeighborWithoutShrinkingTheDrawingWindow() {
        var center = new CubePosition(-2, 3, -4);
        var drawing = CubeInterestWindow.around(WORLD, center, 4, 2, 405);
        var support = new HashSet<>(CubeInterestWindow.withMeshHalo(WORLD, center, 4, 2, 847));
        assertEquals(847, support.size());
        for (var cube : drawing) {
            assertTrue(support.containsAll(CubeInterestWindow.around(WORLD, cube, 1, 1, 27)));
        }
        assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.withMeshHalo(WORLD, center, 4, 2, 846));
        assertThrows(IllegalArgumentException.class, () -> CubeInterestWindow.withMeshHalo(WORLD, center, 1025, 2, 65536));
    }

    @Test void meshSupportClipsOnlyAtActualFiniteEdgesIncludingExtremeSignedY() {
        for (var definition : List.of(new CubeWorldDefinition(1, 17, 33, Integer.MIN_VALUE, 32, Integer.MIN_VALUE, "halo-bottom"),
            new CubeWorldDefinition(1, 17, 33, Integer.MAX_VALUE - 31, 32, Integer.MAX_VALUE, "halo-top"))) {
            var center = CubePosition.fromBlock(-8, definition.minimumY(), -16);
            var support = new HashSet<>(CubeInterestWindow.withMeshHalo(definition, center, 1024, 1024, 12));
            assertEquals(12, support.size());
            assertTrue(support.stream().allMatch(definition::contains));
            for (var cube : CubeInterestWindow.around(definition, center, 1024, 1024, 12)) {
                assertTrue(support.containsAll(CubeInterestWindow.around(definition, cube, 1, 1, 27)));
            }
        }
    }
}
