package dev.neptune.compute;

import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;

public interface ComputeBackend extends AutoCloseable {
    String name();
    ComputeResult hash(int[] coordinates, int seed);
    default ComputeResult geography(GeographicPlan plan, GridRequest request) {
        throw new UnsupportedOperationException("Geographic compute is unsupported by this backend");
    }
    default ComputeResult climate(dev.neptune.climate.ClimateRequest request) {
        throw new UnsupportedOperationException("Climate compute is unsupported by this backend");
    }
    default ComputeResult thermal(dev.neptune.erosion.ErosionRequest request) {
        throw new UnsupportedOperationException("Thermal compute is unsupported by this backend");
    }
    default ComputeResult geology(dev.neptune.geology.GeologyRequest request) {
        throw new UnsupportedOperationException("Geological compute is unsupported by this backend");
    }
    default ComputeResult glacial(dev.neptune.glaciation.GlacialRequest request) {
        throw new UnsupportedOperationException("Glacial terrain compute is unsupported by this backend");
    }
    @Override
    void close();
}
