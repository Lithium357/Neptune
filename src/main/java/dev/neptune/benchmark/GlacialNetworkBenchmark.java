package dev.neptune.benchmark;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.glaciation.IceFlowNetwork;
import dev.neptune.landscape.LandscapeField;
import dev.neptune.landscape.LandscapeStore;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;

public final class GlacialNetworkBenchmark {
    private GlacialNetworkBenchmark() { }

    public static void main(String[] arguments) throws Exception {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        Path output = Path.of(arguments.length < 2 ? "build/glacial-network" : arguments[1]);
        Files.createDirectories(output);
        var reports = new ArrayList<Object>();
        try (var backend = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println)) {
            for (long seed : new long[]{1313165396, 0, -1}) {
                var settings = GenerationSettings.defaults(seed);
                var landscape = LandscapeStore.open(output.resolve("landscape-" + seed + ".npl.gz"), GeographicPlan.create(settings), 256, backend);
                int count = landscape.width() * landscape.height();
                int[] elevation = new int[count], temperature = new int[count], rain = new int[count];
                for (int cell = 0; cell < count; cell++) {
                    elevation[cell] = landscape.value(LandscapeField.BASE_ELEVATION, cell) + landscape.value(LandscapeField.THERMAL_DELTA, cell);
                    temperature[cell] = landscape.value(LandscapeField.TEMPERATURE, cell);
                    rain[cell] = landscape.value(LandscapeField.PRECIPITATION, cell);
                }
                var ice = IceFlowNetwork.calculate(landscape.width(), landscape.height(), 256, settings.seaLevel(), elevation, temperature, rain,
                    settings.workingMiB() * 1048576L);
                var repeat = IceFlowNetwork.calculate(landscape.width(), landscape.height(), 256, settings.seaLevel(), elevation, temperature, rain,
                    settings.workingMiB() * 1048576L);
                int downhillEdges = 0, warmTongueCells = 0;
                var coverage = new BufferedImage(landscape.width(), landscape.height(), BufferedImage.TYPE_INT_RGB);
                var flow = new BufferedImage(landscape.width(), landscape.height(), BufferedImage.TYPE_INT_RGB);
                for (int cell = 0; cell < count; cell++) {
                    if (ice.receiver(cell) != repeat.receiver(cell) || ice.source(cell) != repeat.source(cell) || ice.flux(cell) != repeat.flux(cell)
                        || ice.thickness(cell) != repeat.thickness(cell) || ice.erosion(cell) != repeat.erosion(cell) || ice.speed(cell) != repeat.speed(cell)) {
                        throw new IllegalStateException("Ice field determinism failure");
                    }
                    int next = ice.receiver(cell);
                    if (next >= 0) {
                        if (elevation[next] >= elevation[cell]) { throw new IllegalStateException("Ice flowed uphill"); }
                        downhillEdges++;
                    }
                    if (ice.thickness(cell) > 0 && ice.source(cell) == 0) { warmTongueCells++; }
                    int color = elevation[cell] <= settings.seaLevel() ? 0x17374e : 0x5b6750;
                    if (ice.thickness(cell) > 0) {
                        int brightness = 130 + ice.thickness(cell) * 125 / 192;
                        color = (brightness * 3 / 4) << 16 | brightness << 8 | 255;
                    }
                    coverage.setRGB(cell % landscape.width(), cell / landscape.width(), color);
                    float direction = next < 0 ? 0 : (float) (Math.atan2(next / landscape.width() - cell / landscape.width(),
                        next % landscape.width() - cell % landscape.width()) / (Math.PI * 2) + 0.5);
                    flow.setRGB(cell % landscape.width(), cell / landscape.width(), ice.thickness(cell) == 0 ? 0x101923
                        : Color.HSBtoRGB(direction, 0.75f, 0.35f + ice.speed(cell) / 1600f));
                }
                if (ice.metrics().icyCells() == 0 || ice.metrics().accumulationCells() == 0 || warmTongueCells == 0) {
                    throw new IllegalStateException("Expected real-world accumulation and ablation zones");
                }
                ImageIO.write(coverage, "png", output.resolve("ice-budget-" + seed + ".png").toFile());
                ImageIO.write(flow, "png", output.resolve("flow-direction-" + seed + ".png").toFile());
                reports.add(Map.of("seed", seed, "landscapeFingerprint", landscape.plan().fingerprint(), "cells", count,
                    "downhillEdges", downhillEdges, "sourceFreeTongueCells", warmTongueCells, "networkMetrics", ice.metrics(),
                    "repeatedFieldValues", count * 6L, "upstreamComputeBackend", backend.name()));
                if (mode.equals("opencl") && !backend.name().startsWith("OpenCL:")) { throw new IllegalStateException("Strict upstream GPU gate failed"); }
            }
        }
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(Map.of("modelVersion", IceFlowNetwork.VERSION,
            "caveat", "CPU steady-state downhill climatic mass routing on the shared landscape, not final glacial terrain. Thickness/erosion/speed are bounded model indices. Valley geometry, ice surfaces, crevasses and natural placement remain unfinished.", "worlds", reports));
        Files.writeString(output.resolve("benchmark.json"), json);
        System.out.println(json);
    }
}
