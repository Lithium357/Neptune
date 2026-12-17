package dev.neptune.config;

import org.junit.jupiter.api.Test;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

class CubeItemSettingsTest {
    @Test void savedBudgetsRoundTripAndReserveBothWindowsAndReplay() {
        var value = CubeItemSettings.defaults(); var properties = new Properties(); value.write(properties);
        assertEquals(value, CubeItemSettings.fromProperties(properties));
        assertTrue(value.maximumCubes() >= 2 * 27);
        assertTrue(value.batchBytes() >= (long) value.maximumCubes() * value.payloadBytes() + 16384);
        assertTrue(value.diskBytes() >= 2L * value.batchBytes() + dev.neptune.cubic.CubeItemTransferJournal.diskBytes(value.payloadBytes()) + 1048576);
        assertTrue(value.workingBytes() < 3L * 1024 * 1048576);
    }
    @Test void undersizedOrUnboundedProfilesAreRejectedBeforeOpeningAWorld() {
        for (var entry : new String[][] {
            {"maximumCubes", "4096"}, {"maximumEntities", "2147483647"}, {"entitiesPerCube", "257"},
            {"payloadBytes", "1048577"}, {"itemBytes", "1048576"}, {"batchBytes", "16777216"},
            {"diskBytes", "67108864"}, {"saveTicks", "0"}
        }) {
            var properties = new Properties(); properties.setProperty("cubes.items." + entry[0], entry[1]);
            assertThrows(IllegalArgumentException.class, () -> CubeItemSettings.fromProperties(properties), entry[0]);
        }
        var d = CubeItemSettings.defaults();
        assertThrows(IllegalArgumentException.class, () -> new CubeItemSettings(1, d.diskBytes(), d.maximumCubes(), d.maximumEntities(),
            d.entitiesPerCube(), d.payloadBytes(), d.itemBytes(), d.batchBytes(), d.saveTicks()));
    }
}
