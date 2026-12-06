package dev.neptune.landscape;

import dev.neptune.compute.CpuBackend;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class LandscapeTest {
    @TempDir Path temporary;

    private static GeographicPlan smallPlan(long seed) {
        return GeographicPlan.create(new GenerationSettings(seed, 8192, 8192, -2032, 4064, 48,
            2, 12, 750, 64, 64, 64, 1024, 2, 64));
    }

    @Test
    void drySubtropicalClimateProducesDesertWithoutOverridingColdWetOrAlpineRegions() {
        assertEquals(LandscapeBiome.DESERT, LandscapeBiome.classify(150, 48, 180, 250, 50));
        assertEquals(LandscapeBiome.DESERT, LandscapeBiome.classify(150, 48, 121, 299, 50));
        assertEquals(LandscapeBiome.PLAINS, LandscapeBiome.classify(150, 48, 120, 250, 50));
        assertEquals(LandscapeBiome.FOREST, LandscapeBiome.classify(150, 48, 180, 1000, 50));
        assertEquals(LandscapeBiome.MEADOW, LandscapeBiome.classify(150, 48, 50, 250, 50));
        assertEquals(LandscapeBiome.ALPINE, LandscapeBiome.classify(1100, 48, 180, 250, 50));
    }

    @Test
    void persistedLandscapeReproducesEveryFieldAndExplorationOrder() throws Exception {
        var plan = smallPlan(1313165396);
        Path file = temporary.resolve("landscape.gz");
        try (var backend = new CpuBackend()) {
            var original = LandscapeStore.open(file, plan, 128, backend);
            var reloaded = LandscapeStore.open(file, plan, 128, backend);
            long totalRunoff = 0;
            for (int cell = 0; cell < original.width() * original.height(); cell++) {
                for (LandscapeField field : LandscapeField.values()) {
                    assertEquals(original.value(field, cell), reloaded.value(field, cell));
                }
                int parent = original.value(LandscapeField.RECEIVER, cell);
                if (parent >= 0) {
                    assertTrue(original.value(LandscapeField.CHANNEL_WATER, parent)
                        <= original.value(LandscapeField.CHANNEL_WATER, cell));
                } else {
                    totalRunoff += original.value(LandscapeField.ACCUMULATION, cell);
                }
            }
            assertEquals(original.metrics().runoff(), totalRunoff);
            var points = new LandscapeDataset.Sample[128];
            for (int index = 0; index < points.length; index++) {
                points[index] = original.sample(-4000 + index * 61, -2500 + index * 29);
            }
            for (int index = points.length - 1; index >= 0; index--) {
                assertEquals(points[index], reloaded.sample(-4000 + index * 61, -2500 + index * 29));
                assertTrue(points[index].elevation() >= -2032);
                assertTrue(points[index].elevation() < 2032);
                assertTrue(points[index].waterLevel() == Integer.MIN_VALUE || points[index].waterLevel() > points[index].elevation());
            }
            assertThrows(java.io.IOException.class, () -> LandscapeStore.open(file, smallPlan(12), 128, backend));
            assertThrows(java.io.IOException.class, () -> LandscapeStore.open(file, plan, 256, backend));
            byte[] saved = Files.readAllBytes(file);
            Files.write(file, Arrays.copyOf(saved, saved.length / 2));
            assertThrows(java.io.IOException.class, () -> LandscapeStore.open(file, plan, 128, backend));
        }
    }

    @Test
    void unbudgetedWorldScaleFineGridFailsBeforeAllocation() {
        var plan = GeographicPlan.create(GenerationSettings.defaults(17));
        try (var backend = new CpuBackend()) {
            assertThrows(IllegalArgumentException.class, () -> LandscapeDataset.generate(plan, 64, backend));
            assertThrows(IllegalArgumentException.class, () -> LandscapeDataset.generate(plan, 63, backend));
        }
    }

    @Test
    void dryLakeBankRetainsFillDatumWhenErosionSubmergesIt() {
        var plan = GeographicPlan.create(new GenerationSettings(17, 4096, 4096, -2032, 4064, 48,
            1, 4, 750, 64, 64, 64, 1024, 2, 64));
        int[][] fields = new int[LandscapeField.COUNT][9];
        Arrays.fill(fields[LandscapeField.BASE_ELEVATION.ordinal()], 300);
        Arrays.fill(fields[LandscapeField.SPILL_HEIGHT.ordinal()], 300);
        fields[LandscapeField.BASE_ELEVATION.ordinal()][4] = 100;
        fields[LandscapeField.SPILL_HEIGHT.ordinal()][4] = 200;
        var metrics = new LandscapeDataset.Metrics(0, 0, 0, 0, 0, 0, 360, 0, 0, 0, 1, 0);
        var landscape = new LandscapeDataset(plan, 2048, 3, 3, fields, metrics);
        int[] geography = new int[dev.neptune.geography.GeoField.COUNT];
        geography[0] = 205;
        geography[dev.neptune.geography.GeoField.WATER_LEVEL.ordinal()] = Integer.MIN_VALUE;
        var bank = landscape.sample(-1000, -1000, geography);
        assertEquals(Integer.MIN_VALUE, bank.waterLevel());
        assertEquals(200, bank.potentialWaterLevel());
        var submerged = bank.erodedBy(-10, 48, -2032, 2031);
        assertEquals(195, submerged.elevation());
        assertEquals(200, submerged.waterLevel());
        assertEquals(LandscapeBiome.RIVER, submerged.biome());
    }

    @Test
    void fineRefinementRespectsPrimaryAndDebugProfileBounds() {
        var peak = new LandscapeDataset.Sample(1990, Integer.MIN_VALUE, -20, 800, 0, 100, LandscapeBiome.SNOWY_PEAKS, Integer.MIN_VALUE);
        assertEquals(1998, peak.erodedBy(128, 48, -2032, 2031).elevation());
        assertEquals(495, peak.erodedBy(128, 48, -512, 511).elevation());
        var floor = new LandscapeDataset.Sample(-1990, 48, 100, 800, 0, 100, LandscapeBiome.DEEP_OCEAN, 48);
        assertEquals(-2000, floor.erodedBy(-128, 48, -2032, 2031).elevation());
        assertEquals(-480, floor.erodedBy(-128, 48, -512, 511).elevation());
    }
}
