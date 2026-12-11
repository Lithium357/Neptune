package dev.neptune.benchmark;

import dev.neptune.compute.ComputeSelection;
import dev.neptune.compute.CpuBackend;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import java.util.Arrays;
import java.util.Locale;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import dev.neptune.storage.GeographicStore;
import dev.neptune.storage.TileKey;
import dev.neptune.geography.GeoField;

public final class GeographyCorrectnessBenchmark {
    private GeographyCorrectnessBenchmark() {
    }

    public static void main(String[] arguments) throws IOException {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        long checked = 0;
        double cpuMilliseconds = 0;
        double selectedMilliseconds = 0;
        double kernelMilliseconds = 0;
        try (var cpu = new CpuBackend();
             var selected = ComputeSelection.open(new ComputeOptions(mode, 0, ComputeOptions.DEFAULT_BUDGET), System.out::println)) {
            if (mode.equals("opencl") && !selected.name().startsWith("OpenCL:")) {
                throw new IllegalStateException("OpenCL correctness run requires an actual GPU backend");
            }
            for (long seed : new long[]{1313165396L, 0, -1, Long.MIN_VALUE + 57, -8475683815244478873L}) {
                var plan = GeographicPlan.create(GenerationSettings.defaults(seed));
                var repeat = GeographicPlan.create(GenerationSettings.defaults(seed));
                if (!Arrays.equals(plan.packed(), repeat.packed()) || !plan.fingerprint().equals(repeat.fingerprint())) {
                    throw new AssertionError("Global geographic plan is not reproducible");
                }
                for (GridRequest request : new GridRequest[]{new GridRequest(-32768, -16384, 256, 65, 65),
                    new GridRequest(-1, -1, 16, 65, 65), new GridRequest(-9856, 18048, 1, 129, 129), new GridRequest(0, 0, 64, 65, 65),
                    new GridRequest(32768, 16384, 256, 65, 65)}) {
                    var expected = cpu.geography(plan, request);
                    var actual = selected.geography(plan, request);
                    int mismatch = Arrays.mismatch(expected.values(), actual.values());
                    if (mismatch != -1) {
                        throw new AssertionError("CPU/GPU geographic mismatch seed=" + seed + " grid=" + request
                            + " element=" + mismatch + " CPU=" + expected.values()[mismatch] + " selected=" + actual.values()[mismatch]);
                    }
                    checked += expected.values().length;
                    cpuMilliseconds += expected.hostMilliseconds();
                    selectedMilliseconds += actual.hostMilliseconds();
                    kernelMilliseconds += actual.kernelMilliseconds();
                }
                System.out.println("PASS geographic plan seed=" + seed + " fingerprint=" + plan.fingerprint());
            }
            if (mode.equals("opencl") && !selected.name().startsWith("OpenCL:")) {
                throw new IllegalStateException("GPU failed during geographic correctness run");
            }
            Files.createDirectories(Path.of("build/geography-correctness"));
            Path persistence = Files.createTempDirectory(Path.of("build/geography-correctness"), "backend-switch-");
            var persistedPlan = GeographicPlan.create(GenerationSettings.defaults(1313165396L));
            int[] persisted;
            var key = new TileKey(64, -1, -1);
            try (var store = new GeographicStore(persistence, persistedPlan, selected)) {
                var tile = store.tile(key);
                persisted = new int[tile.elements()];
                for (int index = 0; index < persisted.length; index++) {
                    persisted[index] = tile.rawValue(index);
                }
            }
            try (var store = new GeographicStore(persistence, persistedPlan, cpu)) {
                var loaded = store.tile(key);
                for (int index = 0; index < persisted.length; index++) {
                    if (loaded.rawValue(index) != persisted[index]) {
                        throw new AssertionError("Backend-switch disk roundtrip mismatch at " + index);
                    }
                }
                var adjacent = store.tile(new TileKey(64, 0, -1));
                for (int z = 0; z <= loaded.cells(); z++) {
                    for (GeoField field : GeoField.values()) {
                        if (loaded.value(loaded.cells(), z, field) != adjacent.value(0, z, field)) {
                            throw new AssertionError("CPU/GPU persisted tile boundary mismatch");
                        }
                    }
                }
                System.out.println("PASS persisted backend switch: selected-backend tile reopened on CPU; new adjacent CPU tile shares every edge value");
            }
            System.out.printf(Locale.ROOT, "PASS geographic correctness backend=%s values=%d mismatches=0 cpuHostMs=%.3f selectedHostMs=%.3f kernelMs=%.3f%n",
                selected.name(), checked, cpuMilliseconds, selectedMilliseconds, kernelMilliseconds);
        }
    }
}
