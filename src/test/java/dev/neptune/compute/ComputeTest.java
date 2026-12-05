package dev.neptune.compute;

import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GridRequest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ComputeTest {
    @Test
    void hashHasStableUnsignedSemanticsAndOrderIndependence() {
        assertEquals(0, CpuBackend.hashCoordinate(0, 0));
        assertEquals(0x688990c0, CpuBackend.hashCoordinate(1, 0));
        int[] values = {Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE};
        try (var backend = new CpuBackend()) {
            int[] expected = backend.hash(values, 123).values();
            for (int index = values.length - 1; index >= 0; index--) {
                assertEquals(expected[index], backend.hash(new int[]{values[index]}, 123).values()[0]);
            }
        }
    }

    @Test
    void missingNativeRuntimeFallsBackWithReason() {
        List<String> messages = new ArrayList<>();
        try (var backend = ComputeSelection.open(ComputeOptions.defaults(), () -> {
            throw new UnsatisfiedLinkError("simulated missing driver");
        }, messages::add)) {
            assertEquals("CPU reference", backend.name());
            assertArrayEquals(new CpuBackend().hash(new int[]{-1, 0, 1}, 2).values(), backend.hash(new int[]{-1, 0, 1}, 2).values());
            assertTrue(messages.getFirst().contains("simulated missing driver"));
        }
    }

    @Test
    void runtimeDeviceFailureRetriesWholeBatchAndClosesGpu() {
        boolean[] closed = {false};
        ComputeBackend failing = new ComputeBackend() {
            public String name() { return "failing GPU"; }
            public ComputeResult hash(int[] values, int seed) { throw new IllegalStateException("device lost"); }
            public void close() { closed[0] = true; }
        };
        List<String> messages = new ArrayList<>();
        try (var backend = ComputeSelection.open(ComputeOptions.defaults(), () -> failing, messages::add)) {
            assertArrayEquals(new CpuBackend().hash(new int[]{-1, 0, 1}, 2).values(), backend.hash(new int[]{-1, 0, 1}, 2).values());
            assertTrue(closed[0]);
            assertEquals("CPU reference", backend.name());
            assertTrue(messages.stream().anyMatch(message -> message.contains("device lost")));
        }
    }

    @Test
    void cpuModeNeverTouchesNativeRuntime() {
        try (var backend = ComputeSelection.open(new ComputeOptions("cpu", 0, 8192), () -> {
            fail("CPU mode must not load OpenCL");
            return null;
        }, ignored -> { })) {
            assertEquals("CPU reference", backend.name());
        }
    }

    @Test
    void invalidBudgetsAndDeviceIndicesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new ComputeOptions("auto", -1, 8192));
        assertThrows(IllegalArgumentException.class, () -> new ComputeOptions("auto", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ComputeOptions("cuda", 0, 8192));
    }

    @Test
    void geographicDispatchFailureRetriesReferenceAlgorithmRatherThanHashWorkload() {
        var plan = GeographicPlan.create(GenerationSettings.defaults(177));
        var request = new GridRequest(-128, 0, 64, 4, 4);
        boolean[] closed = {false};
        var messages = new ArrayList<String>();
        ComputeBackend unsupported = new ComputeBackend() {
            public String name() { return "GPU without geographic kernel"; }
            public ComputeResult hash(int[] values, int seed) { return new CpuBackend().hash(values, seed); }
            public void close() { closed[0] = true; }
        };
        try (var selected = ComputeSelection.open(ComputeOptions.defaults(), () -> unsupported, messages::add)) {
            assertArrayEquals(new CpuBackend().geography(plan, request).values(), selected.geography(plan, request).values());
            assertEquals("CPU reference", selected.name());
            assertTrue(closed[0]);
            assertTrue(messages.stream().anyMatch(message -> message.contains("Geographic compute is unsupported")));
        }
    }
}
