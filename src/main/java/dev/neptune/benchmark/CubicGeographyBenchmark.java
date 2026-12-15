package dev.neptune.benchmark;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.*;
import dev.neptune.geology.GeologyRequest;
import dev.neptune.glaciation.GlacialDataset;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.LandscapeField;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Actual expanded geographic fields and CPU/device parity; no Minecraft cube or gameplay performance claim. */
public final class CubicGeographyBenchmark {
    private CubicGeographyBenchmark() { }
    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "auto" : args[0];
        Path output = Path.of(args.length < 2 ? "build/cubic-geography-benchmark.json" : args[1]);
        var reports = new ArrayList<Map<String, Object>>(); long checked = 0;
        try (var cpu = new CpuBackend(); var backend = ComputeSelection.open(new ComputeOptions(mode, 0, ComputeOptions.DEFAULT_BUDGET), System.out::println)) {
            requireDevice(mode, backend.name());
            for (long seed : new long[]{1313165396L, 177L, -123456789012345L}) {
                var settings = GenerationSettings.cubicDefaults(seed); long started = System.nanoTime();
                var plan = GeographicPlan.create(settings); double planMs = (System.nanoTime() - started) / 1e6;
                var grid = new GridRequest(-125000, -125000, 512, 489, 489);
                var expected = cpu.geography(plan, grid); var actual = backend.geography(plan, grid);
                exact(expected.values(), actual.values(), "expanded global geography seed=" + seed); checked += actual.values().length;
                var legacy = GeographicPlan.create(GenerationSettings.defaults(seed));
                var small = new GridRequest(-1, -1, 1, 65, 65);
                var oldExpected = cpu.geography(legacy, small); var oldActual = backend.geography(legacy, small);
                exact(oldExpected.values(), oldActual.values(), "legacy kernel branch seed=" + seed); checked += oldActual.values().length;
                int minimum = Integer.MAX_VALUE, maximum = Integer.MIN_VALUE, minX = 0, minZ = 0, maxX = 0, maxZ = 0;
                int ocean = 0, peaks = 0, caps = 0; int[] bands = new int[6];
                for (int cell = 0; cell < 489 * 489; cell++) {
                    int at = cell * GeoField.COUNT, elevation = actual.values()[at];
                    int x = grid.originX() + cell % 489 * 512, z = grid.originZ() + cell / 489 * 512;
                    if (elevation < minimum) { minimum = elevation; minX = x; minZ = z; }
                    if (elevation > maximum) { maximum = elevation; maxX = x; maxZ = z; }
                    if (elevation == settings.maximumTerrainY()) { caps++; }
                    if (elevation > 6000) {
                        peaks++; if (actual.values()[at + GeoField.MOUNTAIN_INFLUENCE.ordinal()] == 0) { throw new AssertionError("Unrelated high peak"); }
                    }
                    if (elevation < settings.seaLevel()) {
                        ocean++; int depth = settings.seaLevel() - elevation;
                        for (int band = 0; band < 6; band++) { if (depth <= settings.ocean().depthBand(band, true)) { bands[band]++; break; } }
                    }
                }
                if (minimum > -9000 || maximum < 7000 || ocean / (double) (489 * 489) < .70 || ocean / (double) (489 * 489) > .80) {
                    throw new AssertionError("Expanded profile misses initial height/coverage gate seed=" + seed + " min=" + minimum + " max=" + maximum + " ocean=" + ocean);
                }
                var landscape = LandscapeDataset.generate(plan, 1024, backend); var reference = LandscapeDataset.generate(plan, 1024, cpu);
                int count = landscape.width() * landscape.height();
                for (var field : LandscapeField.values()) { for (int cell = 0; cell < count; cell++) {
                    if (landscape.value(field, cell) != reference.value(field, cell)) { throw new AssertionError("Expanded landscape mismatch " + field + " at " + cell); }
                    checked++;
                } }
                var glaciers = GlacialDataset.generate(landscape);
                for (int y : new int[]{9040, -10960}) {
                    var volumeGrid = new GridRequest(y > 0 ? maxX : minX, y > 0 ? maxZ : minZ, 1, 16, 16);
                    int[] geo = backend.geography(plan, volumeGrid).values(), columns = new int[256 * GeologyRequest.STRIDE];
                    for (int cell = 0; cell < 256; cell++) {
                        int at = cell * GeologyRequest.STRIDE, from = cell * GeoField.COUNT;
                        columns[at] = geo[from]; columns[at + 1] = settings.seaLevel(); columns[at + 3] = y > 0 ? -250 : 50; columns[at + 4] = 800;
                        columns[at + 5] = geo[from + GeoField.PLATE.ordinal()]; columns[at + 6] = geo[from + GeoField.MOUNTAIN_INFLUENCE.ordinal()];
                        columns[at + 7] = geo[from + GeoField.VOLCANIC_INFLUENCE.ordinal()]; columns[at + 8] = geo[from + GeoField.VOLCANIC_FEATURE.ordinal()];
                        columns[at + 9] = geo[from + GeoField.BOUNDARY.ordinal()]; columns[at + 10] = geo[from + GeoField.CONTINENTALNESS.ordinal()];
                        columns[at + 11] = geo[from + GeoField.OCEAN_REGION.ordinal()];
                    }
                    var request = new GeologyRequest(settings, volumeGrid, columns, y, 16, 1, false);
                    exact(cpu.geology(request).values(), backend.geology(request).values(), "extreme16-cubed geology Y=" + y); checked += request.outputElements();
                }
                var report = new LinkedHashMap<String, Object>(); report.put("seed", seed); report.put("algorithmVersion", plan.algorithmVersion());
                report.put("reliefRevision", GeographicPlan.CUBIC_RELIEF_REVISION);
                report.put("fingerprint", plan.fingerprint()); report.put("planMilliseconds", planMs); report.put("minimumY", minimum); report.put("maximumY", maximum);
                report.put("deepestXZ", new int[]{minX, minZ}); report.put("highestXZ", new int[]{maxX, maxZ}); report.put("oceanFraction", ocean / (double) (489 * 489));
                report.put("oceanDepthBandCounts", bands); report.put("depthBandUpperBounds", new int[]{50, 200, 1000, 4000, 6000, 11000});
                report.put("samplesAboveY6000", peaks); report.put("samplesAtTerrainCeiling", caps);
                report.put("morphology", MorphologyMetrics.measure(plan, grid, actual.values()));
                report.put("cpuGlobalHostMilliseconds", expected.hostMilliseconds()); report.put("selectedGlobalHostMilliseconds", actual.hostMilliseconds());
                report.put("globalKernelMilliseconds", actual.kernelMilliseconds()); report.put("globalTransferMilliseconds", actual.uploadMilliseconds() + actual.downloadMilliseconds());
                report.put("globalDeviceBytes", actual.deviceBytes()); report.put("landscape", landscape.metrics()); report.put("glacialFlow", glaciers.flowMetrics());
                reports.add(report); requireDevice(mode, backend.name()); System.out.println("PASS expanded geography seed=" + seed + " Y=" + minimum + ".." + maximum + " capped=" + caps);
            }
            var result = new LinkedHashMap<String, Object>(); result.put("backend", backend.name()); result.put("checkedValues", checked);
            result.put("mismatches", 0); result.put("seeds", reports);
            result.put("scope", "expanded geographic fields and bounded geology; not generated Minecraft cubes, complete habitats, visual acceptance, FPS or TPS");
            Files.createDirectories(output.toAbsolutePath().getParent()); Files.writeString(output, new GsonBuilder().setPrettyPrinting().create().toJson(result));
        }
    }
    private static void exact(int[] expected, int[] actual, String scope) {
        int mismatch = Arrays.mismatch(expected, actual); if (mismatch >= 0) { throw new AssertionError(scope + " mismatch index=" + mismatch); }
    }
    private static void requireDevice(String mode, String name) {
        if (mode.equals("opencl") && !name.startsWith("OpenCL:")) { throw new IllegalStateException("An actual OpenCL device is required: " + name); }
    }
}
