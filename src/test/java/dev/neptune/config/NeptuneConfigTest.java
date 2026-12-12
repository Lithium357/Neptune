package dev.neptune.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class NeptuneConfigTest {
    @TempDir
    Path directory;

    @Test
    void defaultsAreWrittenAndReadWithoutChangingAnExistingConfiguration() throws Exception {
        Path path = directory.resolve("config/neptune.properties");
        assertEquals(ComputeOptions.defaults(), NeptuneConfig.load(path).compute());
        Files.writeString(path, "compute.mode=cpu\ncompute.deviceIndex=2\ncompute.memoryBudgetMiB=8\n");
        assertEquals(new ComputeOptions("cpu", 2, 8L * 1024 * 1024), NeptuneConfig.load(path).compute());
        assertTrue(Files.readString(path).contains("compute.deviceIndex=2"));
    }

    @Test
    void invalidExistingConfigurationFailsWithNoRewrite() throws Exception {
        Path path = directory.resolve("neptune.properties");
        Files.writeString(path, "compute.memoryBudgetMiB=-1\n");
        assertThrows(IllegalArgumentException.class, () -> NeptuneConfig.load(path));
        assertEquals("compute.memoryBudgetMiB=-1\n", Files.readString(path));
    }

    @Test
    void worldDimensionsAndBudgetsAreConfigurableAndSeedCanBeBoundToAWorld() throws Exception {
        Path path = directory.resolve("neptune.properties");
        Files.writeString(path, "world.width=80000\nworld.length=120000\nworld.minY=-512\nworld.height=1024\n"
            + "geography.cacheMiB=8\ngeography.workingMiB=16\ngeography.workers=2\n");
        var settings = NeptuneConfig.load(path).generation().withSeed(177);
        assertEquals(80000, settings.width());
        assertEquals(120000, settings.length());
        assertEquals(-512, settings.minY());
        assertEquals(1024, settings.height());
        assertEquals(177, settings.seed());
        assertEquals(8, settings.cacheMiB());
        assertEquals(2, settings.workers());
    }
    @Test
    void vegetationWriteBudgetIsConfigurableAndInvalidBudgetsFail() throws Exception {
        Path path = directory.resolve("vegetation.properties");
        assertEquals(65536, NeptuneConfig.load(path).maximumVegetationWrites());
        Files.writeString(path, "vegetation.maximumPlannedWrites=4096\n");
        assertEquals(4096, NeptuneConfig.load(path).maximumVegetationWrites());
        Files.writeString(path, "vegetation.maximumPlannedWrites=0\n");
        assertThrows(IllegalArgumentException.class, () -> NeptuneConfig.load(path));
    }
    @Test
    void undergroundReferenceCacheBudgetIsValidatedAndConfigurable() throws Exception {
        Path path = directory.resolve("reference.properties");
        assertEquals(8, NeptuneConfig.load(path).referenceCacheMiB());
        Files.writeString(path, "vegetation.referenceCacheMiB=1\n");
        assertEquals(1, NeptuneConfig.load(path).referenceCacheMiB());
        Files.writeString(path, "vegetation.referenceCacheMiB=0\n");
        assertThrows(IllegalArgumentException.class, () -> NeptuneConfig.load(path));
    }

    @Test
    void cubeStreamBudgetsAreWrittenValidatedAndBoundedBySystemConfiguration() throws Exception {
        Path path = directory.resolve("streams.properties");
        assertEquals(dev.neptune.network.cubic.CubeStreamLimits.defaults(), NeptuneConfig.load(path).cubeStreams());
        assertTrue(Files.readString(path).contains("cubes.stream.residentBytes=134217728"));
        assertEquals(CubeInterestSettings.defaults(), NeptuneConfig.load(path).cubeInterest());
        assertTrue(Files.readString(path).contains("cubes.interest.verticalDistance=2"));
        assertEquals(CubeMeshingSettings.defaults(), NeptuneConfig.load(path).cubeMeshing());
        assertTrue(Files.readString(path).contains("cubes.mesh.buildCpuBytes=134217728"));
        Files.writeString(path, "cubes.stream.maximumResidentCubes=4096\ncubes.stream.residentBytes=8388608\n");
        assertEquals(4096, NeptuneConfig.load(path).cubeStreams().maximumResidentCubes());
        assertEquals(8388608, NeptuneConfig.load(path).cubeStreams().maximumResidentBytes());
        String excessive = "cubes.stream.residentBytes=30000000000\n";
        Files.writeString(path, excessive);
        assertThrows(IllegalArgumentException.class, () -> NeptuneConfig.load(path));
        assertEquals(excessive, Files.readString(path));
    }
}
