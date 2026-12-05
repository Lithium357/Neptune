package dev.neptune.preview;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import dev.neptune.geology.GeologicalMaterial;
import dev.neptune.geology.GeologyReference;
import dev.neptune.geology.GeologyRequest;
import dev.neptune.geology.GeologySampler;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.LandscapeField;
import dev.neptune.landscape.LandscapeStore;
import dev.neptune.landscape.RegionalSettings;
import dev.neptune.landscape.RegionalTerrainStore;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** Bounded real-landscape geological maps and full-height sections, with reference verification. */
public final class GeologyPreview {
    private GeologyPreview() { }

    public static void main(String[] arguments) throws Exception {
        Map<String, String> options = new LinkedHashMap<>();
        for (int at = 0; at < arguments.length; at += 2) {
            if (at + 1 == arguments.length || !arguments[at].startsWith("--")) {
                throw new IllegalArgumentException("Use --name value arguments");
            }
            options.put(arguments[at].substring(2), arguments[at + 1]);
        }
        Path output = Path.of(options.getOrDefault("output", "build/geology-preview"));
        Files.createDirectories(output);
        long seed = Long.parseLong(options.getOrDefault("seed", "1313165396"));
        var plan = GeographicPlan.create(GenerationSettings.defaults(seed));
        Path dataset = Path.of(options.getOrDefault("dataset", output.resolve("landscape.npl.gz").toString()));
        var report = new LinkedHashMap<String, Object>();
        report.put("seed", seed);
        report.put("geographicFingerprint", plan.fingerprint());
        report.put("geologyVersion", GeologyReference.VERSION);
        report.put("landscapeVersion", LandscapeDataset.VERSION);
        report.put("worldSettings", plan.settings());
        report.put("sectionVerticalSpacing", 8);
        report.put("sectionHorizontalSpacing", 16);
        report.put("caveat", "Standalone lithology on terrain; Minecraft placement and survival integration remain Milestone 6 work. Water is a section overlay, not a geological material. No caves or ores in these sections.");
        long start = System.nanoTime();
        String mode = options.getOrDefault("backend", "auto");
        try (var backend = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println);
             var cpu = new CpuBackend()) {
            var landscape = LandscapeStore.open(dataset, plan, 256, backend);
            var metrics = new Measurements();
            var global = new GeologySampler(landscape, null, backend);
            var surface = new BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB);
            var buried = new BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB);
            int globalSpacing = plan.settings().width() / 512;
            int globalZSpacing = plan.settings().length() / 512;
            if (globalSpacing != globalZSpacing) {
                throw new IllegalArgumentException("Preview currently requires square horizontal settings");
            }
            int basinX = 0, basinZ = 0, volcanicX = 0, volcanicZ = 0;
            int basinScore = Integer.MIN_VALUE, volcanicScore = Integer.MIN_VALUE;
            long[] histogram = new long[GeologicalMaterial.values().length];
            for (int row = 0; row < 512; row += 16) {
                var batch = global.sample(new GridRequest(-plan.settings().width() / 2,
                    -plan.settings().length() / 2 + row * globalSpacing, globalSpacing, 512, 16), 0, 2, 128, true);
                verify(batch, cpu, backend, mode, metrics);
                int[] columns = batch.request().columns();
                for (int index = 0; index < batch.request().columnCount(); index++) {
                    int column = index * GeologyRequest.STRIDE;
                    int x = index % 512, z = row + index / 512;
                    int top = batch.materials()[index];
                    int bottom = batch.materials()[batch.request().columnCount() + index];
                    surface.setRGB(x, z, GeologicalMaterial.values()[top].color());
                    buried.setRGB(x, z, GeologicalMaterial.values()[bottom].color());
                    histogram[top]++;
                    if (columns[column] > plan.settings().seaLevel() && columns[column] < 500
                        && columns[column + GeologyRequest.MOUNTAIN] < 400
                        && columns[column + GeologyRequest.VOLCANIC] < 500 && columns[column + GeologyRequest.VOLCANIC_FEATURE] == 0
                        && columns[column + GeologyRequest.PRECIPITATION] > basinScore) {
                        basinScore = columns[column + GeologyRequest.PRECIPITATION];
                        basinX = batch.request().grid().originX() + x * globalSpacing;
                        basinZ = batch.request().grid().originZ() + index / 512 * globalSpacing;
                    }
                    int volcanic = columns[column + GeologyRequest.VOLCANIC]
                        + columns[column + GeologyRequest.VOLCANIC_FEATURE] * 1000;
                    if (volcanic > volcanicScore) {
                        volcanicScore = volcanic;
                        volcanicX = batch.request().grid().originX() + x * globalSpacing;
                        volcanicZ = batch.request().grid().originZ() + index / 512 * globalSpacing;
                    }
                }
            }
            ImageIO.write(surface, "png", output.resolve("surface_geology.png").toFile());
            ImageIO.write(buried, "png", output.resolve("geology_depth_128.png").toFile());
            var legend = new LinkedHashMap<String, Object>();
            for (var material : GeologicalMaterial.values()) {
                legend.put(material.name(), Map.of("id", material.ordinal(), "block", material.blockId(),
                    "color", String.format("#%06x", material.color()), "surfaceSamples", histogram[material.ordinal()]));
            }
            report.put("materials", legend);
            report.put("globalGrid", new GridRequest(-plan.settings().width() / 2, -plan.settings().length() / 2, globalSpacing, 512, 512));
            int peak = 0;
            for (int cell = 1; cell < landscape.width() * landscape.height(); cell++) {
                if (landscape.value(LandscapeField.BASE_ELEVATION, cell) > landscape.value(LandscapeField.BASE_ELEVATION, peak)) { peak = cell; }
            }
            int peakX = -plan.settings().width() / 2 + peak % landscape.width() * landscape.spacing();
            int peakZ = -plan.settings().length() / 2 + peak / landscape.width() * landscape.spacing();
            var sections = new LinkedHashMap<String, Object>();
            try (var regional = new RegionalTerrainStore(Path.of(options.getOrDefault("regionalDataset", output.resolve("regional").toString())),
                landscape, RegionalSettings.defaults(), backend)) {
                var sampler = new GeologySampler(landscape, regional, backend);
                sections.put("mountain_section", section(output, "mountain_section", peakX, peakZ, sampler, cpu, backend, mode, metrics));
                sections.put("basin_section", section(output, "basin_section", basinX, basinZ, sampler, cpu, backend, mode, metrics));
                sections.put("volcanic_section", section(output, "volcanic_section", volcanicX, volcanicZ, sampler, cpu, backend, mode, metrics));
                report.put("regionalMetrics", regional.metrics());
            }
            report.put("sections", sections);
            report.put("backend", backend.name());
            report.put("measurements", metrics);
            report.put("elapsedMilliseconds", (System.nanoTime() - start) / 1e6);
            report.put("heapUsedAfterBytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
            report.put("memoryCaveat", "Post-run Java heap and observed kernel buffers, not total process/driver peak memory");
            String json = new GsonBuilder().setPrettyPrinting().create().toJson(report);
            Files.writeString(output.resolve("benchmark.json"), json);
            StringBuilder entries = new StringBuilder();
            for (var material : GeologicalMaterial.values()) {
                entries.append("<span style='display:inline-block;margin:6px'><i style='display:inline-block;width:18px;height:18px;background:#")
                    .append(String.format("%06x", material.color())).append("'></i> ").append(material.blockId()).append("</span>");
            }
            Files.writeString(output.resolve("index.html"), """
                <!doctype html><meta charset="utf-8"><title>Neptune geology</title>
                <style>body{background:#101923;color:#eee;font:16px system-ui;margin:24px}img{max-width:96vw;image-rendering:pixelated}p{max-width:90ch}select{padding:8px}</style>
                <h1>Neptune geological formations</h1><p>Seed %s. Surface maps include exposed seabed lithology; sections show terrain and water. Sections span 16384 blocks horizontally and Y −2032 to +2024 at 8-block vertical samples. Sea level is +48. No caves or ores are shown. Minecraft geographic generation remains in development.</p>
                <select id="layer"><option value="surface_geology">Surface lithology</option><option value="geology_depth_128">128 blocks below local surface</option><option value="mountain_section">Mountain section</option><option value="basin_section">Sedimentary basin section</option><option value="volcanic_section">Volcanic region section</option></select>
                <p><img id="map" src="surface_geology.png"></p><div>%s</div><p>Section coordinates, version identifiers and actual CPU/GPU measurements: <a href="benchmark.json">benchmark.json</a>. Gzipped section snapshots retain raw context and material IDs for reproduction.</p>
                <script>layer.onchange=()=>map.src=layer.value+'.png';</script>
                """.formatted(seed, entries));
            System.out.println(json);
        }
    }

    private static Object section(Path output, String name, int centerX, int centerZ, GeologySampler sampler, CpuBackend cpu,
                                  ComputeBackend backend, String mode, Measurements metrics) throws Exception {
        int x = Math.max(-125000, Math.min(125000 - 1024 * 16, centerX - 512 * 16));
        var batch = sampler.sample(new GridRequest(x, centerZ, 16, 1024, 1), -2032, 508, 8, false);
        verify(batch, cpu, backend, mode, metrics);
        // Chunk-sized and reversed-order requests must match the large batch at their shared coordinates.
        long orderChecks = 0;
        for (int column = 1008; column >= 0; column -= 16) {
            var slice = sampler.sample(new GridRequest(x + column * 16, centerZ, 16, 16, 1), -2032, 508, 8, false);
            for (int level = 0; level < 508; level++) {
                for (int dx = 0; dx < 16; dx++) {
                    if (slice.materials()[level * 16 + dx] != batch.materials()[level * 1024 + column + dx]) {
                        throw new IllegalStateException("Geological batch/order seam at " + (column + dx) + "," + level);
                    }
                    orderChecks++;
                }
            }
        }
        int[] columns = batch.request().columns();
        var image = new BufferedImage(1024, 508, BufferedImage.TYPE_INT_RGB);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int level = 0; level < 508; level++) {
            int y = -2032 + level * 8;
            for (int column = 0; column < 1024; column++) {
                int material = batch.materials()[level * 1024 + column];
                digest.update((byte) material);
                int color = GeologicalMaterial.values()[material].color();
                if (material == GeologicalMaterial.AIR.ordinal() && y <= columns[column * GeologyRequest.STRIDE + GeologyRequest.WATER]) { color = 0x245877; }
                image.setRGB(column, 507 - level, color);
            }
        }
        ImageIO.write(image, "png", output.resolve(name + ".png").toFile());
        Path snapshot = output.resolve(name + ".npgeo.gz");
        try (var out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(snapshot))))) {
            out.writeInt(0x4e504731); out.writeInt(GeologyReference.VERSION);
            out.writeUTF(batch.request().settings().toString());
            out.writeInt(x); out.writeInt(centerZ); out.writeInt(16); out.writeInt(1024);
            out.writeInt(-2032); out.writeInt(508); out.writeInt(8);
            out.writeInt(GeologyRequest.STRIDE);
            for (int value : columns) { out.writeInt(value); }
            for (int value : batch.materials()) { out.writeByte(value); }
        }
        return Map.of("grid", batch.request().grid(), "materialSha256", HexFormat.of().formatHex(digest.digest()),
            "comparedInReversedBatches", orderChecks, "snapshotBytes", Files.size(snapshot), "metrics", batch.metrics());
    }

    private static void verify(GeologySampler.Batch batch, CpuBackend cpu, ComputeBackend backend, String mode, Measurements metrics) {
        var reference = cpu.geology(batch.request());
        int mismatch = Arrays.mismatch(reference.values(), batch.materials());
        if (mismatch >= 0) { throw new IllegalStateException("Actual-world geological GPU mismatch at " + mismatch); }
        if (mode.equals("opencl") && !backend.name().startsWith("OpenCL:")) { throw new IllegalStateException("Strict geology preview requires OpenCL"); }
        metrics.comparedValues += batch.materials().length;
        metrics.referenceHostMilliseconds += reference.hostMilliseconds();
        metrics.selectedSamplingHostMilliseconds += batch.metrics().hostMilliseconds();
        metrics.kernelMilliseconds += batch.metrics().kernelMilliseconds();
        metrics.transferMilliseconds += batch.metrics().transferMilliseconds();
        metrics.peakDeviceBytes = Math.max(metrics.peakDeviceBytes, batch.metrics().peakDeviceBytes());
    }

    private static final class Measurements {
        long comparedValues;
        double referenceHostMilliseconds;
        double selectedSamplingHostMilliseconds;
        double kernelMilliseconds;
        double transferMilliseconds;
        long peakDeviceBytes;
    }
}
