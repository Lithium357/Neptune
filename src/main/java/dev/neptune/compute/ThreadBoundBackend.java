package dev.neptune.compute;

import dev.neptune.climate.ClimateRequest;
import dev.neptune.erosion.ErosionRequest;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import dev.neptune.geology.GeologyRequest;
import dev.neptune.glaciation.GlacialRequest;

import java.util.function.BooleanSupplier;

/** Point queries outside owned compute workers use the exact CPU reference without GPU readbacks. */
public final class ThreadBoundBackend implements ComputeBackend {
    private final ComputeBackend accelerator;
    private final CpuBackend cpu = new CpuBackend();
    private final BooleanSupplier computeThread;

    public ThreadBoundBackend(ComputeBackend accelerator, BooleanSupplier computeThread) {
        this.accelerator = accelerator; this.computeThread = computeThread;
    }
    private ComputeBackend active() { return computeThread.getAsBoolean() ? accelerator : cpu; }
    @Override public String name() { return accelerator.name(); }
    @Override public ComputeResult hash(int[] values, int seed) { return active().hash(values, seed); }
    @Override public ComputeResult geography(GeographicPlan plan, GridRequest grid) { return active().geography(plan, grid); }
    @Override public ComputeResult climate(ClimateRequest request) { return active().climate(request); }
    @Override public ComputeResult thermal(ErosionRequest request) { return active().thermal(request); }
    @Override public ComputeResult geology(GeologyRequest request) { return active().geology(request); }
    @Override public ComputeResult glacial(GlacialRequest request) { return active().glacial(request); }
    @Override public void close() { try { accelerator.close(); } finally { cpu.close(); } }
}
