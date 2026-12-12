package dev.neptune.config;

import java.util.Properties;

/** Accounted client build/upload budgets; GPU bytes describe owned buffers, not total driver memory. */
public record CubeMeshingSettings(int layerBytes, int vertexBytes, long buildCpuBytes, long workingBytesPerJob,
                                   long gpuBytes, int workers, int pendingJobs, int scansPerTick,
                                   int uploadsPerTick, long uploadBudgetNanos) {
    public CubeMeshingSettings {
        if (layerBytes < 4096 || layerBytes > 32 * 1048576 || vertexBytes < layerBytes || vertexBytes > 64 * 1048576
            || workingBytesPerJob < 2L * vertexBytes + 2 * 1048576 || buildCpuBytes < workingBytesPerJob
            || gpuBytes < 4096 || gpuBytes > 4L * 1024 * 1048576 || workers < 1 || workers > 8
            || pendingJobs < workers || pendingJobs > 64 || scansPerTick < 1 || scansPerTick > 4096
            || uploadsPerTick < 1 || uploadsPerTick > 64 || uploadBudgetNanos < 100000 || uploadBudgetNanos > 100000000) {
            throw new IllegalArgumentException("Invalid independent cube meshing budgets");
        }
    }
    public static CubeMeshingSettings defaults() {
        return new CubeMeshingSettings(4 * 1048576, 16 * 1048576, 128L * 1048576, 48L * 1048576,
            128L * 1048576, 2, 2, 32, 1, 2000000);
    }
    public static CubeMeshingSettings fromProperties(Properties properties) {
        var d = defaults();
        return new CubeMeshingSettings(Math.toIntExact(value(properties, "layerBytes", d.layerBytes)), Math.toIntExact(value(properties, "vertexBytes", d.vertexBytes)),
            value(properties, "buildCpuBytes", d.buildCpuBytes), value(properties, "workingBytesPerJob", d.workingBytesPerJob), value(properties, "gpuBytes", d.gpuBytes),
            Math.toIntExact(value(properties, "workers", d.workers)), Math.toIntExact(value(properties, "pendingJobs", d.pendingJobs)),
            Math.toIntExact(value(properties, "scansPerTick", d.scansPerTick)), Math.toIntExact(value(properties, "uploadsPerTick", d.uploadsPerTick)),
            value(properties, "uploadBudgetNanos", d.uploadBudgetNanos));
    }
    private static long value(Properties properties, String key, long fallback) { return Long.parseLong(properties.getProperty("cubes.mesh." + key, "" + fallback)); }
    public void write(Properties properties) {
        properties.setProperty("cubes.mesh.layerBytes", "" + layerBytes); properties.setProperty("cubes.mesh.vertexBytes", "" + vertexBytes);
        properties.setProperty("cubes.mesh.buildCpuBytes", "" + buildCpuBytes); properties.setProperty("cubes.mesh.workingBytesPerJob", "" + workingBytesPerJob);
        properties.setProperty("cubes.mesh.gpuBytes", "" + gpuBytes); properties.setProperty("cubes.mesh.workers", "" + workers);
        properties.setProperty("cubes.mesh.pendingJobs", "" + pendingJobs); properties.setProperty("cubes.mesh.scansPerTick", "" + scansPerTick);
        properties.setProperty("cubes.mesh.uploadsPerTick", "" + uploadsPerTick); properties.setProperty("cubes.mesh.uploadBudgetNanos", "" + uploadBudgetNanos);
    }
}
