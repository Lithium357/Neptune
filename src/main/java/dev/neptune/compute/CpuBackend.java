package dev.neptune.compute;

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
}
