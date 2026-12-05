package dev.neptune.glaciation;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SurfaceProbesTest {
    @Test
    void shelteredGentleValleysCanAccumulateDeepSnowWhileRidgesStayExposed() {
        int[] valley = new int[SurfaceRequest.STRIDE];
        SurfaceProbes.write(valley, 0, 1000, -100, 900, Integer.MIN_VALUE, 1000, 1000, 1001, 1001, 1016,
            false, 0, 17, -31, 177);
        assertTrue(valley[SurfaceRequest.SLOPE] <= 96);
        assertTrue(valley[SurfaceRequest.SHELTER] >= 768);
        int[] ridge = new int[SurfaceRequest.STRIDE];
        SurfaceProbes.write(ridge, 0, 1000, -100, 900, Integer.MIN_VALUE, 999, 999, 1000, 1000, 1016,
            false, 0, 17, -31, 177);
        assertEquals(0, ridge[SurfaceRequest.SHELTER]);
        assertEquals(0, ridge[SurfaceRequest.MORAINE]);
    }

    @Test
    void moraineRimsRequireAdjacentIceAndBridgeHeightIsTheOriginalIceSurface() {
        int[] bank = new int[SurfaceRequest.STRIDE];
        SurfaceProbes.write(bank, 0, 500, -20, 800, Integer.MIN_VALUE, 500, 500, 500, 500, 500,
            false, 1, -99, 73, 177);
        assertTrue(bank[SurfaceRequest.MORAINE] >= 2 && bank[SurfaceRequest.MORAINE] <= 5);
        var open = new SurfaceColumn(1000, 0, 0, 970, SurfaceRequest.OPEN, false, true, 0, 17, 1);
        var bridge = new SurfaceColumn(1000, SurfaceRequest.POWDER_SNOW, 1, 970, SurfaceRequest.COVERED, true, true, 0, 17, 1);
        assertEquals(970, open.highestSolid());
        assertEquals(1000, bridge.highestSolid());
        assertEquals(1002, new SurfaceColumn(1000, SurfaceRequest.DEEP_SNOW, 2, Integer.MIN_VALUE, 0, false, false, 0, 0, 0).highestSolid());
    }
}
