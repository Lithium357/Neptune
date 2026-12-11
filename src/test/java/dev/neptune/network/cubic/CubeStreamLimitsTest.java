package dev.neptune.network.cubic;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class CubeStreamLimitsTest {
    private static final long MIB = 1048576;

    @Test void defaultsAndEmptyConfigurationAgreeOnEveryRuntimeBudget() {
        var defaults = CubeStreamLimits.defaults();
        assertEquals(32768, defaults.maximumResidentCubes());
        assertEquals(128 * MIB, defaults.maximumResidentBytes());
        assertEquals(64, defaults.maximumPendingMessages());
        assertEquals(4 * MIB, defaults.maximumPendingBytes());
        assertEquals(8, defaults.messagesPerTick());
        assertEquals(2000000, defaults.decodeBudgetNanos());
        assertEquals(8, defaults.maximumInFlight());
        assertEquals(10000000000L, defaults.receiptTimeoutNanos());
        assertEquals(defaults, CubeStreamLimits.fromProperties(new Properties()));
    }

    @Test void configuredUnitsRoundTripAndUnrelatedPropertiesRemainIntact() {
        var configured = new CubeStreamLimits(4096, 96 * MIB, 32, 6 * MIB, 4, 1500000, 6, 30000000000L);
        var properties = new Properties();
        properties.setProperty("unrelated.setting", "retained");
        configured.write(properties);
        assertEquals("" + 96 * MIB, properties.getProperty("cubes.stream.residentBytes"));
        assertEquals("" + 6 * MIB, properties.getProperty("cubes.stream.pendingBytes"));
        assertEquals("1500000", properties.getProperty("cubes.stream.decodeBudgetNanos"));
        assertEquals("30000000000", properties.getProperty("cubes.stream.receiptTimeoutNanos"));
        assertEquals("retained", properties.getProperty("unrelated.setting"));
        assertEquals(configured, CubeStreamLimits.fromProperties(properties));
        var defaults = new Properties();
        CubeStreamLimits.defaults().write(defaults);
        assertEquals(CubeStreamLimits.defaults(), CubeStreamLimits.fromProperties(defaults));
    }

    @Test void preciseBudgetsRoundTripWithoutTruncationAndOverrideLegacyUnits() {
        var configured = new CubeStreamLimits(1, MIB + 1, 1, 131073, 1, 100001, 1, 1000000001L);
        var properties = new Properties();
        properties.setProperty("cubes.stream.residentMiB", "999");
        properties.setProperty("cubes.stream.pendingMiB", "999");
        properties.setProperty("cubes.stream.decodeBudgetMicros", "999");
        properties.setProperty("cubes.stream.receiptTimeoutSeconds", "999");
        configured.write(properties);
        assertEquals(configured, CubeStreamLimits.fromProperties(properties));
    }

    @Test void individualOverridesPreserveAllOtherDefaultsAndRespectDependentLimits() {
        var properties = new Properties();
        properties.setProperty("cubes.stream.maximumResidentCubes", "2048");
        properties.setProperty("cubes.stream.residentMiB", "32");
        var parsed = CubeStreamLimits.fromProperties(properties);
        assertEquals(2048, parsed.maximumResidentCubes());
        assertEquals(32 * MIB, parsed.maximumResidentBytes());
        assertEquals(CubeStreamLimits.defaults().maximumPendingBytes(), parsed.maximumPendingBytes());
        assertEquals(CubeStreamLimits.defaults().decodeBudgetNanos(), parsed.decodeBudgetNanos());
        properties.setProperty("cubes.stream.maximumPendingMessages", "4");
        assertThrows(IllegalArgumentException.class, () -> CubeStreamLimits.fromProperties(properties),
            "Reducing pending capacity must also respect tick and inflight limits");
        properties.setProperty("cubes.stream.messagesPerTick", "4");
        properties.setProperty("cubes.stream.maximumInFlight", "4");
        assertEquals(4, CubeStreamLimits.fromProperties(properties).maximumInFlight());
    }

    @Test void constructorAcceptsBoundaryBudgetsAndRejectsEveryOutOfRangeDimension() {
        assertDoesNotThrow(() -> new CubeStreamLimits(1, MIB, 1, 131072, 1, 100000, 1, 1000000000L));
        assertDoesNotThrow(() -> new CubeStreamLimits(1048576, 1024 * MIB, 4096, 64 * MIB, 4096, 100000000, 4096, 300000000000L));
        var invalid = new long[][]{
            {0, 128 * MIB, 64, 4 * MIB, 8, 2000000, 8, 10000000000L},
            {1048577, 128 * MIB, 64, 4 * MIB, 8, 2000000, 8, 10000000000L},
            {32768, MIB - 1, 64, 4 * MIB, 8, 2000000, 8, 10000000000L},
            {32768, 128 * MIB, 0, 4 * MIB, 8, 2000000, 8, 10000000000L},
            {32768, 128 * MIB, 4097, 4 * MIB, 8, 2000000, 8, 10000000000L},
            {32768, 128 * MIB, 64, 131071, 8, 2000000, 8, 10000000000L},
            {32768, 128 * MIB, 64, 4 * MIB, 0, 2000000, 8, 10000000000L},
            {32768, 128 * MIB, 64, 4 * MIB, 65, 2000000, 8, 10000000000L},
            {32768, 128 * MIB, 64, 4 * MIB, 8, 99999, 8, 10000000000L},
            {32768, 128 * MIB, 64, 4 * MIB, 8, 100000001, 8, 10000000000L},
            {32768, 128 * MIB, 64, 4 * MIB, 8, 2000000, 0, 10000000000L},
            {32768, 128 * MIB, 64, 4 * MIB, 8, 2000000, 65, 10000000000L},
            {32768, 128 * MIB, 64, 4 * MIB, 8, 2000000, 8, 999999999L},
            {32768, 128 * MIB, 64, 4 * MIB, 8, 2000000, 8, 300000000001L}
        };
        for (long[] budget : invalid) {
            assertThrows(IllegalArgumentException.class, () -> new CubeStreamLimits((int) budget[0], budget[1], (int) budget[2],
                budget[3], (int) budget[4], budget[5], (int) budget[6], budget[7]));
        }
    }

    @Test void configurationRejectsMalformedNegativeAndOverflowingUnitConversions() {
        for (String key : new String[]{"cubes.stream.maximumResidentCubes", "cubes.stream.residentMiB", "cubes.stream.maximumPendingMessages",
            "cubes.stream.pendingMiB", "cubes.stream.messagesPerTick", "cubes.stream.decodeBudgetMicros", "cubes.stream.maximumInFlight",
            "cubes.stream.receiptTimeoutSeconds"}) {
            var malformed = new Properties();
            malformed.setProperty(key, "not-a-number");
            assertThrows(NumberFormatException.class, () -> CubeStreamLimits.fromProperties(malformed), key);
            malformed.setProperty(key, "-1");
            assertThrows(IllegalArgumentException.class, () -> CubeStreamLimits.fromProperties(malformed), key);
        }
        for (String key : new String[]{"cubes.stream.residentMiB", "cubes.stream.pendingMiB", "cubes.stream.decodeBudgetMicros",
            "cubes.stream.receiptTimeoutSeconds"}) {
            var overflowing = new Properties();
            overflowing.setProperty(key, Long.toString(Long.MAX_VALUE));
            assertThrows(ArithmeticException.class, () -> CubeStreamLimits.fromProperties(overflowing), key);
        }
    }

    @Test void overflowingMiBConversionsCannotWrapIntoPlausiblePositiveBudgets() {
        // 2^44 MiB wraps to zero bytes with unchecked multiplication; add a valid-looking budget.
        long overflowingMiB = (1L << 44) + 128;
        for (String key : new String[]{"cubes.stream.residentMiB", "cubes.stream.pendingMiB"}) {
            var properties = new Properties();
            properties.setProperty(key, Long.toString(overflowingMiB));
            assertThrows(ArithmeticException.class, () -> CubeStreamLimits.fromProperties(properties),
                "A huge configured memory budget must not wrap into an apparently valid 128MiB value");
        }
    }
}
