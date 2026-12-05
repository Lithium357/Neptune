package dev.neptune.compute;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class ThreadBoundBackendTest {
    @Test
    void nonComputeThreadsCannotDispatchGpuWorkAndOwnershipClosesTheDevice() {
        var allowed = new AtomicBoolean(false);
        int[] dispatched = {0}; boolean[] closed = {false};
        ComputeBackend device = new ComputeBackend() {
            public String name() { return "Test GPU"; }
            public ComputeResult hash(int[] values, int seed) { dispatched[0]++; return new ComputeResult(new int[]{123}, 0, 0, 0, 0, 0); }
            public void close() { closed[0] = true; }
        };
        try (var backend = new ThreadBoundBackend(device, allowed::get); var cpu = new CpuBackend()) {
            assertArrayEquals(cpu.hash(new int[]{17}, 3).values(), backend.hash(new int[]{17}, 3).values());
            assertEquals(0, dispatched[0]);
            allowed.set(true);
            assertArrayEquals(new int[]{123}, backend.hash(new int[]{17}, 3).values());
            assertEquals(1, dispatched[0]);
            allowed.set(false);
            assertArrayEquals(cpu.hash(new int[]{17}, 3).values(), backend.hash(new int[]{17}, 3).values());
            assertEquals(1, dispatched[0]);
        }
        assertTrue(closed[0]);
    }
}
