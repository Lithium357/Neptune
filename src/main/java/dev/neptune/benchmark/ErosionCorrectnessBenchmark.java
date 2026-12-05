package dev.neptune.benchmark;

import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.erosion.ErosionRequest;
import dev.neptune.geography.FixedMath;

import java.util.Arrays;

public final class ErosionCorrectnessBenchmark {
    private ErosionCorrectnessBenchmark() { }

    public static void main(String[] arguments) {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        long checked = 0;
        double cpuMs = 0;
        double gpuMs = 0;
        double kernelMs = 0;
        double transfers = 0;
        long peakBytes = 0;
        try (var cpu = new CpuBackend(); var selected = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println)) {
            for (long seed : new long[]{1313165396, -1, Long.MIN_VALUE + 57}) {
                for (int passes : new int[]{1, 2, 8, 17}) {
                    int width = 129;
                    int height = 97;
                    int[] elevation = new int[width * height];
                    int[] water = new int[elevation.length];
                    Arrays.fill(water, Integer.MIN_VALUE);
                    for (int index = 0; index < elevation.length; index++) {
                        int x = index % width - 64;
                        int z = index / width - 48;
                        elevation[index] = 100 + FixedMath.noise(x * 16, z * 16, 128, 211, seed) / 64;
                        if (index % 7 == 0) { water[index] = 180; }
                    }
                    var request = new ErosionRequest(elevation, water, width, height, 16, passes, 48);
                    var reference = cpu.thermal(request);
                    var accelerated = selected.thermal(request);
                    if (mode.equals("opencl") && !selected.name().startsWith("OpenCL:")) {
                        throw new IllegalStateException("Strict erosion gate requires actual GPU passes");
                    }
                    int mismatch = Arrays.mismatch(reference.values(), accelerated.values());
                    if (mismatch >= 0) {
                        throw new IllegalStateException("Erosion mismatch at " + mismatch + " passes=" + passes
                            + " reference=" + reference.values()[mismatch] + " selected=" + accelerated.values()[mismatch]);
                    }
                    long before = Arrays.stream(elevation).asLongStream().sum();
                    long after = Arrays.stream(accelerated.values()).asLongStream().sum();
                    if (before != after) { throw new IllegalStateException("Erosion lost material"); }
                    checked += elevation.length;
                    cpuMs += reference.hostMilliseconds();
                    gpuMs += accelerated.hostMilliseconds();
                    kernelMs += accelerated.kernelMilliseconds();
                    transfers += accelerated.uploadMilliseconds() + accelerated.downloadMilliseconds();
                    peakBytes = Math.max(peakBytes, accelerated.deviceBytes());
                }
            }
            System.out.printf("PASS erosion values=%d mismatches=0 materialConserved=true cpuHostMs=%.3f selectedHostMs=%.3f kernelMs=%.3f transferMs=%.3f peakDeviceBytes=%d%n",
                checked, cpuMs, gpuMs, kernelMs, transfers, peakBytes);
        }
    }
}
