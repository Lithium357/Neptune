package dev.neptune.config;

public record ComputeOptions(String mode, int deviceIndex, long memoryBudgetBytes) {
    public static final long DEFAULT_BUDGET = 64L * 1024 * 1024;

    public ComputeOptions {
        if (!mode.equals("auto") && !mode.equals("cpu") && !mode.equals("opencl")) {
            throw new IllegalArgumentException("compute.mode must be auto, cpu, or opencl");
        }
        if (deviceIndex < 0 || memoryBudgetBytes < 8192 || memoryBudgetBytes > 1024L * 1024 * 1024) {
            throw new IllegalArgumentException("Invalid device index or compute memory budget (8192..1073741824 bytes)");
        }
    }

    public static ComputeOptions defaults() {
        return new ComputeOptions("auto", 0, DEFAULT_BUDGET);
    }
}
