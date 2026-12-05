package dev.neptune.hydrology;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverGeometryTest {
    @Test
    void roundedJunctionsShareOutgoingPositionAndWaterWithoutUphillFlow() {
        for (int upstream : new int[]{200, 170, 130}) {
            int previous = upstream;
            for (int fraction = 0; fraction <= 65536; fraction += 256) {
                int water = RiverGeometry.coordinate(upstream, 120, 100, fraction);
                assertTrue(water <= previous);
                previous = water;
            }
            assertEquals(100, RiverGeometry.coordinate(upstream, 120, 100, 65536));
        }
        var corner = RiverGeometry.project(128, 128, 0, 128, 128, 128, 128, 256, 256);
        assertNotNull(corner);
        assertTrue(corner.distance() > 10, "Rounded path must depart from the original right-angle corner");
        assertEquals(0, RiverGeometry.project(128, 256, 0, 128, 128, 128, 128, 256, 256).distance());
        assertNull(RiverGeometry.project(5000, 5000, 0, 128, 128, 128, 128, 256, 64));
    }
}
