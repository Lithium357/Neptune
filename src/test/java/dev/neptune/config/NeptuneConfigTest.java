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
}
