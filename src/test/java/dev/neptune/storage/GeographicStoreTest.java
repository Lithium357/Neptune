package dev.neptune.storage;

import dev.neptune.compute.CpuBackend;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import static org.junit.jupiter.api.Assertions.*;

class GeographicStoreTest {
    @TempDir
    Path directory;

    private static GeographicPlan plan(long seed) {
        return GeographicPlan.create(new GenerationSettings(seed, 65536, 65536, -2032, 4064, 0,
            3, 12, 750, 32, 1, 8, 512, 3, 128));
    }

    @Test
    void neighboringHalosMatchAcrossNegativeAndPositiveCoordinates() throws Exception {
        try (var backend = new CpuBackend(); var store = new GeographicStore(directory, plan(7), backend)) {
            for (int x = -1; x <= 0; x++) {
                var west = store.tile(new TileKey(64, x, -1));
                var east = store.tile(new TileKey(64, x + 1, -1));
                var south = store.tile(new TileKey(64, x, 0));
                for (int index = 0; index <= 32; index++) {
                    for (GeoField field : GeoField.values()) {
                        assertEquals(west.value(32, index, field), east.value(0, index, field));
                        assertEquals(west.value(index, 32, field), south.value(index, 0, field));
                    }
                }
                for (int z = -2000; z < 0; z += 137) {
                    int boundaryX = (x + 1) * 2048;
                    int firstDifference = store.sample(boundaryX, z, 64, GeoField.ELEVATION)
                        - store.sample(boundaryX - 1, z, 64, GeoField.ELEVATION);
                    int secondDifference = store.sample(boundaryX + 1, z, 64, GeoField.ELEVATION)
                        - store.sample(boundaryX, z, 64, GeoField.ELEVATION);
                    assertTrue(Math.abs(firstDifference - secondDifference) <= 2, "No interpolation step at tile boundary");
                }
            }
        }
    }

    @Test
    void diskReloadPreservesAllFieldsAndRejectsDifferentSeed() throws Exception {
        int[] expected = new int[GeoField.COUNT];
        try (var backend = new CpuBackend(); var store = new GeographicStore(directory, plan(11), backend)) {
            for (GeoField field : GeoField.values()) {
                expected[field.ordinal()] = store.sample(-1, 0, 64, field);
            }
        }
        try (var backend = new CpuBackend(); var store = new GeographicStore(directory, plan(11), backend)) {
            for (GeoField field : GeoField.values()) {
                assertEquals(expected[field.ordinal()], store.sample(-1, 0, 64, field));
            }
            assertEquals(0, store.metrics().generatedTiles());
            assertEquals(1, store.metrics().loadedTiles());
        }
        try (var backend = new CpuBackend()) {
            assertThrows(IOException.class, () -> new GeographicStore(directory, plan(12), backend));
        }
    }

    @Test
    void concurrentRequestsDeduplicateAndEvictWithinBudget() throws Exception {
        try (var backend = new CpuBackend(); var store = new GeographicStore(directory, plan(19), backend);
             var executor = Executors.newFixedThreadPool(6)) {
            var futures = new ArrayList<java.util.concurrent.Future<GeographicTile>>();
            for (int index = 0; index < 12; index++) {
                futures.add(executor.submit(() -> store.tile(new TileKey(64, 0, 0))));
            }
            var first = futures.getFirst().get();
            for (var future : futures) {
                assertSame(first, future.get());
            }
            assertEquals(1, store.metrics().generatedTiles());
            for (int index = 0; index < 48; index++) {
                store.tile(new TileKey(64, -16 + index % 16, -16 + index / 16));
            }
            assertTrue(store.metrics().residentBytes() <= 1048576);
            assertTrue(store.metrics().peakResidentBytes() <= 1048576);
            assertTrue(store.metrics().peakWorkingReservationBytes() <= 8L * 1048576);
            assertNotSame(first, store.tile(new TileKey(64, 0, 0)));
            assertTrue(store.metrics().loadedTiles() > 0);
        }
    }

    @Test
    void corruptCompressedDataFailsRatherThanChangingGeographySilently() throws Exception {
        try (var backend = new CpuBackend(); var store = new GeographicStore(directory, plan(29), backend)) {
            store.tile(new TileKey(64, 0, 0));
        }
        Path file = directory.resolve("resolution-64/0_0.ngt");
        byte[] bytes = Files.readAllBytes(file);
        bytes[bytes.length - 5] ^= 0x55;
        Files.write(file, bytes);
        try (var backend = new CpuBackend(); var store = new GeographicStore(directory, plan(29), backend)) {
            assertThrows(IOException.class, () -> store.tile(new TileKey(64, 0, 0)));
        }
    }

    @Test
    void initializationRejectsUnboundedWorldResolutionBeforeSchedulingWork() throws Exception {
        try (var backend = new CpuBackend(); var store = new GeographicStore(directory, plan(43), backend)) {
            assertThrows(IOException.class, () -> store.initialize(1));
            assertEquals(0, store.metrics().generatedTiles());
        }
    }

    @Test
    void differentResolutionLayersAgreeAtCommonWorldCoordinates() throws Exception {
        try (var backend = new CpuBackend(); var store = new GeographicStore(directory, plan(53), backend)) {
            for (int z = -512; z <= 512; z += 256) {
                for (int x = -512; x <= 512; x += 256) {
                    for (GeoField field : GeoField.values()) {
                        assertEquals(store.sample(x, z, 256, field), store.sample(x, z, 64, field));
                    }
                }
            }
        }
    }
}
