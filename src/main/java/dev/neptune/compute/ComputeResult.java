package dev.neptune.compute;

public record ComputeResult(int[] values, double hostMilliseconds, double uploadMilliseconds,
                            double kernelMilliseconds, double downloadMilliseconds, long deviceBytes) {
}
