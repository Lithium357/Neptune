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

class RegionalTerrainTest {
    @TempDir Path temporary;

    @Test
    void lowAmplitudePlaneDoesNotRoundEachAxisIntoRectangularTerraces() {
        var settings = new RegionalSettings(32, 16, 0, 1);
        int[] heights = new int[17 * 17];
        heights[1] = 2;
        heights[17] = 2;
        heights[18] = 4;
        var tile = new RegionalTerrainTile(0, 0, settings, heights);
        assertEquals(1, tile.interpolate(12, 12), "The analytic plane is 1.5 blocks high here");
        for (int x = 0; x <= 32; x++) {
            for (int z = 0; z <= 32; z++) {
                assertEquals((x + z) / 16, tile.interpolate(x, z));
            }
        }
    }

    @Test
    void regionalCacheEvictsAndReloadsInsideItsConfiguredBudget() throws Exception {
        var plan = GeographicPlan.create(new GenerationSettings(17, 8192, 8192, -2032, 4064, 48,
            2, 12, 750, 64, 64, 64, 1024, 2, 64));
        try (var cpu = new CpuBackend()) {
            var landscape = LandscapeDataset.generate(plan, 128, cpu);
            var settings = new RegionalSettings(4, 128, 0, 1);
            try (var store = new RegionalTerrainStore(temporary.resolve("eviction"), landscape, settings, cpu)) {
                int[] first = store.tile(-2, -2).payload().clone();
                for (int index = 1; index < 17; index++) {
                    store.tile(-2 + index % 5, -2 + index / 5);
                    assertTrue(store.metrics().residentBytes() <= 1048576);
                }
                assertEquals(17, store.metrics().generatedTiles());
                assertArrayEquals(first, store.tile(-2, -2).payload());
                assertEquals(1, store.metrics().loadedTiles());
                assertTrue(store.metrics().peakResidentBytes() <= 1048576);
            }
        }
    }

    @Test
    void independentRegionalTilesHaveExactSharedEdgesAndPersistWithoutOrderDependence() throws Exception {
        var plan = GeographicPlan.create(new GenerationSettings(1313165396, 8192, 8192, -2032, 4064, 48,
            2, 12, 750, 64, 64, 64, 1024, 2, 64));
        var settings = new RegionalSettings(16, 16, 8, 1);
        try (var cpu = new CpuBackend()) {
            var landscape = LandscapeDataset.generate(plan, 128, cpu);
            int peak = 0;
            for (int cell = 0; cell < landscape.width() * landscape.height(); cell++) {
                if (landscape.value(LandscapeField.BASE_ELEVATION, cell) > landscape.value(LandscapeField.BASE_ELEVATION, peak)) { peak = cell; }
            }
            int peakX = -4096 + peak % landscape.width() * 128;
            int peakZ = -4096 + peak / landscape.width() * 128;
            int tx = Math.floorDiv(peakX, settings.span());
            int tz = Math.floorDiv(peakZ, settings.span());
            RegionalTerrainTile[][] tiles = new RegionalTerrainTile[3][3];
            int changed = 0;
            try (var store = new RegionalTerrainStore(temporary.resolve("forward"), landscape, settings, cpu)) {
                for (int z = 0; z < 3; z++) {
                    for (int x = 0; x < 3; x++) {
                        tiles[z][x] = store.tile(tx + x - 1, tz + z - 1);
                        for (int value : tiles[z][x].payload()) { if (value != 0) { changed++; } }
                    }
                }
                assertEquals(9, store.metrics().generatedTiles());
                assertTrue(store.metrics().residentBytes() <= 1048576);
                assertTrue(store.metrics().peakWorkingBytes() <= 64 * 1048576L);
            }
            assertTrue(changed > 0, "Seam check must include actual erosion, not all-zero deltas");
            for (int z = 0; z < 3; z++) {
                for (int x = 0; x < 3; x++) {
                    for (int node = 0; node <= settings.tileCells(); node++) {
                        if (x < 2) { assertEquals(tiles[z][x].value(settings.tileCells(), node), tiles[z][x + 1].value(0, node)); }
                        if (z < 2) { assertEquals(tiles[z][x].value(node, settings.tileCells()), tiles[z + 1][x].value(node, 0)); }
                    }
                    for (int offset = 0; offset <= settings.span(); offset++) {
                        var tile = tiles[z][x];
                        if (x < 2) {
                            int worldX = (tile.tileX() + 1) * settings.span();
                            int worldZ = tile.tileZ() * settings.span() + offset;
                            assertEquals(tile.interpolate(worldX, worldZ), tiles[z][x + 1].interpolate(worldX, worldZ));
                        }
                        if (z < 2) {
                            int worldX = tile.tileX() * settings.span() + offset;
                            int worldZ = (tile.tileZ() + 1) * settings.span();
                            assertEquals(tile.interpolate(worldX, worldZ), tiles[z + 1][x].interpolate(worldX, worldZ));
                        }
                    }
                }
            }
            try (var reopened = new RegionalTerrainStore(temporary.resolve("forward"), landscape, settings, cpu);
                 var reversed = new RegionalTerrainStore(temporary.resolve("reverse"), landscape, settings, cpu)) {
                for (int z = 2; z >= 0; z--) {
                    for (int x = 2; x >= 0; x--) {
                        assertArrayEquals(tiles[z][x].payload(), reopened.tile(tx + x - 1, tz + z - 1).payload());
                        assertArrayEquals(tiles[z][x].payload(), reversed.tile(tx + x - 1, tz + z - 1).payload());
                    }
                }
                assertEquals(0, reopened.metrics().generatedTiles());
                assertEquals(9, reopened.metrics().loadedTiles());
            }
            Path file;
            try (var files = Files.list(temporary.resolve("forward"))) {
                file = files.filter(path -> path.getFileName().toString().endsWith(".bin.gz")).findFirst().orElseThrow();
            }
            byte[] bytes = Files.readAllBytes(file);
            Files.write(file, Arrays.copyOf(bytes, bytes.length / 2));
            String[] name = file.getFileName().toString().replace(".bin.gz", "").split("_");
            try (var broken = new RegionalTerrainStore(temporary.resolve("forward"), landscape, settings, cpu)) {
                assertThrows(java.io.IOException.class, () -> broken.tile(Integer.parseInt(name[1]), Integer.parseInt(name[2])));
            }
            assertThrows(java.io.IOException.class, () -> new RegionalTerrainStore(temporary.resolve("forward"), landscape,
                new RegionalSettings(16, 16, 7, 1), cpu));
        }
    }
}
