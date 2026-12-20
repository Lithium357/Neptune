package dev.neptune.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CubeProjectionSettingsTest {
    @Test void defaultReservationIncludesWorkAndRetainedInputs() {
        var value = CubeProjectionSettings.defaults();
        assertTrue(value.reservedBytes() > value.retainedBytes() + 32L * 1048576);
        assertTrue(value.reservedBytes() < 128L * 1048576);
    }
    @Test void rejectsUnboundedOrUnderfundedQueues() {
        assertThrows(IllegalArgumentException.class, () -> new CubeProjectionSettings(0, 4L * 1048576, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeProjectionSettings(4097, 4L * 1048576, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeProjectionSettings(1, 1048576, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeProjectionSettings(1, 9L * 1024 * 1048576, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeProjectionSettings(1, 4L * 1048576, 65));
    }
}
