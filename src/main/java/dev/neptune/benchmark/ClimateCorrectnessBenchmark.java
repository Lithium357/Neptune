package dev.neptune.benchmark;

import dev.neptune.climate.ClimateRequest;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.FixedMath;

import java.util.Arrays;

public final class ClimateCorrectnessBenchmark {
    private ClimateCorrectnessBenchmark() {
    }

    public static void main(String[] arguments) {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        long values = 0;
        double cpuHost = 0;
        double gpuHost = 0;
        double kernel = 0;
        try (var cpu = new CpuBackend(); var selected = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println)) {
            if (mode.equals("opencl") && !selected.name().startsWith("OpenCL:")) {
                throw new IllegalStateException("Strict climate gate requires a real OpenCL device");
            }
            for (long seed : new long[]{1313165396, 0, -1, Long.MIN_VALUE + 57}) {
                for (int originZ : new int[]{-124000, -62500, -256, 62500}) {
                    int width = 512;
                    int[] heights = new int[width * 32];
                    for (int index = 0; index < heights.length; index++) {
                        int x = -65536 + (index % width) * 256;
                        int z = originZ + (index / width) * 256;
                        heights[index] = FixedMath.noise(x, z, 4096, 199, seed) / 16;
                    }
                    var request = new ClimateRequest(heights, width, -65536, originZ, 256, 250000, 48, seed);
                    var reference = cpu.climate(request);
                    var accelerated = selected.climate(request);
                    if (mode.equals("opencl") && !selected.name().startsWith("OpenCL:")) {
                        throw new IllegalStateException("Strict climate gate cannot count runtime CPU fallback as acceleration");
                    }
                    if (!Arrays.equals(reference.values(), accelerated.values())) {
                        int at = Arrays.mismatch(reference.values(), accelerated.values());
                        throw new IllegalStateException("Climate mismatch at " + at + ": " + reference.values()[at] + " != " + accelerated.values()[at]);
                    }
                    values += reference.values().length;
                    cpuHost += reference.hostMilliseconds();
                    gpuHost += accelerated.hostMilliseconds();
                    kernel += accelerated.kernelMilliseconds();
                }
            }
            System.out.printf("PASS climate backend=%s values=%d mismatches=0 cpuHostMs=%.3f selectedHostMs=%.3f kernelMs=%.3f%n",
                selected.name(), values, cpuHost, gpuHost, kernel);
        }
    }
}
