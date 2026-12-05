package dev.neptune.benchmark;

import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.FixedMath;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GridRequest;
import dev.neptune.glaciation.GlacialRequest;

import java.util.Arrays;

public final class GlacialCorrectnessBenchmark {
    private GlacialCorrectnessBenchmark() { }

    public static void main(String[] arguments) {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        long compared = 0, peakBytes = 0;
        double cpuMs = 0, selectedMs = 0, kernelMs = 0, transferMs = 0;
        try (var cpu = new CpuBackend(); var selected = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println)) {
            for (long seed : new long[]{1313165396, 0, -1, Long.MIN_VALUE + 57}) {
                for (int origin : new int[]{-32768, 29999000, -29999000}) {
                    var grid = new GridRequest(origin, -origin, 4, 129, 129);
                    int[] terrain = new int[129 * 129];
                    for (int index = 0; index < terrain.length; index++) {
                        terrain[index] = 800 + (FixedMath.hash(index % 129, index / 129, 401, seed) >>> 24);
                    }
                    int[] curves = {
                        origin, -origin, origin + 256, -origin, origin + 512, -origin + 512,
                        700, 650, 600, 1040, 990, 940, 80, 160, 0, 300, 900, 100, 1200, 800, 400, 11, 100, 320,
                        origin + 256, -origin, origin + 256, -origin + 256, origin, -origin + 512,
                        720, 680, 640, 1100, 1020, 960, 40, 100, 80, 500, 800, 1000, 1300, 700, 100, 17, 0, 200,
                        origin + 384, -origin + 384, origin + 384, -origin + 384, origin + 384, -origin + 384,
                        900, 900, 900, 1150, 1150, 1150, 60, 60, 60, 0, 0, 0, 0, 0, 0, 23, 700, 120};
                    int[] background = new int[terrain.length * 4];
                    for (int cell = 0; cell < terrain.length; cell++) {
                        background[cell * 4] = cell % 65;
                        background[cell * 4 + 1] = cell % 193;
                        background[cell * 4 + 2] = cell % 4097;
                        background[cell * 4 + 3] = 123;
                    }
                    var request = new GlacialRequest(GenerationSettings.defaults(seed), grid, terrain, curves, background);
                    var reference = cpu.glacial(request);
                    var actual = selected.glacial(request);
                    if (mode.equals("opencl") && !selected.name().startsWith("OpenCL:")) { throw new IllegalStateException("Strict glacier gate requires OpenCL"); }
                    int mismatch = Arrays.mismatch(reference.values(), actual.values());
                    if (mismatch >= 0) { throw new IllegalStateException("Glacial mismatch field " + mismatch + ": " + reference.values()[mismatch] + " != " + actual.values()[mismatch]); }
                    compared += actual.values().length;
                    cpuMs += reference.hostMilliseconds(); selectedMs += actual.hostMilliseconds();
                    kernelMs += actual.kernelMilliseconds(); transferMs += actual.uploadMilliseconds() + actual.downloadMilliseconds();
                    peakBytes = Math.max(peakBytes, actual.deviceBytes());
                }
            }
            System.out.printf("PASS glacial terrain values=%d mismatches=0 cpuHostMs=%.3f selectedHostMs=%.3f kernelMs=%.3f transferMs=%.3f peakDeviceBytes=%d%n",
                compared, cpuMs, selectedMs, kernelMs, transferMs, peakBytes);
        }
    }
}
