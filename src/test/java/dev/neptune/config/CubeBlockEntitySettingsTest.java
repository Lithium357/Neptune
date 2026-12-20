package dev.neptune.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CubeBlockEntitySettingsTest {
    @Test void defaultReservationIncludesInstancesWorkAndOwnerIndexes() {
        var limits = CubeBlockEntitySettings.defaults();
        assertTrue(limits.reservedBytes() > limits.instanceBytes() + 32L * 1048576);
        assertTrue(limits.reservedBytes() < 512L * 1048576);
        assertTrue(CubeBlockEntitySettings.entityBytes(512 * 1024) < limits.instanceBytes());
    }
    @Test void rejectsUnboundedQueuesAndPerTickWork() {
        assertThrows(IllegalArgumentException.class, () -> new CubeBlockEntitySettings(0, 1, 1048576, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeBlockEntitySettings(1, 65537, 1048576, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeBlockEntitySettings(1, 1, 1048576, 65, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeBlockEntitySettings(1, 1, 1048576, 1, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeBlockEntitySettings(1, 1, 1048576, 1, 1, 1201));
    }
    @Test void rejectsUnderfundedOrExcessiveMemoryAndNegativeNativeSizes() {
        assertThrows(IllegalArgumentException.class, () -> new CubeBlockEntitySettings(1, 1, 1048575, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeBlockEntitySettings(1, 1, 9L * 1024 * 1048576, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> CubeBlockEntitySettings.entityBytes(-1));
    }
}
