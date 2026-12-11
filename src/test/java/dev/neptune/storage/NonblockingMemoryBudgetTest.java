package dev.neptune.storage;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NonblockingMemoryBudgetTest {
    @Test void renderAdmissionReturnsImmediatelyWhenFullAndReusesReleasedCredit() {
        var budget = new MemoryBudget(100);
        var first = budget.tryReserve(70).orElseThrow();
        assertTrue(budget.tryReserve(31).isEmpty()); assertEquals(70, budget.reserved());
        var second = budget.tryReserve(30).orElseThrow(); assertEquals(100, budget.reserved());
        first.close(); first.close(); assertEquals(30, budget.reserved());
        var third = budget.tryReserve(70).orElseThrow(); assertEquals(100, budget.peak());
        second.close(); third.close(); assertEquals(0, budget.reserved());
    }
    @Test void impossibleOrOverflowingReservationsNeverChangeAccounting() {
        var budget = new MemoryBudget(Long.MAX_VALUE);
        var first = budget.tryReserve(Long.MAX_VALUE - 1).orElseThrow();
        assertTrue(budget.tryReserve(2).isEmpty()); assertEquals(Long.MAX_VALUE - 1, budget.reserved());
        assertThrows(IllegalArgumentException.class, () -> budget.tryReserve(0));
        assertThrows(IllegalArgumentException.class, () -> budget.tryReserve(-1));
        first.close(); assertEquals(0, budget.reserved());
        assertThrows(IllegalArgumentException.class, () -> new MemoryBudget(1).tryReserve(2));
    }
}
