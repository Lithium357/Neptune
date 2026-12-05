package dev.neptune.climate;

import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ClimateTest {
    @Test
    void prevailingWindCreatesWindwardRainAndLeewardShadow() {
        int[] elevation = new int[128];
        for (int x = 32; x < 96; x++) {
            elevation[x] = 100 + Math.max(0, 20 - Math.abs(64 - x)) * 60;
        }
        var request = new ClimateRequest(elevation, 128, -16384, 62500, 256, 250000, 48, -1);
        int[] climate = ClimateReference.calculate(request);
        assertTrue(climate[60 * 2 + 1] > climate[76 * 2 + 1] + 100);
        assertTrue(climate[64 * 2] < climate[32 * 2]);
        assertArrayEquals(climate, ClimateReference.calculate(request));
        elevation[60] = 2031;
        assertArrayEquals(climate, ClimateReference.calculate(request));
    }

    @Test
    void latitudeCoolsPolesAndRowBatchingPreservesTransport() {
        int[] heights = new int[256];
        Arrays.fill(heights, 200);
        var whole = new ClimateRequest(heights, 128, -16000, 0, 256, 250000, 48, Long.MIN_VALUE);
        int[] all = ClimateReference.calculate(whole);
        for (int row = 0; row < 2; row++) {
            int[] part = ClimateReference.calculate(new ClimateRequest(Arrays.copyOfRange(heights, row * 128, (row + 1) * 128),
                128, -16000, row * 256, 256, 250000, 48, Long.MIN_VALUE));
            assertArrayEquals(Arrays.copyOfRange(all, row * 256, (row + 1) * 256), part);
        }
        int[] polar = ClimateReference.calculate(new ClimateRequest(heights, 128, -16000, 120000, 256, 250000, 48, Long.MIN_VALUE));
        assertTrue(all[0] > polar[0] + 300);
    }

    @Test
    void unsupportedClimateDispatchRetriesActualClimateOnCpu() {
        var request = new ClimateRequest(new int[]{0, 100, 500, 100}, 4, -100, -100, 64, 4096, 48, 22);
        boolean[] closed = {false};
        ComputeBackend unavailable = new ComputeBackend() {
            public String name() { return "climate unavailable"; }
            public dev.neptune.compute.ComputeResult hash(int[] data, int seed) { throw new UnsupportedOperationException(); }
            public void close() { closed[0] = true; }
        };
        try (var selected = ComputeSelection.open(ComputeOptions.defaults(), () -> unavailable, ignored -> { })) {
            assertArrayEquals(ClimateReference.calculate(request), selected.climate(request).values());
            assertTrue(closed[0]);
            assertEquals("CPU reference", selected.name());
        }
    }

    @Test
    void windRegimesBlendAcrossLatitudesWithoutAbruptRainfallBoundary() {
        int[] elevation = new int[128];
        for (int x = 24; x < 104; x++) { elevation[x] = 200 + Math.max(0, 15 - Math.abs(60 - x)) * 50; }
        for (int boundaryZ : new int[]{41625, 93750}) {
            int[] before = ClimateReference.calculate(new ClimateRequest(elevation, 128, -16384, boundaryZ - 128, 256, 250000, 48, 177));
            int[] after = ClimateReference.calculate(new ClimateRequest(elevation, 128, -16384, boundaryZ + 128, 256, 250000, 48, 177));
            for (int cell = 0; cell < 128; cell++) {
                assertTrue(Math.abs(before[cell * 2 + 1] - after[cell * 2 + 1]) < 20);
            }
        }
    }
}
