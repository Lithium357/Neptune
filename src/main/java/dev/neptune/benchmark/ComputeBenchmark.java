package dev.neptune.benchmark;

import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeResult;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.compute.OpenClBackend;
import dev.neptune.config.ComputeOptions;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;

public final class ComputeBenchmark {
    public static final int SEED = 0x4e455054;

    private ComputeBenchmark() {
    }

    public static void main(String[] arguments) {
        String mode = arguments.length > 0 ? arguments[0] : "auto";
        int device = arguments.length > 1 ? Integer.parseInt(arguments[1]) : 0;
        int elements = arguments.length > 2 ? Integer.parseInt(arguments[2]) : 65536;
        System.out.println("Java: " + System.getProperty("java.version"));
        if (!mode.equals("cpu")) {
            try {
                for (var gpu : OpenClBackend.devices()) {
                    System.out.println("Device: " + gpu);
                }
            } catch (RuntimeException | LinkageError failure) {
                System.out.println("Device detection unavailable: " + failure);
            }
        }
        System.out.println(run(new ComputeOptions(mode, device, ComputeOptions.DEFAULT_BUDGET), elements, System.out::println));
    }

    public static String run(ComputeOptions options, int elements, Consumer<String> report) {
        if (elements < 1 || elements > 1_048_576) {
            throw new IllegalArgumentException("Benchmark elements must be 1..1048576");
        }
        int[] input = new int[elements];
        for (int index = 0; index < elements; index++) {
            input[index] = index * 0x9e3779b9;
        }
        try (ComputeBackend reference = new CpuBackend(); ComputeBackend selected = ComputeSelection.open(options, report)) {
            ComputeResult expected = reference.hash(input, SEED);
            for (int warmup = 0; warmup < 3; warmup++) {
                verify(expected, reference.hash(input, SEED));
                verify(expected, selected.hash(input, SEED));
            }
            double[] cpuTimes = new double[7];
            double[] selectedTimes = new double[7];
            double[] kernelTimes = new double[7];
            double[] uploadTimes = new double[7];
            double[] downloadTimes = new double[7];
            long bytes = 0;
            for (int sample = 0; sample < 7; sample++) {
                cpuTimes[sample] = reference.hash(input, SEED).hostMilliseconds();
                ComputeResult actual = selected.hash(input, SEED);
                verify(expected, actual);
                selectedTimes[sample] = actual.hostMilliseconds();
                kernelTimes[sample] = actual.kernelMilliseconds();
                uploadTimes[sample] = actual.uploadMilliseconds();
                downloadTimes[sample] = actual.downloadMilliseconds();
                bytes = actual.deviceBytes();
            }
            return String.format(Locale.ROOT,
                "PASS backend=%s seed=%d elements=%d mismatches=0 warmups=3 samples=7 "
                    + "cpuMedianMs=%.6f selectedMedianMs=%.6f uploadMedianMs=%.6f kernelMedianMs=%.6f "
                    + "downloadMedianMs=%.6f deviceBufferBytes=%d",
                selected.name(), SEED, elements, median(cpuTimes), median(selectedTimes), median(uploadTimes),
                median(kernelTimes), median(downloadTimes), bytes);
        }
    }

    private static void verify(ComputeResult expected, ComputeResult actual) {
        if (!Arrays.equals(expected.values(), actual.values())) {
            throw new IllegalStateException("CPU/compute mismatch at index " + Arrays.mismatch(expected.values(), actual.values()));
        }
    }

    private static double median(double[] samples) {
        Arrays.sort(samples);
        return samples[samples.length / 2];
    }
}
