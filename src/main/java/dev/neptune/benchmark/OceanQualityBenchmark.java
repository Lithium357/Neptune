package dev.neptune.benchmark;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

public final class OceanQualityBenchmark {
    private OceanQualityBenchmark() {
    }

    public static void main(String[] arguments) {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        var reports = new ArrayList<Map<String, Object>>();
        try (var backend = ComputeSelection.open(new ComputeOptions(mode, 0, ComputeOptions.DEFAULT_BUDGET), System.out::println)) {
            for (long seed : new long[]{1313165396L, 0, -1}) {
                var settings = GenerationSettings.defaults(seed);
                var plan = GeographicPlan.create(settings);
                int spacing = 256;
                int side = (settings.width() + spacing - 1) / spacing;
                int[] data = new int[side * side * GeoField.COUNT];
                for (int row = 0; row < side; row += 64) {
                    int rows = Math.min(64, side - row);
                    var request = new GridRequest(-settings.width() / 2, -settings.length() / 2 + row * spacing,
                        spacing, side, rows);
                    int[] values = backend.geography(plan, request).values();
                    System.arraycopy(values, 0, data, row * side * GeoField.COUNT, values.length);
                }
                if (mode.equals("opencl") && !backend.name().startsWith("OpenCL:")) {
                    throw new IllegalStateException("Ocean quality requires actual GPU execution when requested");
                }
                long ocean = 0;
                long[] bands = new long[6];
                long[] regions = new long[10];
                int maximumDepth = 0;
                int deep = 0;
                int nonTectonicDeep = 0;
                int lakePixels = 0;
                boolean[] visited = new boolean[side * side];
                for (int index = 0; index < side * side; index++) {
                    int offset = index * GeoField.COUNT;
                    int depth = data[offset + GeoField.OCEAN_DEPTH.ordinal()];
                    int water = data[offset + GeoField.WATER_LEVEL.ordinal()];
                    if (water > settings.seaLevel() && water > data[offset]) {
                        lakePixels++;
                    }
                    if (depth > 0) {
                        ocean++;
                        maximumDepth = Math.max(maximumDepth, depth);
                        int band = depth <= 50 ? 0 : depth <= 200 ? 1 : depth <= 400 ? 2 : depth <= 800 ? 3 : depth <= 1400 ? 4 : 5;
                        bands[band]++;
                        regions[data[offset + GeoField.OCEAN_REGION.ordinal()]]++;
                    }
                    if (depth > 1400) {
                        deep++;
                        if (data[offset + GeoField.TRENCH_INFLUENCE.ordinal()] < 650) {
                            nonTectonicDeep++;
                        }
                    }
                    visited[index] = depth <= 1400;
                }
                int[] queue = new int[side * side];
                int longTrenchPixels = 0;
                int longTrenches = 0;
                int longestSpan = 0;
                for (int start = 0; start < visited.length; start++) {
                    if (visited[start]) {
                        continue;
                    }
                    int head = 0;
                    int tail = 1;
                    int minX = side;
                    int minZ = side;
                    int maxX = 0;
                    int maxZ = 0;
                    queue[0] = start;
                    visited[start] = true;
                    while (head < tail) {
                        int point = queue[head++];
                        int x = point % side;
                        int z = point / side;
                        minX = Math.min(minX, x);
                        maxX = Math.max(maxX, x);
                        minZ = Math.min(minZ, z);
                        maxZ = Math.max(maxZ, z);
                        for (int dz = -1; dz <= 1; dz++) {
                            for (int dx = -1; dx <= 1; dx++) {
                                int nx = x + dx;
                                int nz = z + dz;
                                if (nx >= 0 && nz >= 0 && nx < side && nz < side && !visited[nz * side + nx]) {
                                    visited[nz * side + nx] = true;
                                    queue[tail++] = nz * side + nx;
                                }
                            }
                        }
                    }
                    int span = Math.max(maxX - minX + 1, maxZ - minZ + 1) * spacing;
                    longestSpan = Math.max(longestSpan, span);
                    double elongation = span * (double) span / (tail * (double) spacing * spacing);
                    if (span >= 20000 && elongation >= 6) {
                        longTrenches++;
                        longTrenchPixels += tail;
                    }
                }
                double[] fractions = new double[6];
                int[] targets = settings.ocean().packed();
                for (int band = 0; band < 6; band++) {
                    fractions[band] = bands[band] / (double) ocean;
                    if (Math.abs(fractions[band] - targets[band] / 1000.0) > (band == 5 ? 0.015 : 0.05)) {
                        throw new AssertionError("Ocean depth band differs substantially from target: seed=" + seed
                            + " band=" + band + " fraction=" + fractions[band]);
                    }
                }
                if (maximumDepth < 1800 || maximumDepth > settings.ocean().maximumDepth()
                    || nonTectonicDeep > deep / 20 || longTrenches == 0 || longTrenchPixels < deep * 0.60
                    || regions[6] == 0 || regions[7] == 0 || regions[8] == 0 || regions[9] == 0) {
                    throw new AssertionError("Ocean feature quality failed seed=" + seed + " maxDepth=" + maximumDepth
                        + " nonTectonicDeep=" + nonTectonicDeep + " deep=" + deep + " longTrenches=" + longTrenches
                        + " connectedDeep=" + longTrenchPixels);
                }
                Map<String, Object> report = new LinkedHashMap<>();
                report.put("seed", seed);
                report.put("fingerprint", plan.fingerprint());
                report.put("sampleSpacing", spacing);
                report.put("oceanFraction", ocean / (double) (side * side));
                report.put("depthBandFractions", fractions);
                report.put("maximumDepth", maximumDepth);
                report.put("oceanRegionSamples", regions);
                report.put("deepSamplesOver1400", deep);
                report.put("nonConvergentDeepSamples", nonTectonicDeep);
                report.put("longConnectedTrenches", longTrenches);
                report.put("longestDeepComponentSpanBlocks", longestSpan);
                report.put("deepSamplesInLongTrenches", longTrenchPixels);
                report.put("aboveSeaCalderaLakeSamples", lakePixels);
                report.put("volcanicCones", plan.packed()[9]);
                report.put("canyonSegments", plan.packed()[10]);
                reports.add(report);
                System.out.println("PASS ocean depth distribution and connected tectonic trenches seed=" + seed);
            }
        }
        System.out.println(new GsonBuilder().setPrettyPrinting().create().toJson(reports));
    }
}
