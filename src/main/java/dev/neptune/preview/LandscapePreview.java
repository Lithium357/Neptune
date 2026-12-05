package dev.neptune.preview;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.ComputeBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GridRequest;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.LandscapeField;
import dev.neptune.landscape.LandscapeStore;
import dev.neptune.landscape.RegionalSettings;
import dev.neptune.landscape.RegionalTerrainStore;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class LandscapePreview {
    private LandscapePreview() {
    }

    public static void main(String[] arguments) throws Exception {
        Map<String, String> options = new LinkedHashMap<>();
        for (int index = 0; index < arguments.length; index += 2) {
            if (index + 1 == arguments.length || !arguments[index].startsWith("--")) {
                throw new IllegalArgumentException("Use --name value arguments");
            }
            options.put(arguments[index].substring(2), arguments[index + 1]);
        }
        long seed = Long.parseLong(options.getOrDefault("seed", "1313165396"));
        int spacing = Integer.parseInt(options.getOrDefault("spacing", "256"));
        Path output = Path.of(options.getOrDefault("output", "build/landscape-preview"));
        Path datasetPath = Path.of(options.getOrDefault("dataset", output.resolve("landscape.npl.gz").toString()));
        Files.createDirectories(output);
        var plan = GeographicPlan.create(GenerationSettings.defaults(seed));
        boolean reloaded = Files.exists(datasetPath);
        long start = System.nanoTime();
        try (var backend = ComputeSelection.open(new ComputeOptions(options.getOrDefault("backend", "auto"), 0, 64 * 1048576L), System.out::println)) {
            var landscape = LandscapeStore.open(datasetPath, plan, spacing, backend);
            double initializeMs = (System.nanoTime() - start) / 1e6;
            var regionalSettings = new RegionalSettings(Integer.parseInt(options.getOrDefault("regionalSpacing", "16")),
                Integer.parseInt(options.getOrDefault("regionalTileCells", "64")),
                Integer.parseInt(options.getOrDefault("erosionPasses", "8")),
                Integer.parseInt(options.getOrDefault("regionalCacheMiB", "16")));
            Path regionalPath = Path.of(options.getOrDefault("regionalDataset", output.resolve("regional").toString()));
            try (var regional = new RegionalTerrainStore(regionalPath, landscape, regionalSettings, backend)) {
            long exportStart = System.nanoTime();
            int width = landscape.width();
            int height = landscape.height();
            for (LandscapeField field : LandscapeField.values()) {
                var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                for (int z = 0; z < height; z++) {
                    for (int x = 0; x < width; x++) {
                        int cell = z * width + x;
                        image.setRGB(x, z, color(landscape, field, cell));
                    }
                }
                ImageIO.write(image, "png", output.resolve(field.name().toLowerCase() + ".png").toFile());
                image.flush();
            }
            var regions = new LinkedHashMap<String, Object>();
            regions.put("terrain_surface", renderRegion(landscape, backend, null, output, "terrain_surface", 0, 0,
                Math.min(plan.settings().width(), plan.settings().length())));
            int peak = 0;
            int river = 0;
            int lake = 0;
            for (int cell = 0; cell < width * height; cell++) {
                if (landscape.value(LandscapeField.BASE_ELEVATION, cell) > landscape.value(LandscapeField.BASE_ELEVATION, peak)) { peak = cell; }
                if (landscape.value(LandscapeField.BASE_ELEVATION, cell) > plan.settings().seaLevel()
                    && landscape.value(LandscapeField.ACCUMULATION, cell) > landscape.value(LandscapeField.ACCUMULATION, river)) { river = cell; }
                int depression = landscape.value(LandscapeField.SPILL_HEIGHT, cell) - landscape.value(LandscapeField.BASE_ELEVATION, cell);
                int previous = landscape.value(LandscapeField.SPILL_HEIGHT, lake) - landscape.value(LandscapeField.BASE_ELEVATION, lake);
                if (landscape.value(LandscapeField.BASE_ELEVATION, lake) <= plan.settings().seaLevel()) { previous = -1; }
                if (landscape.value(LandscapeField.BASE_ELEVATION, cell) > plan.settings().seaLevel() && depression > previous) { lake = cell; }
            }
            for (var entry : Map.of("mountain_detail", peak, "river_detail", river, "lake_detail", lake).entrySet()) {
                int cx = -plan.settings().width() / 2 + entry.getValue() % width * spacing;
                int cz = -plan.settings().length() / 2 + entry.getValue() / width * spacing;
                regions.put(entry.getKey(), renderRegion(landscape, backend, regional, output, entry.getKey(), cx, cz,
                    entry.getKey().equals("mountain_detail") ? 8192 : 4096));
            }
            StringBuilder choices = new StringBuilder();
            for (String region : regions.keySet()) {
                choices.append("<option value='").append(region).append("'>").append(region.replace('_', ' ')).append("</option>");
                if (region.endsWith("_detail")) {
                    choices.append("<option value='").append(region).append("_erosion'>").append(region.replace('_', ' ')).append(" erosion</option>");
                }
            }
            for (LandscapeField field : LandscapeField.values()) {
                choices.append("<option value='").append(field.name().toLowerCase()).append("'>").append(field.name().replace('_', ' ')).append("</option>");
            }
            Files.writeString(output.resolve("index.html"), """
                <!doctype html><meta charset="utf-8"><title>Neptune climate and drainage</title>
                <style>body{background:#131c27;color:#eee;font:16px system-ui;margin:24px}img{max-width:95vw;image-rendering:pixelated}select{padding:8px}p{max-width:80ch}</style>
                <h1>Neptune climate and drainage</h1><p>Global climate and drainage lattice with on-demand regional erosion in detailed regions. Minecraft integration remains in development.
                Temperature is blue/cold to red/warm; precipitation is dark/dry to cyan/wet. Drainage hues identify receivers' directions; accumulation highlights rivers.
                Spill height shows lake/outlet elevations. Maps cover the entire 250000 × 250000 world at sea level +48.</p>
                <select id="layer">%s</select><p id="detail"></p><img id="map" src="terrain_surface.png">
                <script>layer.onchange=()=>{map.src=layer.value+'.png';detail.textContent=layer.selectedOptions[0].textContent};</script>
                """.formatted(choices));
            var report = new LinkedHashMap<String, Object>();
            report.put("seed", seed);
            report.put("fingerprint", plan.fingerprint());
            report.put("landscapeVersion", LandscapeDataset.VERSION);
            report.put("backend", backend.name());
            report.put("reloaded", reloaded);
            report.put("spacing", spacing);
            report.put("width", width);
            report.put("height", height);
            report.put("initializationOrReloadMilliseconds", initializeMs);
            report.put("exportMilliseconds", (System.nanoTime() - exportStart) / 1e6);
            report.put("storedBytes", Files.size(datasetPath));
            report.put("metrics", landscape.metrics());
            report.put("regionalSettings", regionalSettings);
            report.put("regionalMetrics", regional.metrics());
            report.put("sampledRegions", regions);
            report.put("heapUsedAfterBytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
            report.put("memoryCaveat", "Conservative managed working estimate and post-run heap, not process/driver peak RSS");
            String json = new GsonBuilder().setPrettyPrinting().create().toJson(report);
            Files.writeString(output.resolve("benchmark.json"), json);
            System.out.println(json);
            }
        }
    }

    private static Map<String, Object> renderRegion(LandscapeDataset dataset, ComputeBackend backend, RegionalTerrainStore regional, Path output,
                                                     String name, int centerX, int centerZ, int span) throws Exception {
        int pixels = 512;
        int spacing = Math.max(1, span / pixels);
        var settings = dataset.plan().settings();
        int x = Math.max(-settings.width() / 2, Math.min(settings.width() / 2 - pixels * spacing, centerX - pixels * spacing / 2));
        int z = Math.max(-settings.length() / 2, Math.min(settings.length() / 2 - pixels * spacing, centerZ - pixels * spacing / 2));
        int[] heights = new int[pixels * pixels];
        int[] waters = new int[heights.length];
        int[] erosionDeltas = new int[heights.length];
        int[] flows = new int[heights.length];
        int minimum = Integer.MAX_VALUE;
        int maximum = Integer.MIN_VALUE;
        int waterSamples = 0;
        int[] geographic = new int[GeoField.COUNT];
        for (int row = 0; row < pixels; row += 32) {
            var values = backend.geography(dataset.plan(), new GridRequest(x, z + row * spacing, spacing, pixels, 32)).values();
            for (int at = 0; at < pixels * 32; at++) {
                System.arraycopy(values, at * GeoField.COUNT, geographic, 0, GeoField.COUNT);
                var sample = dataset.sample(x + at % pixels * spacing, z + (row + at / pixels) * spacing, geographic);
                int cell = row * pixels + at;
                if (regional != null) {
                    var refined = regional.refine(x + at % pixels * spacing, z + (row + at / pixels) * spacing, sample);
                    erosionDeltas[cell] = refined.elevation() - sample.elevation();
                    sample = refined;
                }
                heights[cell] = sample.elevation();
                waters[cell] = sample.waterLevel();
                flows[cell] = sample.accumulation();
                minimum = Math.min(minimum, sample.elevation());
                maximum = Math.max(maximum, sample.elevation());
                if (sample.waterLevel() != Integer.MIN_VALUE) { waterSamples++; }
            }
        }
        var image = new BufferedImage(pixels, pixels, BufferedImage.TYPE_INT_RGB);
        for (int row = 0; row < pixels; row++) {
            for (int column = 0; column < pixels; column++) {
                int cell = row * pixels + column;
                int color;
                if (waters[cell] != Integer.MIN_VALUE) {
                    color = waters[cell] <= settings.seaLevel() ? 0x245877 : 0x4096b8;
                } else {
                    float altitude = Math.max(0, Math.min(1, (heights[cell] - settings.seaLevel()) / 1950f));
                    int dx = heights[row * pixels + Math.min(pixels - 1, column + 1)] - heights[row * pixels + Math.max(0, column - 1)];
                    int dz = heights[Math.min(pixels - 1, row + 1) * pixels + column] - heights[Math.max(0, row - 1) * pixels + column];
                    float shade = Math.max(0.25f, Math.min(1, 0.7f + (dx + dz) / (spacing * 6f)));
                    color = Color.HSBtoRGB(0.3f - altitude * 0.23f, 0.55f - altitude * 0.3f, shade);
                }
                image.setRGB(column, row, color);
            }
        }
        ImageIO.write(image, "png", output.resolve(name + ".png").toFile());
        image.flush();
        int changedSamples = 0;
        int minimumDelta = 0;
        int maximumDelta = 0;
        if (regional != null) {
            var erosionImage = new BufferedImage(pixels, pixels, BufferedImage.TYPE_INT_RGB);
            for (int cell = 0; cell < erosionDeltas.length; cell++) {
                int delta = erosionDeltas[cell];
                if (delta != 0) { changedSamples++; }
                minimumDelta = Math.min(minimumDelta, delta);
                maximumDelta = Math.max(maximumDelta, delta);
                int strength = Math.min(255, 48 + Math.abs(delta) * 8);
                erosionImage.setRGB(cell % pixels, cell / pixels, delta == 0 ? 0x303030 : delta < 0 ? strength << 16 | 0x4020 : 0x2040 | strength << 8);
            }
            ImageIO.write(erosionImage, "png", output.resolve(name + "_erosion.png").toFile());
            erosionImage.flush();
        }
        var result = new LinkedHashMap<String, Object>();
        int maximumNeighborJump = 0;
        int dryShoreEdges = 0;
        int largestDryShoreDrop = 0;
        Map<String, Integer> largestDryShore = new LinkedHashMap<>();
        for (int row = 1; row < pixels; row++) {
            for (int column = 1; column < pixels; column++) {
                int cell = row * pixels + column;
                maximumNeighborJump = Math.max(maximumNeighborJump, Math.max(Math.abs(heights[cell] - heights[cell - 1]),
                    Math.abs(heights[cell] - heights[cell - pixels])));
                if (waters[cell] > settings.seaLevel() && flows[cell] == 0) {
                    for (int neighbor : new int[]{cell - 1, cell - pixels}) {
                        if (waters[neighbor] == Integer.MIN_VALUE && heights[neighbor] < waters[cell]) {
                            dryShoreEdges++;
                            int drop = waters[cell] - heights[neighbor];
                            if (drop > largestDryShoreDrop) {
                                largestDryShoreDrop = drop;
                                largestDryShore.put("wetX", x + column * spacing);
                                largestDryShore.put("wetZ", z + row * spacing);
                                largestDryShore.put("dryX", x + neighbor % pixels * spacing);
                                largestDryShore.put("dryZ", z + neighbor / pixels * spacing);
                                largestDryShore.put("water", waters[cell]);
                                largestDryShore.put("dryElevation", heights[neighbor]);
                            }
                        }
                    }
                }
            }
        }
        var crossSection = new StringBuilder("x,z,elevation,water_level,regional_erosion_delta\n");
        for (int column = 0; column < pixels; column++) {
            int cell = pixels / 2 * pixels + column;
            crossSection.append(x + column * spacing).append(',').append(z + pixels / 2 * spacing).append(',')
                .append(heights[cell]).append(',').append(waters[cell]).append(',').append(erosionDeltas[cell]).append('\n');
        }
        Files.writeString(output.resolve(name + "-cross-section.csv"), crossSection);
        result.put("originX", x);
        result.put("originZ", z);
        result.put("spacing", spacing);
        result.put("pixels", pixels);
        result.put("minimumElevation", minimum);
        result.put("maximumElevation", maximum);
        result.put("waterSamples", waterSamples);
        result.put("maximumAdjacentSampleHeightJump", maximumNeighborJump);
        result.put("regionallyErodedSamples", changedSamples);
        result.put("minimumErosionDelta", minimumDelta);
        result.put("maximumErosionDelta", maximumDelta);
        result.put("sampledDryLakeShoreEdges", dryShoreEdges);
        result.put("largestSampledDryLakeShoreDrop", largestDryShoreDrop);
        result.put("largestSampledDryLakeShore", largestDryShore);
        return result;
    }

    private static int color(LandscapeDataset dataset, LandscapeField field, int cell) {
        int value = dataset.value(field, cell);
        int sea = dataset.plan().settings().seaLevel();
        int elevation = dataset.value(LandscapeField.BASE_ELEVATION, cell);
        if (field != LandscapeField.BASE_ELEVATION && elevation <= sea) { return 0x173b59; }
        return switch (field) {
            case BASE_ELEVATION, SPILL_HEIGHT, CHANNEL_WATER -> value <= sea ? 0x173b59
                : Color.HSBtoRGB(0.31f - Math.min(1, (value - sea) / 1950f) * 0.24f, 0.55f, 0.4f + Math.min(1, (value - sea) / 1950f) * 0.6f);
            case THERMAL_DELTA -> value == 0 ? 0x555555 : value < 0 ? 0xc07545 : 0x65c295;
            case TEMPERATURE -> Color.HSBtoRGB(Math.max(0, Math.min(1, (350 - value) / 800f)) * 0.7f, 0.7f, 0.9f);
            case PRECIPITATION -> Color.HSBtoRGB(0.52f, 0.8f, Math.max(0.1f, Math.min(1, value / 1800f)));
            case RECEIVER -> {
                int dx = value < 0 ? 0 : value % dataset.width() - cell % dataset.width();
                int dz = value < 0 ? 0 : value / dataset.width() - cell / dataset.width();
                yield value < 0 ? 0xffffff : Color.HSBtoRGB((float) ((StrictMath.atan2(dz, dx) + StrictMath.PI) / (StrictMath.PI * 2)), 0.65f, 0.8f);
            }
            case ACCUMULATION -> value < 128 ? 0x273c2a : Color.HSBtoRGB(0.53f, 0.8f, Math.min(1, 0.4f + (float) StrictMath.log1p(value) / 20));
            case BIOME -> Color.HSBtoRGB((value * 0.381966f) % 1, 0.55f, 0.85f);
            case ROUGHNESS -> Color.HSBtoRGB(0.08f, 0.6f, Math.max(0.1f, Math.min(1, value / 300f)));
        };
    }
}
