package dev.neptune.benchmark;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import dev.neptune.glaciation.GlacialDataset;
import dev.neptune.glaciation.GlacialRequest;
import dev.neptune.glaciation.GlacialSampler;
import dev.neptune.glaciation.GlacialStore;
import dev.neptune.landscape.LandscapeStore;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

public final class GlacialQualityBenchmark {
    private GlacialQualityBenchmark() { }

    public static void main(String[] arguments) throws Exception {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        Path output = Path.of(arguments.length < 2 ? "build/glacial-quality" : arguments[1]);
        Path landscapes = Path.of(arguments.length < 3 ? "build/glacial-network" : arguments[2]);
        Files.createDirectories(output);
        var reports = new ArrayList<Object>();
        try (var backend = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println); var cpu = new CpuBackend()) {
            for (long seed : new long[]{1313165396, 0, -1}) {
                var landscape = LandscapeStore.open(landscapes.resolve("landscape-" + seed + ".npl.gz"), GeographicPlan.create(GenerationSettings.defaults(seed)), 256, backend);
                var path = output.resolve("ice-" + seed + ".npi.gz");
                var original = GlacialStore.open(path, landscape);
                var restored = GlacialStore.open(path, landscape);
                int anchor = -1, largest = -1, icyHeads = 0;
                long persisted = 0;
                for (int cell = 0; cell < landscape.width() * landscape.height(); cell++) {
                    for (int field = 0; field < GlacialDataset.FIELDS; field++) {
                        if (original.value(field, cell) != restored.value(field, cell)) { throw new IllegalStateException("Glacial persistence mismatch"); }
                        persisted++;
                    }
                    int next = restored.value(GlacialDataset.RECEIVER, cell);
                    if (next >= 0 && restored.value(GlacialDataset.WIDTH, cell) > 0) {
                        if (restored.value(GlacialDataset.HEAD, cell) < restored.value(GlacialDataset.HEAD, next)) { throw new IllegalStateException("Ice head climbs downstream"); }
                        icyHeads++;
                        if (restored.value(GlacialDataset.SOURCE, cell) == 0 && restored.value(GlacialDataset.WIDTH, cell) > largest) {
                            largest = restored.value(GlacialDataset.WIDTH, cell); anchor = cell;
                        }
                    }
                }
                if (anchor < 0) { throw new IllegalStateException("No glacier tongue to test"); }
                int cx = Math.max(-124480, Math.min(124480, -125000 + anchor % landscape.width() * 256));
                int cz = Math.max(-124480, Math.min(124480, -125000 + anchor / landscape.width() * 256));
                var sampler = new GlacialSampler(restored, null, backend);
                var batch = sampler.sample(new GridRequest(cx - 512, cz - 512, 16, 65, 65));
                int[] reference = cpu.glacial(batch.request()).values();
                if (!Arrays.equals(reference, batch.result().values())) { throw new IllegalStateException("Actual-world glacial CPU/GPU mismatch"); }
                long shared = 0;
                for (int dz = 1; dz >= 0; dz--) {
                    for (int dx = 1; dx >= 0; dx--) {
                        var split = sampler.sample(new GridRequest(cx - 512 + dx * 512, cz - 512 + dz * 512, 16, 33, 33));
                        for (int z = 0; z < 33; z++) {
                            for (int x = 0; x < 33; x++) {
                                for (int field = 0; field < 8; field++) {
                                    if (split.result().values()[(z * 33 + x) * 8 + field]
                                        != reference[((dz * 32 + z) * 65 + dx * 32 + x) * 8 + field]) {
                                        throw new IllegalStateException("Glacial shared-region/order seam");
                                    }
                                    shared++;
                                }
                            }
                        }
                    }
                }
                int ice = 0, changed = 0;
                int[] terrain = batch.request().terrain();
                for (int cell = 0; cell < terrain.length; cell++) {
                    int bed = reference[cell * 8], head = reference[cell * 8 + GlacialRequest.ICE_SURFACE];
                    if (bed > terrain[cell] || terrain[cell] - bed > 256 || head != Integer.MIN_VALUE && (head <= bed || head > 2015)) {
                        throw new IllegalStateException("Glacial terrain/ice bounds failed");
                    }
                    if (bed < terrain[cell]) { changed++; }
                    if (head != Integer.MIN_VALUE) { ice++; }
                }
                if (ice == 0 || changed == 0) { throw new IllegalStateException("Expected actual ice and glacial erosion"); }
                if (mode.equals("opencl") && !backend.name().startsWith("OpenCL:")) { throw new IllegalStateException("Strict GPU gate failed"); }
                reports.add(Map.of("seed", seed, "persistedValues", persisted, "nonAscendingIceEdges", icyHeads,
                    "cpuGpuValues", reference.length, "sharedBatchValues", shared, "iceSamples", ice,
                    "erodedSamples", changed, "snapshotBytes", Files.size(path), "kernelMilliseconds", batch.result().kernelMilliseconds()));
            }
        }
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(Map.of("glacialDatasetVersion", GlacialDataset.VERSION,
            "worlds", reports, "caveat", "Standalone shared glacier geometry/persistence, not actual Minecraft natural-generation or performance acceptance."));
        Files.writeString(output.resolve("benchmark.json"), json);
        System.out.println(json);
    }
}
