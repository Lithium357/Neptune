package dev.neptune.glaciation;

import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeResult;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GridRequest;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class GlacialTerrainTest {
    static int[] straight() {
        return new int[]{-256, 0, 0, 0, 256, 0, 900, 900, 900, 1020, 1020, 1020, 64, 64, 64,
            500, 500, 500, 768, 512, 256, 7, 100, 128};
    }

    @Test
    void aValleyHasAParabolicBedAndAnIceBodyWithNormalFlow() {
        int[] ground = new int[129]; Arrays.fill(ground, 1000);
        var request = new GlacialRequest(GenerationSettings.defaults(177), new GridRequest(0, 0, 1, 1, 129), ground, straight());
        int[] result = GlacialReference.calculate(request);
        assertEquals(900, result[GlacialRequest.BED]);
        assertEquals(1020, result[GlacialRequest.ICE_SURFACE]);
        assertEquals(1024, result[GlacialRequest.FLOW_X]);
        assertEquals(0, result[GlacialRequest.FLOW_Z]);
        assertEquals(906, result[32 * 8 + GlacialRequest.BED]);
        assertEquals(990, result[32 * 8 + GlacialRequest.ICE_SURFACE]);
        assertEquals(1000, result[128 * 8]);
        assertEquals(Integer.MIN_VALUE, result[128 * 8 + GlacialRequest.ICE_SURFACE]);
        ground[0] = 1900;
        request.terrain()[0] = 1800;
        request.curves()[0] = 999;
        assertArrayEquals(result, GlacialReference.calculate(request));
    }

    @Test
    void roundedPathsHaveDiagonalFlowAndBatchBoundariesMatchEveryField() {
        int[] curve = straight();
        curve[0] = -128; curve[2] = 0; curve[4] = 0; curve[5] = 128;
        int[] ground = new int[33 * 33]; Arrays.fill(ground, 1000);
        var request = new GlacialRequest(GenerationSettings.defaults(-1), new GridRequest(-64, 0, 4, 33, 33), ground, curve);
        int[] expected = GlacialReference.calculate(request);
        int center = (8 * 33 + 8) * 8;
        assertTrue(expected[center + GlacialRequest.FLOW_X] > 600);
        assertTrue(expected[center + GlacialRequest.FLOW_Z] > 600);
        for (int row = 32; row >= 0; row--) {
            int[] rowGround = new int[33]; Arrays.fill(rowGround, 1000);
            var rowRequest = new GlacialRequest(request.settings(), new GridRequest(-64, row * 4, 4, 33, 1), rowGround, curve);
            assertArrayEquals(Arrays.copyOfRange(expected, row * 33 * 8, (row + 1) * 33 * 8), GlacialReference.calculate(rowRequest));
        }
    }

    @Test
    void emptyRegionsAreUnchangedAndInputsRespectBudgetsAndBounds() {
        var settings = GenerationSettings.defaults(177);
        var empty = new GlacialRequest(settings, new GridRequest(-1, -1, 1, 1, 1), new int[]{-2000}, new int[0]);
        assertArrayEquals(new int[]{-2000, Integer.MIN_VALUE, 0, 0, 0, 0, -1, 0}, GlacialReference.calculate(empty));
        int[] bad = straight(); bad[4] = 30000000;
        assertThrows(IllegalArgumentException.class, () -> new GlacialRequest(settings, empty.grid(), new int[]{1000}, bad));
        assertThrows(IllegalArgumentException.class, () -> new GlacialRequest(settings, new GridRequest(0, 0, 1, 257, 256), new int[257 * 256], new int[0]));
        int[] high = straight(); high[9] = 2031; high[10] = 2031; high[11] = 2031;
        int[] top = GlacialReference.calculate(new GlacialRequest(settings, empty.grid(), new int[]{2000}, high));
        assertTrue(top[GlacialRequest.ICE_SURFACE] <= 2015);
        assertTrue(top[GlacialRequest.BED] >= 2000 - 256);
        var cover = new GlacialRequest(settings, empty.grid(), new int[]{1000}, new int[0], new int[]{12, 40, 500, 7});
        assertArrayEquals(new int[]{988, 1028, 0, 0, 0, 0, 7, 500}, GlacialReference.calculate(cover));
    }

    @Test
    void unsupportedGlacierKernelsRetryTheActualOperationOnCpu() {
        var request = new GlacialRequest(GenerationSettings.defaults(177), new GridRequest(0, 0, 1, 1, 1), new int[]{1000}, straight());
        boolean[] closed = {false};
        ComputeBackend unsupported = new ComputeBackend() {
            public String name() { return "GPU without glaciers"; }
            public ComputeResult hash(int[] values, int seed) { throw new AssertionError("Wrong fallback"); }
            public void close() { closed[0] = true; }
        };
        try (var backend = ComputeSelection.open(ComputeOptions.defaults(), () -> unsupported, ignored -> { })) {
            assertArrayEquals(GlacialReference.calculate(request), backend.glacial(request).values());
            assertTrue(closed[0]);
        }
    }
}
