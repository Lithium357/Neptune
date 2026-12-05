package dev.neptune.config;

public final class ClientMemoryBudget {
    private ClientMemoryBudget() { }
    public record Plan(int renderDistance, int simulationDistance, long heapMiB) { }

    public static Plan plan(long maximumHeapBytes, int renderDistance, int simulationDistance, ClientMemorySettings settings) {
        if (maximumHeapBytes < 64 * 1048576L || renderDistance < 2 || renderDistance > 32 || simulationDistance < 5 || simulationDistance > 32) {
            throw new IllegalArgumentException("Invalid heap or client distances");
        }
        long heapMiB = maximumHeapBytes / 1048576L;
        if (!settings.enabled()) { return new Plan(renderDistance, simulationDistance, heapMiB); }
        int renderCap = heapMiB < 3072 ? 6 : heapMiB < 5120 ? 8 : heapMiB < 9216 ? 12 : 16;
        int simulationCap = heapMiB < 5120 ? 5 : heapMiB < 9216 ? 6 : 8;
        if (settings.maximumRenderDistance() != 0) { renderCap = Math.min(renderCap, settings.maximumRenderDistance()); }
        if (settings.maximumSimulationDistance() != 0) { simulationCap = Math.min(simulationCap, settings.maximumSimulationDistance()); }
        return new Plan(Math.min(renderDistance, renderCap), Math.min(simulationDistance, simulationCap), heapMiB);
    }
}
