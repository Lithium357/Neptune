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
                long runoff = 0;
                for (int cell = 0; cell < count; cell++) {
                    int receiver = dataset.value(LandscapeField.RECEIVER, cell);
                    int elevation = dataset.value(LandscapeField.BASE_ELEVATION, cell) + dataset.value(LandscapeField.THERMAL_DELTA, cell);
                    int rain = dataset.value(LandscapeField.PRECIPITATION, cell);
                    maximumHeight = Math.max(maximumHeight, elevation);
                    if (rain < 30 || rain > 5000 || dataset.value(LandscapeField.SPILL_HEIGHT, cell) < elevation) {
                        throw new IllegalStateException("Invalid climate/spill height");
                    }
                    if (elevation > plan.settings().seaLevel()) {
                        runoff += Math.max(1, rain / 100);
                        if (rain > 1000) { wetLand++; }
                        if (rain < 400) { dryLand++; }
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
                var report = new LinkedHashMap<String, Object>();
                report.put("seed", seed);
                report.put("fingerprint", plan.fingerprint());
                report.put("cells", count);
                report.put("maximumSampledElevation", maximumHeight);
                report.put("maximumAboveSea", maximumHeight - plan.settings().seaLevel());
                report.put("wetLandSamplesOver1000mm", wetLand);
                report.put("dryLandSamplesUnder400mm", dryLand);
                report.put("metrics", dataset.metrics());
                reports.add(report);
                System.out.println("PASS acyclic drainage, downstream water/accumulation and runoff conservation seed=" + seed);
            }
        }
        System.out.println(new GsonBuilder().setPrettyPrinting().create().toJson(reports));
    }
}
