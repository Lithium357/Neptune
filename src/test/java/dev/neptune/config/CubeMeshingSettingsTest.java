package dev.neptune.config;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class CubeMeshingSettingsTest {
    private static final long MIB = 1048576L;
    private static final String[] KEYS = {"layerBytes", "vertexBytes", "buildCpuBytes", "workingBytesPerJob", "gpuBytes",
        "workers", "pendingJobs", "scansPerTick", "uploadsPerTick", "uploadBudgetNanos"};

    @Test void exactDefaultsMatchEmptyPropertiesAndPersistEveryBudget() {
        var defaults = CubeMeshingSettings.defaults();
        assertEquals(4 * MIB, defaults.layerBytes());
        assertEquals(16 * MIB, defaults.vertexBytes());
        assertEquals(128 * MIB, defaults.buildCpuBytes());
        assertEquals(48 * MIB, defaults.workingBytesPerJob());
        assertEquals(128 * MIB, defaults.gpuBytes());
        assertEquals(2, defaults.workers());
        assertEquals(2, defaults.pendingJobs());
        assertEquals(32, defaults.scansPerTick());
        assertEquals(1, defaults.uploadsPerTick());
        assertEquals(2000000, defaults.uploadBudgetNanos());
        assertEquals(defaults, CubeMeshingSettings.fromProperties(new Properties()));
        var properties = new Properties(); defaults.write(properties);
        for (String key : KEYS) { assertNotNull(properties.getProperty("cubes.mesh." + key), key); }
        assertEquals(defaults, CubeMeshingSettings.fromProperties(properties));
    }

    @Test void configuredFiniteWorkerJobAndUploadCapsRoundTripWithoutLosingBytesOrNanoseconds() {
        var settings = new CubeMeshingSettings(4096, 8192, 3 * MIB + 17, 2 * MIB + 16384,
            7 * MIB + 31, 3, 7, 17, 5, 1234567);
        var properties = new Properties(); properties.setProperty("unrelated.setting", "retained");
        settings.write(properties);
        assertEquals("3", properties.getProperty("cubes.mesh.workers"));
        assertEquals("7", properties.getProperty("cubes.mesh.pendingJobs"));
        assertEquals("17", properties.getProperty("cubes.mesh.scansPerTick"));
        assertEquals("5", properties.getProperty("cubes.mesh.uploadsPerTick"));
        assertEquals("1234567", properties.getProperty("cubes.mesh.uploadBudgetNanos"));
        assertEquals(Long.toString(3 * MIB + 17), properties.getProperty("cubes.mesh.buildCpuBytes"));
        assertEquals("retained", properties.getProperty("unrelated.setting"));
        assertEquals(settings, CubeMeshingSettings.fromProperties(properties));
    }

    @Test void workingReservationIncludesTwoVertexCopiesAndTwoMiBAndMustFitCpuBudget() {
        int vertexBytes = 10 * (int) MIB;
        long minimumWorking = 2L * vertexBytes + 2 * MIB;
        assertDoesNotThrow(() -> configured(4 * (int) MIB, vertexBytes, minimumWorking, minimumWorking, 128 * MIB));
        assertThrows(IllegalArgumentException.class, () -> configured(4 * (int) MIB, vertexBytes, minimumWorking,
            minimumWorking - 1, 128 * MIB), "Working capacity cannot omit even one byte of its declared reservation");
        assertThrows(IllegalArgumentException.class, () -> configured(4 * (int) MIB, vertexBytes, minimumWorking - 1,
            minimumWorking, 128 * MIB), "One accepted working job must fit CPU admission before allocation");
        assertDoesNotThrow(() -> configured(4 * (int) MIB, vertexBytes, minimumWorking + 100,
            minimumWorking, 128 * MIB));
    }

    @Test void fixedLayerTotalVertexAndFourGiBGpuBoundsRejectOverflowingMeshClaims() {
        long maximumGpu = 4L * 1024 * MIB;
        assertDoesNotThrow(() -> configured(4096, 4096, 2 * MIB + 8192, 2 * MIB + 8192, 4096));
        assertDoesNotThrow(() -> new CubeMeshingSettings(32 * (int) MIB, 64 * (int) MIB,
            130 * MIB, 130 * MIB, maximumGpu, 8, 64, 4096, 64, 100000000));
        assertThrows(IllegalArgumentException.class, () -> configured(4095, 4096, 48 * MIB, 48 * MIB, 128 * MIB));
        assertThrows(IllegalArgumentException.class, () -> configured(32 * (int) MIB + 1, 64 * (int) MIB,
            130 * MIB, 130 * MIB, 128 * MIB));
        assertThrows(IllegalArgumentException.class, () -> configured(8192, 8191, 48 * MIB, 48 * MIB, 128 * MIB));
        assertThrows(IllegalArgumentException.class, () -> configured(32 * (int) MIB, 64 * (int) MIB + 1,
            132 * MIB, 132 * MIB, 128 * MIB));
        assertThrows(IllegalArgumentException.class, () -> configured(4096, 4096, 48 * MIB, 48 * MIB, 4095));
        assertThrows(IllegalArgumentException.class, () -> configured(4096, 4096, 48 * MIB, 48 * MIB, maximumGpu + 1));
        assertThrows(IllegalArgumentException.class, () -> configured(4096, 4096, 48 * MIB, 48 * MIB, Long.MAX_VALUE));
    }

    @Test void workerQueueScanUploadCountAndTimeRangesAreFiniteAndRespectDependentJobCapacity() {
        assertDoesNotThrow(() -> execution(1, 1, 1, 1, 100000));
        assertDoesNotThrow(() -> execution(8, 64, 4096, 64, 100000000));
        for (int workers : new int[]{0, -1, 9, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> execution(workers, 64, 32, 1, 2000000));
        }
        assertThrows(IllegalArgumentException.class, () -> execution(3, 2, 32, 1, 2000000));
        for (int jobs : new int[]{0, -1, 65, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> execution(1, jobs, 32, 1, 2000000));
        }
        for (int scans : new int[]{0, -1, 4097, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> execution(1, 1, scans, 1, 2000000));
        }
        for (int uploads : new int[]{0, -1, 65, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> execution(1, 1, 32, uploads, 2000000));
        }
        for (long nanos : new long[]{0, -1, 99999, 100000001, Long.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> execution(1, 1, 32, 1, nanos));
        }
    }

    @Test void malformedNegativeAndOverflowingPropertyValuesCannotBecomeValidBudgets() {
        for (String key : KEYS) {
            var properties = new Properties(); properties.setProperty("cubes.mesh." + key, "not-a-number");
            assertThrows(NumberFormatException.class, () -> CubeMeshingSettings.fromProperties(properties), key);
            properties.setProperty("cubes.mesh." + key, "-1");
            assertThrows(IllegalArgumentException.class, () -> CubeMeshingSettings.fromProperties(properties), key);
            properties.setProperty("cubes.mesh." + key, "9223372036854775808");
            assertThrows(NumberFormatException.class, () -> CubeMeshingSettings.fromProperties(properties), key);
        }
        for (String key : new String[]{"layerBytes", "vertexBytes", "workers", "pendingJobs", "scansPerTick", "uploadsPerTick"}) {
            var properties = new Properties();
            properties.setProperty("cubes.mesh." + key, Long.toString((long) Integer.MAX_VALUE + 1));
            assertThrows(ArithmeticException.class, () -> CubeMeshingSettings.fromProperties(properties), key);
            properties.setProperty("cubes.mesh." + key, Long.toString(Long.MAX_VALUE));
            assertThrows(ArithmeticException.class, () -> CubeMeshingSettings.fromProperties(properties), key);
        }
    }

    @Test void individualOverridesKeepOtherDefaultsButCannotEvadeWorkingAndQueueDependencies() {
        var properties = new Properties(); properties.setProperty("cubes.mesh.workers", "3");
        assertThrows(IllegalArgumentException.class, () -> CubeMeshingSettings.fromProperties(properties));
        properties.setProperty("cubes.mesh.pendingJobs", "6");
        var configured = CubeMeshingSettings.fromProperties(properties);
        assertEquals(3, configured.workers()); assertEquals(6, configured.pendingJobs());
        assertEquals(CubeMeshingSettings.defaults().vertexBytes(), configured.vertexBytes());
        assertEquals(CubeMeshingSettings.defaults().gpuBytes(), configured.gpuBytes());
        properties.setProperty("cubes.mesh.vertexBytes", Long.toString(32 * MIB));
        assertThrows(IllegalArgumentException.class, () -> CubeMeshingSettings.fromProperties(properties),
            "Larger vertices need a correspondingly larger working reservation");
        properties.setProperty("cubes.mesh.workingBytesPerJob", Long.toString(66 * MIB));
        assertEquals(66 * MIB, CubeMeshingSettings.fromProperties(properties).workingBytesPerJob());
        properties.setProperty("cubes.mesh.buildCpuBytes", Long.toString(66 * MIB - 1));
        assertThrows(IllegalArgumentException.class, () -> CubeMeshingSettings.fromProperties(properties));
    }

    private static CubeMeshingSettings configured(int layer, int vertices, long cpu, long working, long gpu) {
        return new CubeMeshingSettings(layer, vertices, cpu, working, gpu, 2, 2, 32, 1, 2000000);
    }
    private static CubeMeshingSettings execution(int workers, int jobs, int scans, int uploads, long nanos) {
        return new CubeMeshingSettings(4 * (int) MIB, 16 * (int) MIB, 128 * MIB, 48 * MIB, 128 * MIB,
            workers, jobs, scans, uploads, nanos);
    }
}
