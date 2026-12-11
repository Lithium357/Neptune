package dev.neptune.lighting;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ReferenceSkyLightTest {
    @Test void openSkyRemainsFullBrightnessAtNegativeAndPositiveElevations() {
        for (int y : new int[]{-11000, -2032, 0, 9048}) {
            assertEquals(15, ReferenceSkyLight.sample(-7000, y, -4400, -12000, 12000, (x, at, z) -> 0, (x, z) -> -12000));
        }
    }
    @Test void lateralSkyReachesUnderFiniteRoofsWithNativeFalloff() {
        for (int radius : new int[]{1, 2, 4}) {
            ReferenceSkyLight.Opacity opacity = (x, y, z) -> y == 10 && Math.abs(x) <= radius && Math.abs(z) <= radius ? 15 : 0;
            ReferenceSkyLight.SkyCeiling ceiling = (x, z) -> Math.abs(x) <= radius && Math.abs(z) <= radius ? 11 : -32;
            assertEquals(15 - radius - 1, ReferenceSkyLight.sample(0, 9, 0, -32, 32, opacity, ceiling));
        }
    }
    @Test void opaqueRoofStopsLightWhileLeavesAttenuateIt() {
        assertEquals(0, ReferenceSkyLight.sample(0, 9, 0, -32, 32, (x, y, z) -> y == 10 ? 15 : 0, (x, z) -> 11));
        assertEquals(13, ReferenceSkyLight.sample(0, 9, 0, -32, 32, (x, y, z) -> y == 10 ? 1 : 0, (x, z) -> 11));
        assertEquals(12, ReferenceSkyLight.sample(0, 8, 0, -32, 32, (x, y, z) -> y == 10 ? 1 : 0, (x, z) -> 11));
    }
    @Test void topmostLeavesReceiveLightFromTheSkyOutsideTheBuildLimit() {
        assertEquals(13, ReferenceSkyLight.sample(0, 2030, 0, -2032, 2032, (x, y, z) -> {
            if (y >= 2032) { throw new AssertionError("Sky boundary must not read out-of-world blocks"); }
            return y == 2031 ? 1 : 0;
        }, (x, z) -> 2032));
    }
}
