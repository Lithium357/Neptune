package dev.neptune.compute;

import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import dev.neptune.geography.GeoField;

public final class CpuBackend implements ComputeBackend {
    public static int hashCoordinate(int coordinate, int seed) {
        int value = coordinate ^ seed;
        value ^= value >>> 16;
        value *= 0x7feb352d;
        value ^= value >>> 15;
        value *= 0x846ca68b;
        value ^= value >>> 16;
        return value;
    }

    @Override
    public String name() {
        return "CPU reference";
    }

    @Override
    public ComputeResult hash(int[] coordinates, int seed) {
        long start = System.nanoTime();
        int[] output = new int[coordinates.length];
        for (int index = 0; index < coordinates.length; index++) {
            output[index] = hashCoordinate(coordinates[index], seed);
        }
        return new ComputeResult(output, (System.nanoTime() - start) / 1e6, 0, 0, 0, 0);
    }

    @Override
    public void close() {
    }

    @Override
    public ComputeResult climate(dev.neptune.climate.ClimateRequest request) {
        long start = System.nanoTime();
        int[] values = dev.neptune.climate.ClimateReference.calculate(request);
        return new ComputeResult(values, (System.nanoTime() - start) / 1e6, 0, 0, 0, 0);
    }

    @Override
    public ComputeResult thermal(dev.neptune.erosion.ErosionRequest request) {
        long start = System.nanoTime();
        int[] values = dev.neptune.erosion.ThermalErosion.apply(request);
        return new ComputeResult(values, (System.nanoTime() - start) / 1e6, 0, 0, 0, 0);
    }

    @Override
    public ComputeResult geology(dev.neptune.geology.GeologyRequest request) {
        long start = System.nanoTime();
        int[] values = dev.neptune.geology.GeologyReference.calculate(request);
        return new ComputeResult(values, (System.nanoTime() - start) / 1e6, 0, 0, 0, 0);
    }

    @Override
    public ComputeResult glacial(dev.neptune.glaciation.GlacialRequest request) {
        long start = System.nanoTime();
        int[] values = dev.neptune.glaciation.GlacialReference.calculate(request);
        return new ComputeResult(values, (System.nanoTime() - start) / 1e6, 0, 0, 0, 0);
    }

    @Override
    public ComputeResult geography(GeographicPlan plan, GridRequest request) {
        long start = System.nanoTime();
        int[] output = new int[request.outputElements()];
        for (int z = 0; z < request.height(); z++) {
            for (int x = 0; x < request.width(); x++) {
                plan.sample(request.originX() + x * request.spacing(), request.originZ() + z * request.spacing(),
                    output, (z * request.width() + x) * GeoField.COUNT);
            }
        }
        return new ComputeResult(output, (System.nanoTime() - start) / 1e6, 0, 0, 0, 0);
    }
}
