package dev.neptune.storage;

import org.junit.jupiter.api.Test;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import static org.junit.jupiter.api.Assertions.*;

class MemoryBudgetTest {
    @Test
    void reservationsApplyBackpressureAndReleaseWithoutExceedingBudget() throws Exception {
        var budget = new MemoryBudget(32);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = budget.reserve(24);
            var pending = executor.submit(() -> {
                try (var second = budget.reserve(16)) {
                    return budget.peak();
                }
            });
            try {
                assertThrows(TimeoutException.class, () -> pending.get(50, TimeUnit.MILLISECONDS));
            } finally {
                first.close();
            }
            assertEquals(24L, pending.get(5, TimeUnit.SECONDS));
            assertThrows(IllegalArgumentException.class, () -> budget.reserve(33));
        }
    }
}
