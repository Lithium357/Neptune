package dev.neptune.benchmark;

import dev.neptune.lighting.CubeLightEngine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Headless CPU measurement of an explicit synthetic optics/boundary case, not generated-world performance. */
public final class CubeLightBenchmark {
    private CubeLightBenchmark() { }
    public static void main(String[] arguments) throws Exception {
        Path output = Path.of(arguments.length == 0 ? "build/cubic-light-benchmark.json" : arguments[0]).toAbsolutePath().normalize();
        long expected = -1, minimum = Long.MAX_VALUE, maximum = 0, total = 0, working = 0, resident = 0;
        int runs = 0, peakQueue = 0;
        for (int elevation : new int[]{9048, -10952}) {
            var bounds = new CubeLightEngine.Bounds(-24, elevation - 24, -24, 48, 48, 48);
            var opacity = new byte[bounds.cells()]; var emission = new byte[bounds.cells()];
            for (int z = 8; z < 40; z++) { for (int x = 8; x < 40; x++) { opacity[bounds.index(x, 30, z)] = 15; } }
            for (int y = 5; y <= 20; y++) { opacity[bounds.index(26, y, 25)] = 1; }
            opacity[bounds.index(24, 22, 24)] = 15; emission[bounds.index(24, 22, 24)] = 15;
            var input = new CubeLightEngine.Input(bounds, opacity, emission, new byte[bounds.cells()], CubeLightEngine.Boundary.skyAbove(bounds), 1);
            for (int iteration = 0; iteration < 8; iteration++) {
                var field = CubeLightEngine.solve(input, 8L * 1048576);
                long checksum = 0;
                for (int y = 0; y < 48; y++) { for (int z = 0; z < 48; z++) { for (int x = 0; x < 48; x++) {
                    checksum += field.block(x - 24, bounds.y() + y, z - 24) + 16L * field.sky(x - 24, bounds.y() + y, z - 24);
                } } }
                if (expected == -1) { expected = checksum; }
                if (checksum != expected) { throw new IllegalStateException("Independent light output differs by scheduling/repetition/height"); }
                if (iteration < 3) { continue; }
                long nanos = field.metrics().elapsedNanos(); minimum = Math.min(minimum, nanos); maximum = Math.max(maximum, nanos); total += nanos; runs++;
                working = field.metrics().workingBytes(); resident = field.residentBytes(); peakQueue = Math.max(peakQueue, field.metrics().peakQueue());
            }
        }
        var json = String.format(Locale.ROOT, """
            {
              "schema": 1,
              "case": "synthetic-explicit-boundary-roof-water-opaque-emitter",
              "backend": "CPU reference",
              "elevations": [9048, -10952],
              "cellsPerSolve": 110592,
              "warmupsPerElevation": 3,
              "measuredSolves": %d,
              "minimumMilliseconds": %.6f,
              "meanMilliseconds": %.6f,
              "maximumMilliseconds": %.6f,
              "logicalWorkingBytes": %d,
              "estimatedFieldResidentBytes": %d,
              "peakQueueCells": %d,
              "checksum": %d,
              "heapLimitBytes": %d,
              "scope": "numeric solve only; excludes native capture, persistence, streaming, meshes and GPU; no FPS/TPS claim"
            }
            """, runs, minimum / 1e6, total / (runs * 1e6), maximum / 1e6, working, resident, peakQueue, expected, Runtime.getRuntime().maxMemory());
        Files.createDirectories(output.getParent()); Files.writeString(output, json); System.out.println(json);
    }
}
