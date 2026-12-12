package dev.neptune.cubic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CubeRoleBudgetsTest {
    @Test void reservationsKeepExplicitIndependentRoleValues() {
        var budgets = new CubeRoleBudgets(90, 9000, 10, 1000);
        assertEquals(90, budgets.visualCubes());
        assertEquals(9000, budgets.visualBytes());
        assertEquals(10, budgets.physicsCubes());
        assertEquals(1000, budgets.physicsBytes());
        assertDoesNotThrow(() -> budgets.requireWithin(100, 10000));
        assertDoesNotThrow(() -> budgets.requireWithin(101, 10001));
        assertNotEquals(budgets, new CubeRoleBudgets(10, 1000, 90, 9000));
        assertEquals(budgets, CubeRoleBudgets.reservePhysics(100, 10000, 10, 1000));
    }

    @Test void everyRoleCountAndByteReservationMustBePositive() {
        for (int invalid : new int[] {0, -1, Integer.MIN_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> new CubeRoleBudgets(invalid, 1, 1, 1));
            assertThrows(IllegalArgumentException.class, () -> new CubeRoleBudgets(1, 1, invalid, 1));
        }
        for (long invalid : new long[] {0, -1, Long.MIN_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> new CubeRoleBudgets(1, invalid, 1, 1));
            assertThrows(IllegalArgumentException.class, () -> new CubeRoleBudgets(1, 1, 1, invalid));
        }
    }

    @Test void supportedCountAndLongByteBoundariesAreInclusiveWithoutOverflow() {
        var boundary = new CubeRoleBudgets(1048575, Long.MAX_VALUE - 1, 1, 1);
        assertDoesNotThrow(() -> boundary.requireWithin(1048576, Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> new CubeRoleBudgets(1048576, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeRoleBudgets(Integer.MAX_VALUE, 1, Integer.MAX_VALUE, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeRoleBudgets(1, Long.MAX_VALUE, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeRoleBudgets(1, Long.MAX_VALUE - 1, 1, 2));
    }

    @Test void negotiatedCountAndByteLimitsBothApplyToTheCombinedReservations() {
        var budgets = new CubeRoleBudgets(3, 7, 2, 5);
        assertDoesNotThrow(() -> budgets.requireWithin(5, 12));
        assertThrows(IllegalArgumentException.class, () -> budgets.requireWithin(4, 12));
        assertThrows(IllegalArgumentException.class, () -> budgets.requireWithin(5, 11));
        assertThrows(IllegalArgumentException.class, () -> budgets.requireWithin(2, 12));
        assertThrows(IllegalArgumentException.class, () -> budgets.requireWithin(5, 6));
        assertThrows(IllegalArgumentException.class, () -> budgets.requireWithin(0, 12));
        assertThrows(IllegalArgumentException.class, () -> budgets.requireWithin(5, 0));
        assertThrows(IllegalArgumentException.class, () -> budgets.requireWithin(Integer.MIN_VALUE, Long.MIN_VALUE));
    }

    @Test void physicsReservationComputesExactRemainderAndLeavesBothRolesPositive() {
        assertEquals(new CubeRoleBudgets(1, 1, 1, 1), CubeRoleBudgets.reservePhysics(2, 2, 1, 1));
        assertEquals(new CubeRoleBudgets(1, 1, 1048575, Long.MAX_VALUE - 1),
            CubeRoleBudgets.reservePhysics(1048576, Long.MAX_VALUE, 1048575, Long.MAX_VALUE - 1));
        assertThrows(IllegalArgumentException.class, () -> CubeRoleBudgets.reservePhysics(10, 100, 10, 1));
        assertThrows(IllegalArgumentException.class, () -> CubeRoleBudgets.reservePhysics(10, 100, 1, 100));
        assertThrows(IllegalArgumentException.class, () -> CubeRoleBudgets.reservePhysics(10, 100, 11, 1));
        assertThrows(IllegalArgumentException.class, () -> CubeRoleBudgets.reservePhysics(10, 100, 1, 101));
        assertThrows(IllegalArgumentException.class, () -> CubeRoleBudgets.reservePhysics(1048577, 2, 1, 1));
    }

    @Test void invalidHelperInputsCannotWrapIntoApparentlyValidRemainders() {
        for (int invalid : new int[] {0, -1, Integer.MIN_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> CubeRoleBudgets.reservePhysics(invalid, 10, 1, 1));
            assertThrows(IllegalArgumentException.class, () -> CubeRoleBudgets.reservePhysics(10, 10, invalid, 1));
        }
        for (long invalid : new long[] {0, -1, Long.MIN_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> CubeRoleBudgets.reservePhysics(10, invalid, 1, 1));
            assertThrows(IllegalArgumentException.class, () -> CubeRoleBudgets.reservePhysics(10, 10, 1, invalid));
        }
    }
}
