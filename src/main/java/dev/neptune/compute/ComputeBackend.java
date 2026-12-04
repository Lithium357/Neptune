package dev.neptune.compute;

public interface ComputeBackend extends AutoCloseable {
    String name();
    ComputeResult hash(int[] coordinates, int seed);
    @Override
    void close();
}
