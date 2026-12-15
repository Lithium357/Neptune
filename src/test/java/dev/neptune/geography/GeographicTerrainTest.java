package dev.neptune.geography;

import dev.neptune.compute.CpuBackend;
import dev.neptune.glaciation.GlacialDataset;
import dev.neptune.glaciation.SurfaceSettings;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.RegionalSettings;
import dev.neptune.landscape.RegionalTerrainStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class GeographicTerrainTest {
    @TempDir Path directory;
    @Test void pointRegionOverlapAndEvictionPreserveTheSameMountainGeometryAndSurfaces() throws Exception {
        try (var cpu = new CpuBackend()) {
            var landscape = LandscapeDataset.generate(GeographicPlan.create(GenerationSettings.cubicDefaults(177)), 2048, cpu);
            var glaciers = GlacialDataset.generate(landscape);
            try (var firstStore = new RegionalTerrainStore(directory.resolve("first"), landscape, RegionalSettings.defaults(), cpu);
                 var secondStore = new RegionalTerrainStore(directory.resolve("second"), landscape, RegionalSettings.defaults(), cpu)) {
                var limits = new GeographicTerrain.Limits(256, 8, 1);
                var first = new GeographicTerrain(landscape, glaciers, firstStore, cpu, SurfaceSettings.defaults(), limits);
                var smallBudget = GeographicTerrain.Limits.forBudget(1048576);
                assertTrue(smallBudget.estimatedBytes() <= 1048576);
                var second = new GeographicTerrain(landscape, glaciers, secondStore, cpu, SurfaceSettings.defaults(), smallBudget);
                var grid = new GridRequest(19888, -64080, 1, 16, 16); var region = first.region(grid);
                assertTrue(region.column(0).ground() > 6000);
                for (int z : new int[]{0, 5, 15}) { for (int x : new int[]{0, 5, 15}) {
                    int px = grid.originX() + x, pz = grid.originZ() + z;
                    assertEquals(second.column(px, pz), region.column(z * 16 + x));
                    assertEquals(second.surface(px, pz), first.surface(px, pz));
                } }
                var overlap = first.region(new GridRequest(grid.originX() + 8, grid.originZ() + 8, 1, 16, 16));
                for (int z = 0; z < 8; z++) { for (int x = 0; x < 8; x++) {
                    assertEquals(region.column((z + 8) * 16 + x + 8), overlap.column(z * 16 + x));
                } }
                int[] external = region.geologyColumns(); int original = external[0]; external[0] = 0;
                assertEquals(original, region.geologyColumns()[0]);
                var repeated = first.region(grid);
                for (int cell = 0; cell < 256; cell++) { assertEquals(region.column(cell), repeated.column(cell)); }
                assertTrue(first.metrics().columns() <= 256); assertTrue(first.metrics().surfaces() <= 8); assertTrue(first.metrics().regions() <= 1);
                assertEquals(4096, first.geology(region, 9040).values().length);
                assertThrows(IllegalArgumentException.class, () -> first.region(new GridRequest(0, 0, 1, 17, 16)));
            }
        }
    }
}
