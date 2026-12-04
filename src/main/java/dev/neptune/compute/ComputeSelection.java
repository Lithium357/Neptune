package dev.neptune.compute;

import dev.neptune.config.ComputeOptions;

import java.util.function.Consumer;
import java.util.function.Supplier;

public final class ComputeSelection {
    private ComputeSelection() {
    }

    public static ComputeBackend open(ComputeOptions options, Consumer<String> report) {
        return open(options, () -> new OpenClBackend(options), report);
    }

    public static ComputeBackend open(ComputeOptions options, Supplier<ComputeBackend> gpuFactory, Consumer<String> report) {
        if (options.mode().equals("cpu")) {
            report.accept("CPU backend explicitly selected; OpenCL was not loaded");
            return new CpuBackend();
        }
        try {
            ComputeBackend gpu = gpuFactory.get();
            report.accept("Selected " + gpu.name());
            return new RecoveringBackend(gpu, report);
        } catch (RuntimeException | LinkageError failure) {
            report.accept("OpenCL unavailable; using CPU reference: " + failure);
            return new CpuBackend();
        }
    }

    private static final class RecoveringBackend implements ComputeBackend {
        private ComputeBackend backend;
        private final Consumer<String> report;

        private RecoveringBackend(ComputeBackend backend, Consumer<String> report) {
            this.backend = backend;
            this.report = report;
        }

        @Override
        public synchronized String name() {
            return backend.name();
        }

        @Override
        public synchronized ComputeResult hash(int[] coordinates, int seed) {
            try {
                return backend.hash(coordinates, seed);
            } catch (RuntimeException | LinkageError failure) {
                report.accept("OpenCL batch failed; retrying on CPU: " + failure);
                try {
                    backend.close();
                } catch (RuntimeException | LinkageError closeFailure) {
                    report.accept("OpenCL cleanup failure: " + closeFailure);
                }
                backend = new CpuBackend();
                return backend.hash(coordinates, seed);
            }
        }

        @Override
        public synchronized void close() {
            backend.close();
        }
    }
}
