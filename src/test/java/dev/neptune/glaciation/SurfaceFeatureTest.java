package dev.neptune.glaciation;

import dev.neptune.geography.FixedMath;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GridRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceFeatureTest {
    private static int[] columns(GridRequest grid, boolean ice) {
        int[] columns = new int[grid.width() * grid.height() * SurfaceRequest.STRIDE];
        for (int cell = 0; cell < grid.width() * grid.height(); cell++) {
            int at = cell * SurfaceRequest.STRIDE;
            columns[at] = 900; columns[at + 1] = ice ? 1000 : Integer.MIN_VALUE;
            columns[at + 2] = ice ? 500 : 0; columns[at + 3] = ice ? 1024 : 0;
            columns[at + 5] = 480; columns[at + 6] = 7;
            columns[at + SurfaceRequest.TEMPERATURE] = -100; columns[at + SurfaceRequest.RAIN] = 800;
            columns[at + SurfaceRequest.WATER] = Integer.MIN_VALUE;
        }
        return columns;
    }

    private static SurfaceSettings coverSettings(int open, int partial, int covered) {
        return new SurfaceSettings(open, partial, covered, 48, 2, 120, 12, 40, 700, 0);
    }

    @Test
    void provisionalCoverDistributionIsConfigurableAndFeatureBased() {
        int[] count = new int[4];
        for (int feature = 0; feature < 100000; feature++) { count[SurfaceReference.cover(FixedMath.hash(feature, 0, 433, -1), SurfaceSettings.defaults())]++; }
        assertEquals(0.8, count[SurfaceRequest.OPEN] / 100000.0, 0.01);
        assertEquals(0.15, count[SurfaceRequest.PARTIAL] / 100000.0, 0.01);
        assertEquals(0.05, count[SurfaceRequest.COVERED] / 100000.0, 0.01);
        var properties = new java.util.Properties(); SurfaceSettings.defaults().write(properties);
        assertEquals(SurfaceSettings.defaults(), SurfaceSettings.fromProperties(properties));
        assertThrows(IllegalArgumentException.class, () -> coverSettings(90, 15, 5));
    }

    @Test
    void transverseFracturesRemainConnectedAndBridgesUseDistinctPowderSnow() {
        var grid = new GridRequest(480, -256, 1, 1, 512);
        for (var settings : new SurfaceSettings[]{coverSettings(100, 0, 0), coverSettings(0, 100, 0), coverSettings(0, 0, 100)}) {
            var request = new SurfaceRequest(GenerationSettings.defaults(177), settings, grid, columns(grid, true), new int[0]);
            int[] result = SurfaceReference.calculate(request);
            int bridges = 0;
            for (int cell = 0; cell < 512; cell++) {
                int at = cell * SurfaceRequest.FIELDS;
                assertEquals(960, result[at + SurfaceRequest.CREVASSE_FLOOR]);
                assertEquals(1, result[at + SurfaceRequest.FRACTURE_KIND]);
                assertEquals(result[SurfaceRequest.FEATURE_ID], result[at + SurfaceRequest.FEATURE_ID]);
                if (result[at + SurfaceRequest.BRIDGE] != 0) {
                    bridges++; assertEquals(SurfaceRequest.POWDER_SNOW, result[at + SurfaceRequest.SNOW_KIND]);
                } else { assertEquals(SurfaceRequest.NONE, result[at + SurfaceRequest.SNOW_KIND]); }
            }
            if (settings.openPercent() == 100) { assertEquals(0, bridges); }
            else if (settings.coveredPercent() == 100) { assertEquals(512, bridges); }
            else { assertTrue(bridges > 0 && bridges < 512); }
        }
    }

    @Test
    void fastFlowAddsLongitudinalFracturesForSeracs() {
        var grid = new GridRequest(480, -24, 1, 1, 49);
        int[] input = columns(grid, true);
        for (int cell = 0; cell < 49; cell++) { input[cell * SurfaceRequest.STRIDE + 2] = 900; input[cell * SurfaceRequest.STRIDE + 5] = 500; }
        int[] curve = {-1000, 0, 0, 0, 1000, 0, 900, 900, 900, 1000, 1000, 1000, 128, 128, 128, 900, 900, 900, 2000, 1000, 0, 7, 0, 256};
        var request = new SurfaceRequest(GenerationSettings.defaults(177), coverSettings(100, 0, 0), grid, input, curve);
        int[] output = SurfaceReference.calculate(request);
        assertEquals(1, output[24 * SurfaceRequest.FIELDS + SurfaceRequest.ICEFALL]);
        assertEquals(2, output[24 * SurfaceRequest.FIELDS + SurfaceRequest.FRACTURE_KIND]);
        assertEquals(Integer.MIN_VALUE, output[12 * SurfaceRequest.FIELDS + SurfaceRequest.CREVASSE_FLOOR]);
    }

    @Test
    void snowShelterAndMorainesRespectTheSurfaceAndRidgeRules() {
        var grid = new GridRequest(-4096, -4096, 64, 100, 100);
        int[] input = columns(grid, false);
        for (int cell = 0; cell < 10000; cell++) { input[cell * SurfaceRequest.STRIDE + SurfaceRequest.SHELTER] = 1024; }
        var settings = coverSettings(80, 15, 5);
        int[] output = SurfaceReference.calculate(new SurfaceRequest(GenerationSettings.defaults(177), settings, grid, input, new int[0]));
        int deep = 0, regular = 0;
        for (int cell = 0; cell < 10000; cell++) {
            int kind = output[cell * SurfaceRequest.FIELDS + SurfaceRequest.SNOW_KIND];
            if (kind == SurfaceRequest.DEEP_SNOW) { deep++; }
            if (kind == SurfaceRequest.REGULAR_SNOW) { regular++; }
            assertNotEquals(SurfaceRequest.POWDER_SNOW, kind);
            input[cell * SurfaceRequest.STRIDE + SurfaceRequest.SHELTER] = 0;
        }
        assertTrue(deep > 0 && regular > deep);
        int[] ridge = SurfaceReference.calculate(new SurfaceRequest(GenerationSettings.defaults(177), SurfaceSettings.defaults(), grid, input, new int[0]));
        for (int cell = 0; cell < 10000; cell++) { assertEquals(SurfaceRequest.REGULAR_SNOW, ridge[cell * SurfaceRequest.FIELDS + SurfaceRequest.SNOW_KIND]); }
        var single = new GridRequest(0, 0, 1, 1, 1);
        int[] bank = columns(single, false); bank[SurfaceRequest.MORAINE] = 4;
        var moraine = SurfaceReference.calculate(new SurfaceRequest(GenerationSettings.defaults(177), settings, single, bank, new int[0]));
        assertEquals(904, moraine[SurfaceRequest.SURFACE]); assertEquals(4, moraine[SurfaceRequest.MORAINE_DEPTH]);
    }
}
