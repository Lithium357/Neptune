package dev.neptune.glaciation;

import dev.neptune.compute.CpuBackend;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import dev.neptune.landscape.LandscapeDataset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class GlacialStoreTest {
    @TempDir Path temporary;

    private LandscapeDataset landscape(long seed) throws Exception {
        var properties = new Properties();
        properties.setProperty("world.width", "4096"); properties.setProperty("world.length", "4096");
        try (var cpu = new CpuBackend()) {
            return LandscapeDataset.generate(GeographicPlan.create(GenerationSettings.fromProperties(properties, seed)), 256, cpu);
        }
    }

    @Test
    void immutableGeometrySurvivesReloadAndMonotonicHeadsMatchTheGraph() throws Exception {
        var landscape = landscape(177);
        var file = temporary.resolve("ice.npi.gz");
        var original = GlacialStore.open(file, landscape);
        var reloaded = GlacialStore.open(file, landscape);
        for (int cell = 0; cell < landscape.width() * landscape.height(); cell++) {
            for (int field = 0; field < GlacialDataset.FIELDS; field++) { assertEquals(original.value(field, cell), reloaded.value(field, cell)); }
            int next = original.value(GlacialDataset.RECEIVER, cell);
            if (next >= 0 && original.value(GlacialDataset.WIDTH, cell) > 0) {
                assertTrue(original.value(GlacialDataset.HEAD, cell) >= original.value(GlacialDataset.HEAD, next));
                assertEquals(original.value(GlacialDataset.OUTLET, cell), original.value(GlacialDataset.OUTLET, next));
            }
        }
        assertArrayEquals(original.curves(new GridRequest(-1024, -1024, 16, 65, 65)),
            reloaded.curves(new GridRequest(-1024, -1024, 16, 65, 65)));
        assertThrows(java.io.IOException.class, () -> GlacialStore.open(file, landscape(178)));
    }

    @Test
    void truncatedSnapshotsFailInsteadOfRegenerating() throws Exception {
        var landscape = landscape(-1);
        var file = temporary.resolve("ice.npi.gz");
        GlacialStore.open(file, landscape);
        byte[] bytes = Files.readAllBytes(file);
        Files.write(file, java.util.Arrays.copyOf(bytes, bytes.length - 8));
        assertThrows(java.io.IOException.class, () -> GlacialStore.open(file, landscape));
        assertEquals(bytes.length - 8, Files.size(file));
    }

    @Test
    void validCompressionDoesNotHideInvalidGeometryOrVersions() throws Exception {
        var landscape = landscape(0);
        var file = temporary.resolve("ice.npi.gz");
        GlacialStore.open(file, landscape);
        byte[] original;
        try (var input = new java.util.zip.GZIPInputStream(Files.newInputStream(file))) { original = input.readAllBytes(); }
        byte[] corrupt = original.clone();
        int count = landscape.width() * landscape.height();
        int payload = corrupt.length - GlacialDataset.FIELDS * count * 4;
        java.nio.ByteBuffer.wrap(corrupt).putInt(payload + GlacialDataset.WIDTH * count * 4, 999);
        try (var output = new java.util.zip.GZIPOutputStream(Files.newOutputStream(file))) { output.write(corrupt); }
        var invalidGeometry = assertThrows(java.io.IOException.class, () -> GlacialStore.open(file, landscape));
        assertTrue(invalidGeometry.getMessage().contains("field value"));
        corrupt = original.clone();
        java.nio.ByteBuffer.wrap(corrupt).putInt(4, Integer.MAX_VALUE);
        try (var output = new java.util.zip.GZIPOutputStream(Files.newOutputStream(file))) { output.write(corrupt); }
        var invalidVersion = assertThrows(java.io.IOException.class, () -> GlacialStore.open(file, landscape));
        assertTrue(invalidVersion.getMessage().contains("Incompatible"));
    }
}
