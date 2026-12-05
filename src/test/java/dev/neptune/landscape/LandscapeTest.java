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
}
