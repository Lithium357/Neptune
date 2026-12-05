package dev.neptune.benchmark;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.LandscapeField;
import dev.neptune.landscape.RegionalSettings;
import dev.neptune.landscape.RegionalTerrainStore;
import dev.neptune.landscape.RegionalTerrainTile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;

public final class RegionalTerrainQualityBenchmark {
    private RegionalTerrainQualityBenchmark() { }

    public static void main(String[] arguments) throws Exception {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        var reports = new ArrayList<Object>();
        var settings = RegionalSettings.defaults();
        Files.createDirectories(Path.of("build/regional-quality"));
        try (var backend = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println);
             var cpu = new CpuBackend()) {
            for (long seed : new long[]{1313165396, 0, -1}) {
                var landscape = LandscapeDataset.generate(GeographicPlan.create(GenerationSettings.defaults(seed)), 256, backend);
                int peak = 0;
                int lake = 0;
                int river = 0;
                for (int cell = 0; cell < landscape.width() * landscape.height(); cell++) {
                    int elevation = landscape.value(LandscapeField.BASE_ELEVATION, cell);
                    if (elevation > landscape.value(LandscapeField.BASE_ELEVATION, peak)) { peak = cell; }
                    if (elevation > 48 && landscape.value(LandscapeField.ACCUMULATION, cell) > landscape.value(LandscapeField.ACCUMULATION, river)) { river = cell; }
                    if (elevation > 48 && (landscape.value(LandscapeField.BASE_ELEVATION, lake) <= 48
                        || landscape.value(LandscapeField.SPILL_HEIGHT, cell) - elevation
                        > landscape.value(LandscapeField.SPILL_HEIGHT, lake) - landscape.value(LandscapeField.BASE_ELEVATION, lake))) { lake = cell; }
                }
                int changed = 0;
                long sharedValues = 0;
                long persistedValues = 0;
                var anchorReports = new ArrayList<Object>();
                for (int anchor : new int[]{peak, lake, river}) {
                    int x = -125000 + anchor % landscape.width() * 256;
                    int z = -125000 + anchor / landscape.width() * 256;
                    int tx = Math.floorDiv(x, settings.span());
                    int tz = Math.floorDiv(z, settings.span());
                    Path directory = Files.createTempDirectory(Path.of("build/regional-quality"), "seed-" + seed + "-");
                    RegionalTerrainTile[][] tiles = new RegionalTerrainTile[2][2];
                    RegionalTerrainStore.Metrics metrics;
                    try (var store = new RegionalTerrainStore(directory, landscape, settings, backend)) {
                        for (int dz = 0; dz < 2; dz++) {
                            for (int dx = 0; dx < 2; dx++) {
                                tiles[dz][dx] = store.tile(tx + dx, tz + dz);
                                for (int gz = 0; gz <= settings.tileCells(); gz++) {
                                    for (int gx = 0; gx <= settings.tileCells(); gx++) {
                                        if (tiles[dz][dx].value(gx, gz) != 0) { changed++; }
                                    }
                                }
                            }
                        }
                        for (int index = 0; index <= settings.tileCells(); index++) {
                            for (int row = 0; row < 2; row++) {
                                requireEqual(tiles[row][0].value(settings.tileCells(), index), tiles[row][1].value(0, index));
                                requireEqual(tiles[0][row].value(index, settings.tileCells()), tiles[1][row].value(index, 0));
                                sharedValues += 2;
                            }
                        }
                        var base = landscape.sample(x, z);
                        var refined = store.refine(x, z, base);
                        if (refined.elevation() < -2032 || refined.elevation() > 2031
                            || refined.waterLevel() != Integer.MIN_VALUE && refined.waterLevel() <= refined.elevation()) {
                            throw new IllegalStateException("Invalid refined terrain/water bounds");
                        }
                        metrics = store.metrics();
                    }
                    try (var reloaded = new RegionalTerrainStore(directory, landscape, settings, cpu)) {
                        for (int dz = 1; dz >= 0; dz--) {
                            for (int dx = 1; dx >= 0; dx--) {
                                var tile = reloaded.tile(tx + dx, tz + dz);
                                for (int gz = 0; gz <= settings.tileCells(); gz++) {
                                    for (int gx = 0; gx <= settings.tileCells(); gx++) {
                                        requireEqual(tiles[dz][dx].value(gx, gz), tile.value(gx, gz));
                                        persistedValues++;
                                    }
                                }
                            }
                        }
                        var adjacent = reloaded.tile(tx + 2, tz + 1);
                        for (int index = 0; index <= settings.tileCells(); index++) {
                            requireEqual(tiles[1][1].value(settings.tileCells(), index), adjacent.value(0, index));
                            sharedValues++;
                        }
                        if (reloaded.metrics().loadedTiles() != 4 || reloaded.metrics().generatedTiles() != 1) {
                            throw new IllegalStateException("Regional backend switching did not exercise expected persistence paths");
                        }
                    }
                    var anchorReport = new LinkedHashMap<String, Object>();
                    anchorReport.put("x", x);
                    anchorReport.put("z", z);
                    anchorReport.put("metrics", metrics);
                    anchorReports.add(anchorReport);
                }
                if (changed == 0) { throw new IllegalStateException("Regional quality tested no actual erosion"); }
                if (mode.equals("opencl") && !backend.name().startsWith("OpenCL:")) { throw new IllegalStateException("Strict regional gate requires actual OpenCL"); }
                var report = new LinkedHashMap<String, Object>();
                report.put("seed", seed);
                report.put("regionalSettings", settings);
                report.put("erodedVertices", changed);
                report.put("equalSharedVertices", sharedValues);
                report.put("persistedValuesCompared", persistedValues);
                report.put("anchors", anchorReports);
                reports.add(report);
                System.out.println("PASS regional erosion, shared edges and CPU/GPU persistence switching seed=" + seed);
            }
        }
        System.out.println(new GsonBuilder().setPrettyPrinting().create().toJson(reports));
    }

    private static void requireEqual(int expected, int actual) {
        if (expected != actual) { throw new IllegalStateException("Regional boundary/persistence mismatch: " + expected + " != " + actual); }
    }
}
