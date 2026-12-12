package dev.neptune.cubic;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CubeAuthorityDomainTest {
    private static final CubePosition HIGH = CubePosition.fromBlock(0, 9048, 0);
    private static final CubePosition LOW = CubePosition.fromBlock(0, -10952, 0);

    @Test void separatedExtremeWindowsOwnNoIntermediateBodyOrCube() {
        var domain = new CubeAuthorityDomain(List.of(HIGH, LOW), 2);
        assertTrue(domain.contains(HIGH)); assertTrue(domain.contains(LOW));
        assertFalse(domain.contains(CubePosition.fromBlock(0, 48, 0)));
        assertTrue(domain.intersectsColumn(0, 0));
        assertFalse(domain.intersectsColumn(1, 0));
        assertTrue(domain.touches(1, 9048, 1, 2, 9050, 2, 0, 0, 0));
        assertTrue(domain.touches(1, -10952, 1, 2, -10950, 2, 0, 0, 0));
        assertFalse(domain.touches(1, 48, 1, 2, 50, 2, 0, 0, 0));
        assertFalse(domain.touches(1, 48, 1, 2, 50, 2, 0, 10, 0));
    }

    @Test void holesStayUnownedInAllThreeAxes() {
        var domain = new CubeAuthorityDomain(List.of(new CubePosition(-1, 0, 0), new CubePosition(1, 0, 0)), 2);
        assertFalse(domain.contains(new CubePosition(0, 0, 0)));
        assertFalse(domain.intersectsColumn(0, 0));
        assertFalse(domain.touches(1, 1, 1, 2, 2, 2, 0, 0, 0));
        assertTrue(domain.touches(1, 1, 1, 2, 2, 2, 15, 0, 0));
        assertTrue(domain.touches(1, 1, 1, 2, 2, 2, -2, 0, 0));
        assertFalse(domain.touches(1, 1, 17, 2, 2, 18, 15, 0, 0));
    }

    @Test void exclusiveFacesAndNegativeCubeCoordinatesAreExact() {
        var domain = new CubeAuthorityDomain(List.of(new CubePosition(-1, -1, -1)), 1);
        assertTrue(domain.touches(-16, -16, -16, 0, 0, 0, 0, 0, 0));
        assertFalse(domain.touches(0, -15, -15, 1, -14, -14, 0, 0, 0));
        assertFalse(domain.touches(-17, -15, -15, -16, -14, -14, 0, 0, 0));
        assertFalse(domain.touches(-15, 0, -15, -14, 1, -14, 0, 0, 0));
        assertFalse(domain.touches(-15, -15, 0, -14, -14, 1, 0, 0, 0));
        assertTrue(domain.touches(0, -15, -15, 1, -14, -14, -0.000001, 0, 0));
        assertFalse(domain.touches(16, -15, -15, 17, -14, -14, -16, 0, 0));
        assertTrue(domain.touches(16, -15, -15, 17, -14, -14, -16.000001, 0, 0));
    }

    @Test void integerExtremeCubeUpperFacesUseDoubleAdditionWithoutWrapping() {
        var upper = new CubePosition(Integer.MAX_VALUE / 16, Integer.MAX_VALUE / 16, Integer.MAX_VALUE / 16);
        var lower = new CubePosition(Integer.MIN_VALUE / 16, Integer.MIN_VALUE / 16, Integer.MIN_VALUE / 16);
        var domain = new CubeAuthorityDomain(List.of(upper, lower), 2);
        double max = (double) Integer.MAX_VALUE + 1;
        assertTrue(domain.touches(max - 1, max - 1, max - 1, max, max, max, 0, 0, 0));
        assertFalse(domain.touches(max, max - 1, max - 1, max + 1, max, max, 0, 0, 0));
        double min = Integer.MIN_VALUE;
        assertTrue(domain.touches(min, min, min, min + 1, min + 1, min + 1, 0, 0, 0));
    }

    @Test void sweptUnionIncludesBothMovementDirectionsAndConservativeDiagonalEnvelope() {
        var domain = new CubeAuthorityDomain(List.of(new CubePosition(0, 0, 0)), 1);
        assertTrue(domain.touches(-3, 1, 1, -2, 2, 2, 4, 0, 0));
        assertTrue(domain.touches(17, 1, 1, 18, 2, 2, -4, 0, 0));
        assertTrue(domain.touches(1, -3, 1, 2, -2, 2, 0, 4, 0));
        assertTrue(domain.touches(1, 1, 17, 2, 2, 18, 0, 0, -4));
        assertTrue(domain.touches(-20, 1, -20, -19, 2, -19, 40, 0, 40));
    }

    @Test void invalidBodyOrMovementConservativelyRequiresReadinessValidation() {
        var domain = new CubeAuthorityDomain(List.of(HIGH), 1);
        for (double invalid : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertTrue(domain.touches(invalid, 0, 0, 1, 1, 1, 0, 0, 0));
            assertTrue(domain.touches(0, 0, 0, 1, 1, 1, 0, invalid, 0));
        }
        assertTrue(domain.touches(0, 0, 0, 0, 1, 1, 0, 0, 0));
        assertTrue(domain.touches(0, 1, 0, 1, 0, 1, 0, 0, 0));
        assertTrue(domain.touches(Double.MAX_VALUE / 2, 0, 0, Double.MAX_VALUE, 1, 1, Double.MAX_VALUE, 0, 0));
    }

    @Test void immutableSnapshotCollapsesDuplicatesAndAllowsEmptyOwnership() {
        var input = new ArrayList<>(List.of(HIGH, HIGH, LOW));
        var domain = new CubeAuthorityDomain(input, 3);
        input.clear();
        assertEquals(Set.of(HIGH, LOW), domain.positions());
        assertThrows(UnsupportedOperationException.class, () -> domain.positions().clear());
        var empty = new CubeAuthorityDomain(List.of(), 1);
        assertTrue(empty.positions().isEmpty());
        assertFalse(empty.intersectsColumn(0, 0));
        assertFalse(empty.touches(0, 0, 0, 1, 1, 1, 0, 0, 0));
    }

    @Test void invalidCapacityAndNullsRejectAndOversizedInputIsNotEnumerated() {
        assertThrows(IllegalArgumentException.class, () -> new CubeAuthorityDomain(List.of(), 0));
        assertThrows(IllegalArgumentException.class, () -> new CubeAuthorityDomain(List.of(), 65537));
        assertThrows(NullPointerException.class, () -> new CubeAuthorityDomain(null, 1));
        assertThrows(NullPointerException.class, () -> new CubeAuthorityDomain(Arrays.asList(HIGH, null), 2));
        assertThrows(NullPointerException.class, () -> new CubeAuthorityDomain(List.of(HIGH), 1).contains(null));
        var oversized = new java.util.AbstractCollection<CubePosition>() {
            @Override public int size() { return 65537; }
            @Override public java.util.Iterator<CubePosition> iterator() { throw new AssertionError("Must reject before enumeration"); }
        };
        assertThrows(IllegalArgumentException.class, () -> new CubeAuthorityDomain(oversized, 65536));
        assertThrows(IllegalArgumentException.class, () -> new CubeAuthorityDomain(List.of(HIGH, HIGH), 1));
        var maximum = new ArrayList<CubePosition>(65536);
        for (int x = 0; x < 65536; x++) { maximum.add(new CubePosition(x, 0, 0)); }
        assertEquals(65536, new CubeAuthorityDomain(maximum, 65536).positions().size());
    }
}
