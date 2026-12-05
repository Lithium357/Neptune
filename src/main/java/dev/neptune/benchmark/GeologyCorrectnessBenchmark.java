package dev.neptune.benchmark;

import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.FixedMath;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GridRequest;
import dev.neptune.geology.GeologicalMaterial;
import dev.neptune.geology.GeologyRequest;

import java.util.Arrays;

public final class GeologyCorrectnessBenchmark {
    private GeologyCorrectnessBenchmark() { }

    public static void main(String[] arguments) {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        long compared = 0;
        double cpuHost = 0;
        double selectedHost = 0;
        double kernel = 0;
        double transfers = 0;
        long[] histogram = new long[GeologicalMaterial.values().length];
        try (var cpu = new CpuBackend(); var selected = ComputeSelection.open(new ComputeOptions(mode, 0, 64 * 1048576L), System.out::println)) {
            for (long seed : new long[]{1313165396, 0, -1, Long.MIN_VALUE + 57}) {
                for (boolean relative : new boolean[]{false, true}) {
                    var grid = relative ? new GridRequest(-32768, -16384, 64, 65, 33) : new GridRequest(-16, -16, 1, 16, 16);
                    int[] columns = new int[grid.width() * grid.height() * GeologyRequest.STRIDE];
                    for (int index = 0; index < grid.width() * grid.height(); index++) {
                        int offset = index * GeologyRequest.STRIDE;
                        int hash = FixedMath.hash(index % grid.width(), index / grid.width(), 379, seed);
                        columns[offset] = index % 11 == 0 ? 55 : 400 + (hash >>> 22);
                        columns[offset + 1] = index % 3 == 0 ? columns[offset] + 2 : Integer.MIN_VALUE;
                        columns[offset + 2] = index % 5 == 0 ? 256 : 0;
                        columns[offset + 3] = 100;
                        columns[offset + 4] = 900;
                        columns[offset + 5] = ((hash >>> 25) & 127) % GenerationSettings.defaults(seed).plates();
                        columns[offset + 6] = (hash >>> 8) % 1001;
                        columns[offset + 7] = index % 7 == 0 ? 900 : 0;
                        columns[offset + 8] = index % 7 == 0 ? 1 : 0;
                        columns[offset + 9] = index % 6 + 1;
                        columns[offset + 10] = (hash >>> 16) % 1000;
                        columns[offset + 11] = index % 10;
                    }
                    var request = new GeologyRequest(GenerationSettings.defaults(seed), grid, columns,
                        relative ? 0 : -2032, relative ? 64 : 4064, relative ? 16 : 1, relative);
                    var expected = cpu.geology(request);
                    var actual = selected.geology(request);
                    if (mode.equals("opencl") && !selected.name().startsWith("OpenCL:")) { throw new IllegalStateException("Strict geological gate requires OpenCL"); }
                    int mismatch = Arrays.mismatch(expected.values(), actual.values());
                    if (mismatch >= 0) { throw new IllegalStateException("Geology mismatch at " + mismatch + ": " + expected.values()[mismatch] + " != " + actual.values()[mismatch]); }
                    for (int material : actual.values()) { histogram[material]++; }
                    compared += actual.values().length;
                    cpuHost += expected.hostMilliseconds(); selectedHost += actual.hostMilliseconds();
                    kernel += actual.kernelMilliseconds(); transfers += actual.uploadMilliseconds() + actual.downloadMilliseconds();
                }
            }
            System.out.printf("PASS geological volume values=%d mismatches=0 cpuHostMs=%.3f selectedHostMs=%.3f kernelMs=%.3f transferMs=%.3f%n",
                compared, cpuHost, selectedHost, kernel, transfers);
            for (var material : GeologicalMaterial.values()) { System.out.println(material.name() + "=" + histogram[material.ordinal()]); }
        }
    }
}
