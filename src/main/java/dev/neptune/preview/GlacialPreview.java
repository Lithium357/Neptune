package dev.neptune.preview;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import dev.neptune.glaciation.GlacialDataset;
import dev.neptune.glaciation.GlacialReference;
import dev.neptune.glaciation.GlacialRequest;
import dev.neptune.glaciation.GlacialSampler;
import dev.neptune.glaciation.GlacialStore;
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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

public final class GlacialPreview {
    private GlacialPreview() { }

    public static void main(String[] arguments) throws Exception {
        Map<String, String> options = new LinkedHashMap<>();
        for (int at = 0; at < arguments.length; at += 2) {
            if (at + 1 == arguments.length || !arguments[at].startsWith("--")) { throw new IllegalArgumentException("Use --name value arguments"); }
            options.put(arguments[at].substring(2), arguments[at + 1]);
        }
        Path output = Path.of(options.getOrDefault("output", "build/glacial-preview"));
        Path landscapePath = Path.of(options.getOrDefault("dataset", output.resolve("landscape.npl.gz").toString()));
        Path icePath = Path.of(options.getOrDefault("iceDataset", output.resolve("glaciers.npi.gz").toString()));
        Files.createDirectories(output);
        var settings = GenerationSettings.defaults(Long.parseLong(options.getOrDefault("seed", "1313165396")));
        String mode = options.getOrDefault("backend", "auto");
        long start = System.nanoTime();
        var report = new LinkedHashMap<String, Object>();
        var metrics = new Measurements();
        try (var backend = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println); var cpu = new CpuBackend()) {
            var landscape = LandscapeStore.open(landscapePath, GeographicPlan.create(settings), 256, backend);
            report.put("iceReloaded", Files.exists(icePath));
            var dataset = GlacialStore.open(icePath, landscape);
            double initializedMs = (System.nanoTime() - start) / 1e6;
            int anchor = -1, best = Integer.MIN_VALUE;
            for (int cell = 0; cell < landscape.width() * landscape.height(); cell++) {
                if (dataset.value(GlacialDataset.WIDTH, cell) < 80 || dataset.value(GlacialDataset.RECEIVER, cell) < 0
                    || dataset.value(GlacialDataset.SOURCE, cell) != 0
                    || landscape.value(LandscapeField.BASE_ELEVATION, cell) < settings.seaLevel() + 256) { continue; }
                int score = dataset.value(GlacialDataset.WIDTH, cell) * 4 + landscape.value(LandscapeField.ROUGHNESS, cell) * 2;
                if (score > best) { best = score; anchor = cell; }
            }
            if (anchor < 0) { throw new IllegalStateException("No appropriate glacial preview region for this seed"); }
            int centerX = -settings.width() / 2 + anchor % landscape.width() * landscape.spacing();
            int centerZ = -settings.length() / 2 + anchor / landscape.width() * landscape.spacing();
            int x = Math.max(-settings.width() / 2, Math.min(settings.width() / 2 - 8192, centerX - 4096));
            int z = Math.max(-settings.length() / 2, Math.min(settings.length() / 2 - 8192, centerZ - 4096));
            try (var regional = new RegionalTerrainStore(output.resolve("regional"), landscape, RegionalSettings.defaults(), backend)) {
                var sampler = new GlacialSampler(dataset, regional, backend);
                int[] values = new int[512 * 512 * GlacialRequest.FIELDS];
                int[] original = new int[512 * 512], waters = new int[512 * 512];
                for (int row = 0; row < 512; row += 16) {
                    var batch = sampler.sample(new GridRequest(x, z + row * 16, 16, 512, 16));
                    verify(batch, cpu, backend, mode, metrics);
                    System.arraycopy(batch.result().values(), 0, values, row * 512 * 8, batch.result().values().length);
                    System.arraycopy(batch.request().terrain(), 0, original, row * 512, 512 * 16);
                    System.arraycopy(batch.water(), 0, waters, row * 512, 512 * 16);
                }
                long seamValues = 0;
                for (int row : new int[]{511, 256, 255, 16, 15, 0}) {
                    var batch = sampler.sample(new GridRequest(x, z + row * 16, 16, 512, 1));
                    if (!Arrays.equals(Arrays.copyOfRange(values, row * 512 * 8, (row + 1) * 512 * 8), batch.result().values())) {
                        throw new IllegalStateException("Glacial region/batch seam at row " + row);
                    }
                    seamValues += batch.result().values().length;
                }
                int icy = 0, eroded = 0, maximumErosion = 0, maximumIce = 0;
                var surface = new BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB);
                var erosion = new BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB);
                var thickness = new BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB);
                var flow = new BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB);
                for (int cell = 0; cell < original.length; cell++) {
                    int offset = cell * 8, bed = values[offset], head = values[offset + GlacialRequest.ICE_SURFACE];
                    int delta = original[cell] - bed;
                    if (delta < 0 || delta > 256 || bed < settings.minY() || head != Integer.MIN_VALUE && (head <= bed || head > settings.maximumY() - 16)) {
                        throw new IllegalStateException("Glacial terrain bounds violated");
                    }
                    if (delta > 0) { eroded++; maximumErosion = Math.max(maximumErosion, delta); }
                    int ice = head == Integer.MIN_VALUE ? 0 : head - bed;
                    if (ice > 0) { icy++; maximumIce = Math.max(maximumIce, ice); }
                    int color = Color.HSBtoRGB(0.16f, 0.2f, Math.max(0.18f, Math.min(0.8f, 0.3f + (bed - settings.seaLevel()) / 2600f)));
                    if (waters[cell] > bed || bed < settings.seaLevel()) { color = 0x245877; }
                    if (ice > 0) {
                        int shade = Math.max(100, Math.min(255, 140 + head / 16));
                        color = (shade * 3 / 4) << 16 | shade << 8 | 255;
                    }
                    int px = cell % 512, pz = cell / 512;
                    surface.setRGB(px, pz, color);
                    erosion.setRGB(px, pz, delta == 0 ? 0x101923 : (Math.min(255, 70 + delta) << 16) | (Math.min(255, delta / 2) << 8) | 30);
                    thickness.setRGB(px, pz, ice == 0 ? 0x101923 : 0x204080 + (Math.min(175, ice) << 8));
                    float direction = (float) (Math.atan2(values[offset + GlacialRequest.FLOW_Z], values[offset + GlacialRequest.FLOW_X]) / (Math.PI * 2) + 0.5);
                    flow.setRGB(px, pz, ice == 0 ? 0x101923 : Color.HSBtoRGB(direction, 0.6f, 0.7f));
                }
                if (icy == 0 || eroded == 0) { throw new IllegalStateException("Detailed glacier region produced no ice or erosion"); }
                ImageIO.write(surface, "png", output.resolve("glacial_surface.png").toFile());
                ImageIO.write(erosion, "png", output.resolve("glacial_erosion.png").toFile());
                ImageIO.write(thickness, "png", output.resolve("glacial_thickness.png").toFile());
                ImageIO.write(flow, "png", output.resolve("glacial_flow.png").toFile());
                report.put("section", section(output, sampler, centerX, centerZ, cpu, backend, mode, metrics));
                report.put("regionalMetrics", regional.metrics());
                report.put("region", Map.of("grid", new GridRequest(x, z, 16, 512, 512), "icyPixels", icy, "erodedPixels", eroded,
                    "maximumErosion", maximumErosion, "maximumIceThickness", maximumIce, "seamValues", seamValues));
            }
            report.put("seed", settings.seed()); report.put("settings", settings);
            report.put("geographicFingerprint", landscape.plan().fingerprint());
            report.put("landscapeVersion", LandscapeDataset.VERSION); report.put("glacialDatasetVersion", GlacialDataset.VERSION);
            report.put("glacialTerrainVersion", GlacialReference.VERSION); report.put("flowMetrics", dataset.flowMetrics());
            report.put("backend", backend.name()); report.put("initializationOrReloadMilliseconds", initializedMs);
            report.put("storedGlacialBytes", Files.size(icePath)); report.put("measurements", metrics);
            report.put("totalMilliseconds", (System.nanoTime() - start) / 1e6);
            report.put("heapUsedAfterBytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
            report.put("caveat", "Standalone glacial bed/ice geometry, not Minecraft chunks. Crevasses, moraines, glacier materials and natural snow remain unfinished. Heap is post-run, not whole-system peak RSS. Kernel timings exclude host sampling.");
            String json = new GsonBuilder().setPrettyPrinting().create().toJson(report);
            Files.writeString(output.resolve("benchmark.json"), json);
            Files.writeString(output.resolve("index.html"), """
                <!doctype html><meta charset="utf-8"><title>Neptune glacial terrain</title>
                <style>body{background:#101923;color:#eee;font:16px system-ui;margin:24px}img{max-width:96vw;image-rendering:pixelated}p{max-width:90ch}select{padding:8px}</style>
                <h1>Neptune glacial terrain</h1><p>8 km region at 16-block spacing, seed %s. Curved valley paths, U-shaped erosion profiles and shared ice elevations. The section samples Y −2032..+2024 every 8 blocks. Sea level +48. These maps show algorithms in development; Minecraft natural generation, crevasses and surface materials remain unfinished.</p>
                <select id="layer"><option value="glacial_surface">Terrain and ice surface</option><option value="glacial_erosion">Glacial erosion depth</option><option value="glacial_thickness">Ice thickness</option><option value="glacial_flow">Flow direction</option><option value="glacial_section">Terrain cross-section</option></select>
                <p><img id="map" src="glacial_surface.png"></p><p><a href="benchmark.json">Coordinates and measured results</a> · <a href="glacial_section.csv">Raw section samples</a></p>
                <script>layer.onchange=()=>map.src=layer.value+'.png';</script>
                """.formatted(settings.seed()));
            System.out.println(json);
        }
    }

    private static Object section(Path output, GlacialSampler sampler, int centerX, int centerZ, CpuBackend cpu,
                                  ComputeBackend backend, String mode, Measurements metrics) throws Exception {
        int x = Math.max(-125000, Math.min(125000 - 16384, centerX - 8192));
        var batch = sampler.sample(new GridRequest(x, centerZ, 16, 1024, 1));
        verify(batch, cpu, backend, mode, metrics);
        var image = new BufferedImage(1024, 508, BufferedImage.TYPE_INT_RGB);
        int[] original = batch.request().terrain();
        StringBuilder csv = new StringBuilder("x,z,original_y,bed_y,ice_surface_y,speed,flow_x,flow_z,arc_distance,outlet,accumulation_source\n");
        for (int column = 0; column < 1024; column++) {
            int offset = column * 8, bed = batch.result().values()[offset], head = batch.result().values()[offset + 1];
            csv.append(x + column * 16).append(',').append(centerZ).append(',').append(original[column]);
            for (int field = 0; field < 8; field++) { csv.append(',').append(batch.result().values()[offset + field]); }
            csv.append('\n');
            for (int row = 0; row < 508; row++) {
                int y = -2032 + row * 8;
                int color = y <= bed ? 0x867d6d : head != Integer.MIN_VALUE && y <= head ? 0xb6e6ef
                    : y <= Math.max(batch.water()[column], bed < 48 ? 48 : Integer.MIN_VALUE) ? 0x245877 : 0x101923;
                image.setRGB(column, 507 - row, color);
            }
        }
        ImageIO.write(image, "png", output.resolve("glacial_section.png").toFile());
        Files.writeString(output.resolve("glacial_section.csv"), csv);
        return Map.of("grid", batch.request().grid(), "curves", batch.request().curveCount());
    }

    private static void verify(GlacialSampler.Batch batch, CpuBackend cpu, ComputeBackend backend, String mode, Measurements metrics) {
        var reference = cpu.glacial(batch.request());
        int mismatch = Arrays.mismatch(reference.values(), batch.result().values());
        if (mismatch >= 0) { throw new IllegalStateException("Actual-world glacial GPU mismatch at " + mismatch); }
        if (mode.equals("opencl") && !backend.name().startsWith("OpenCL:")) { throw new IllegalStateException("Strict glacier preview requires OpenCL"); }
        metrics.comparedValues += reference.values().length;
        metrics.cpuClassificationMilliseconds += reference.hostMilliseconds();
        metrics.glacialSelectedHostMilliseconds += batch.result().hostMilliseconds();
        metrics.totalSamplingHostMilliseconds += batch.samplingHostMilliseconds();
        metrics.glacialKernelMilliseconds += batch.result().kernelMilliseconds();
        metrics.glacialTransferMilliseconds += batch.result().uploadMilliseconds() + batch.result().downloadMilliseconds();
        metrics.peakGlacialDeviceBytes = Math.max(metrics.peakGlacialDeviceBytes, batch.result().deviceBytes());
    }

    private static final class Measurements {
        long comparedValues, peakGlacialDeviceBytes;
        double cpuClassificationMilliseconds, glacialSelectedHostMilliseconds, totalSamplingHostMilliseconds,
            glacialKernelMilliseconds, glacialTransferMilliseconds;
    }
}
