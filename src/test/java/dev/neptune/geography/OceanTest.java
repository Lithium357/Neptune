package dev.neptune.geography;

import org.junit.jupiter.api.Test;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

class OceanTest {
    @Test
    void depthTargetsAndVolcanicBudgetsAreValidatedAndConfigurable() {
        assertThrows(IllegalArgumentException.class, () -> new OceanProfile(200, 350, 300, 100, 40, 20, 1950, 5, 1000));
        assertThrows(IllegalArgumentException.class, () -> new OceanProfile(200, 350, 300, 100, 40, 10, 3000, 5, 1000));
        var properties = new Properties();
        properties.setProperty("ocean.maximumDepth", "2000");
        properties.setProperty("ocean.hotspotChains", "3");
        var settings = GenerationSettings.fromProperties(properties, 5);
        assertEquals(2000, settings.ocean().maximumDepth());
        assertEquals(3, settings.ocean().hotspotChains());
        assertEquals(settings.ocean(), settings.withSeed(99).ocean());
    }

    @Test
    void volcanicChainsAgeAndTheirUnderwaterFoundationsHaveNoRadiusWalls() {
        var settings = GenerationSettings.defaults(1313165396);
        var plan = GeographicPlan.create(settings);
        int[] data = plan.packed();
        int start = GeographicPlan.HEADER + data[6] * 5 + data[7] * 5 + data[8] * 6;
        long youngPeaks = 0;
        int young = 0;
        long oldPeaks = 0;
        int old = 0;
        int[] first = new int[GeoField.COUNT];
        int[] second = new int[GeoField.COUNT];
        int lakes = 0;
        int[] kinds = new int[4];
        for (int volcano = 0; volcano < data[9]; volcano++) {
            int offset = start + volcano * OceanFeatureBuilder.VOLCANO_STRIDE;
            kinds[data[offset + 4]]++;
            if (data[offset + 4] == 1) {
                if (data[offset + 7] <= 1) {
                    young++;
                    youngPeaks += data[offset + 3];
                }
                if (data[offset + 7] >= 3) {
                    old++;
                    oldPeaks += data[offset + 3];
                }
            }
            for (int direction = 0; direction < 4; direction++) {
                int dx = direction == 0 ? 1 : direction == 1 ? -1 : 0;
                int dz = direction == 2 ? 1 : direction == 3 ? -1 : 0;
                int radius = data[offset + 2];
                plan.sample(data[offset] + dx * (radius - 1), data[offset + 1] + dz * (radius - 1), first, 0);
                plan.sample(data[offset] + dx * (radius + 1), data[offset + 1] + dz * (radius + 1), second, 0);
                assertTrue(Math.abs(first[0] - second[0]) <= 64, "Volcanic foundation joins surrounding seafloor continuously");
            }
            if (data[offset + 8] > settings.seaLevel()) {
                plan.sample(data[offset], data[offset + 1], first, 0);
                assertTrue(first[0] < data[offset + 8]);
                assertEquals(data[offset + 8], first[GeoField.WATER_LEVEL.ordinal()]);
                lakes++;
            }
        }
        assertTrue(kinds[1] > 0 && kinds[2] > 0 && kinds[3] > 0);
        assertTrue(young > 0 && old > 0 && youngPeaks / (double) young > oldPeaks / (double) old);
        assertTrue(lakes > 0, "Default seed includes actual positive-elevation caldera lake levels");
    }
}
