package dev.neptune.config;

import org.junit.jupiter.api.Test;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

class CubeInterestSettingsTest {
    @Test void simulationDistancesAndBudgetsRemainIndependentFromVisualSettings() {
        var properties = new Properties();
        CubeInterestSettings.defaults().write(properties);
        var simulation = new CubeInterestSettings(2, 1, 256, 3, 6, 47, 9, 11);
        simulation.write(properties, "cubes.simulation.");
        assertEquals(CubeInterestSettings.defaults(), CubeInterestSettings.fromProperties(properties));
        assertEquals(simulation, CubeInterestSettings.fromProperties(properties, "cubes.simulation.", CubeInterestSettings.simulationDefaults()));
        properties.setProperty("cubes.simulation.verticalDistance", "10000");
        assertThrows(IllegalArgumentException.class, () -> CubeInterestSettings.fromProperties(properties, "cubes.simulation.", CubeInterestSettings.simulationDefaults()));
        assertEquals(CubeInterestSettings.defaults(), CubeInterestSettings.fromProperties(properties));
    }
    @Test void distancesAndEveryAdmissionLimitRoundTripIndependently() {
        var defaults = CubeInterestSettings.defaults();
        assertEquals(defaults, CubeInterestSettings.fromProperties(new Properties()));
        assertEquals(4, defaults.horizontalDistance()); assertEquals(2, defaults.verticalDistance());
        var configured = new CubeInterestSettings(1, 3, 128, 3, 5, 17, 7, 19);
        var properties = new Properties(); properties.setProperty("unrelated", "retained"); configured.write(properties);
        assertEquals(configured, CubeInterestSettings.fromProperties(properties)); assertEquals("retained", properties.getProperty("unrelated"));
        var limits = configured.limits(53, 123456);
        assertEquals(53, limits.clientResidentCubes()); assertEquals(123456, limits.clientResidentBytes());
        assertEquals(128, limits.maximumTrackedCubes()); assertEquals(5, limits.maximumTransfers());
        assertEquals(17, limits.scansPerTick()); assertEquals(19, limits.completionsPerTick());
    }
    @Test void unsupportedDistanceAndRuntimeBudgetsAreRejectedRatherThanClipped() {
        assertThrows(IllegalArgumentException.class, () -> new CubeInterestSettings(-1, 0, 128, 2, 4, 64, 8, 16));
        assertThrows(IllegalArgumentException.class, () -> new CubeInterestSettings(0, 1025, 128, 2, 4, 64, 8, 16));
        assertThrows(IllegalArgumentException.class, () -> new CubeInterestSettings(32, 32, 65536, 2, 4, 64, 8, 16));
        assertThrows(IllegalArgumentException.class, () -> new CubeInterestSettings(1, 0, 8, 2, 4, 64, 8, 16));
        assertThrows(IllegalArgumentException.class, () -> new CubeInterestSettings(0, 0, 1, 0, 4, 64, 8, 16));
        assertThrows(IllegalArgumentException.class, () -> new CubeInterestSettings(0, 0, 1, 1, 0, 64, 8, 16));
        assertThrows(IllegalArgumentException.class, () -> CubeInterestSettings.defaults().limits(0, 1));
        assertThrows(IllegalArgumentException.class, () -> CubeInterestSettings.defaults().limits(1, 0));
        var properties = new Properties(); properties.setProperty("cubes.interest.horizontalDistance", "999999999999");
        assertThrows(NumberFormatException.class, () -> CubeInterestSettings.fromProperties(properties));
    }
}
