package dev.neptune.benchmark;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.LandscapeField;

import java.util.ArrayList;
import java.util.LinkedHashMap;

public final class LandscapeQualityBenchmark {
    private LandscapeQualityBenchmark() {
    }

    public static void main(String[] arguments) throws Exception {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        var reports = new ArrayList<Object>();
        try (var backend = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println)) {
            if (mode.equals("opencl") && !backend.name().startsWith("OpenCL:")) {
                throw new IllegalStateException("Strict landscape gate requires OpenCL");
            }
            for (long seed : new long[]{1313165396, 0, -1}) {
                var plan = GeographicPlan.create(GenerationSettings.defaults(seed));
                var dataset = LandscapeDataset.generate(plan, 256, backend);
                if (mode.equals("opencl") && !backend.name().startsWith("OpenCL:")) {
                    throw new IllegalStateException("Strict landscape gate cannot count runtime CPU fallback as acceleration");
                }
                int count = dataset.width() * dataset.height();
                byte[] state = new byte[count];
                int maximumHeight = Integer.MIN_VALUE;
                int wetLand = 0;
                int dryLand = 0;
                var biomeCounts = new java.util.TreeMap<String, Integer>();
                int minimumWarmLandRain = Integer.MAX_VALUE;
                int maximumDryLandTemperature = Integer.MIN_VALUE;
                int subtropicalDryLand = 0;
                long runoff = 0;
                for (int cell = 0; cell < count; cell++) {
                    int receiver = dataset.value(LandscapeField.RECEIVER, cell);
                    int elevation = dataset.value(LandscapeField.BASE_ELEVATION, cell) + dataset.value(LandscapeField.THERMAL_DELTA, cell);
                    int rain = dataset.value(LandscapeField.PRECIPITATION, cell);
                    int temperature = dataset.value(LandscapeField.TEMPERATURE, cell);
                    var biome = dev.neptune.landscape.LandscapeBiome.values()[dataset.value(LandscapeField.BIOME, cell)];
                    biomeCounts.merge(biome.name(), 1, Integer::sum);
                    maximumHeight = Math.max(maximumHeight, elevation);
                    if (rain < 30 || rain > 5000 || dataset.value(LandscapeField.SPILL_HEIGHT, cell) < elevation) {
                        throw new IllegalStateException("Invalid climate/spill height");
                    }
                    if (elevation > plan.settings().seaLevel()) {
                        runoff += Math.max(1, rain / 100);
                        if (rain > 1000) { wetLand++; }
                        if (rain < 400) { dryLand++; }
                        if (temperature > 210) { minimumWarmLandRain = Math.min(minimumWarmLandRain, rain); }
                        if (rain < 300) { maximumDryLandTemperature = Math.max(maximumDryLandTemperature, temperature); }
                        if (temperature > 120 && rain < 400 && elevation < plan.settings().seaLevel() + 900
                            && dataset.value(LandscapeField.ROUGHNESS, cell) < 400) { subtropicalDryLand++; }
                    }
                    if (receiver >= 0) {
                        if (Math.abs(receiver % dataset.width() - cell % dataset.width()) > 1
                            || Math.abs(receiver / dataset.width() - cell / dataset.width()) > 1
                            || dataset.value(LandscapeField.SPILL_HEIGHT, receiver) > dataset.value(LandscapeField.SPILL_HEIGHT, cell)
                            || dataset.value(LandscapeField.CHANNEL_WATER, receiver) > dataset.value(LandscapeField.CHANNEL_WATER, cell)
                            || dataset.value(LandscapeField.ACCUMULATION, receiver) < dataset.value(LandscapeField.ACCUMULATION, cell)) {
                            throw new IllegalStateException("Drainage locality, direction or accumulation violation");
                        }
                    }
                    if (state[cell] == 0) {
                        int current = cell;
                        while (current >= 0 && state[current] == 0) {
                            state[current] = 1;
                            current = dataset.value(LandscapeField.RECEIVER, current);
                        }
                        if (current >= 0 && state[current] == 1) {
                            throw new IllegalStateException("Drainage cycle");
                        }
                        current = cell;
                        while (current >= 0 && state[current] == 1) {
                            state[current] = 2;
                            current = dataset.value(LandscapeField.RECEIVER, current);
                        }
                    }
                }
                if (runoff != dataset.metrics().outletRunoff() || wetLand == 0 || dryLand == 0
                    || dataset.metrics().riverCells() < 100 || dataset.metrics().lakeCells() == 0) {
                    throw new IllegalStateException("Global runoff or landscape diversity gate failed");
                }
                java.util.Arrays.fill(state, (byte) 0);
                int[] queue = new int[count];
                int longestMountainSpan = 0;
                int majorMountainComponents = 0;
                for (int start = 0; start < count; start++) {
                    if (state[start] != 0 || dataset.value(LandscapeField.BASE_ELEVATION, start) < plan.settings().seaLevel() + 900) { continue; }
                    int head = 0;
                    int tail = 1;
                    queue[0] = start;
                    state[start] = 1;
                    int minX = start % dataset.width();
                    int maxX = minX;
                    int minZ = start / dataset.width();
                    int maxZ = minZ;
                    while (head < tail) {
                        int cell = queue[head++];
                        int x = cell % dataset.width();
                        int z = cell / dataset.width();
                        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                        minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
                        for (int dz = -1; dz <= 1; dz++) {
                            for (int dx = -1; dx <= 1; dx++) {
                                int nx = x + dx;
                                int nz = z + dz;
                                if (nx < 0 || nz < 0 || nx >= dataset.width() || nz >= dataset.height()) { continue; }
                                int neighbor = nz * dataset.width() + nx;
                                if (state[neighbor] == 0 && dataset.value(LandscapeField.BASE_ELEVATION, neighbor) >= plan.settings().seaLevel() + 900) {
                                    state[neighbor] = 1;
                                    queue[tail++] = neighbor;
                                }
                            }
                        }
                    }
                    int span = Math.max(maxX - minX, maxZ - minZ) * dataset.spacing();
                    longestMountainSpan = Math.max(longestMountainSpan, span);
                    if (span >= 20000) { majorMountainComponents++; }
                }
                if (longestMountainSpan < 20000 || maximumHeight < plan.settings().seaLevel() + 1850) {
                    throw new IllegalStateException("Mountain belts lack required scale/height on benchmark seed");
                }
                for (var habitat : new String[]{"DESERT", "JUNGLE", "TAIGA", "DEEP_OCEAN"}) {
                    if (biomeCounts.getOrDefault(habitat, 0) < 100) {
                        throw new IllegalStateException("Required habitat lacks coverage on benchmark seed: " + habitat);
                    }
                }
                var report = new LinkedHashMap<String, Object>();
                report.put("seed", seed);
                report.put("fingerprint", plan.fingerprint());
                report.put("cells", count);
                report.put("maximumSampledElevation", maximumHeight);
                report.put("maximumAboveSea", maximumHeight - plan.settings().seaLevel());
                report.put("wetLandSamplesOver1000mm", wetLand);
                report.put("dryLandSamplesUnder400mm", dryLand);
                report.put("biomeCounts", biomeCounts);
                report.put("minimumRainOnLandWarmerThan21C", minimumWarmLandRain == Integer.MAX_VALUE ? null : minimumWarmLandRain);
                report.put("maximumTemperatureOnLandDrierThan300mm", maximumDryLandTemperature == Integer.MIN_VALUE ? null : maximumDryLandTemperature);
                report.put("subtropicalDryLandSamples", subtropicalDryLand);
                report.put("longestConnectedHighMountainSpanBlocks", longestMountainSpan);
                report.put("mountainComponentsSpanning20km", majorMountainComponents);
                report.put("metrics", dataset.metrics());
                reports.add(report);
                System.out.println("PASS acyclic drainage, downstream water/accumulation and runoff conservation seed=" + seed);
            }
        }
        System.out.println(new GsonBuilder().setPrettyPrinting().create().toJson(reports));
    }
}
