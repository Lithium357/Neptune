package dev.neptune.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public record NeptuneConfig(ComputeOptions compute) {
    public static NeptuneConfig load(Path file) throws IOException {
        Properties properties = new Properties();
        if (Files.exists(file)) {
            try (var reader = Files.newBufferedReader(file)) {
                properties.load(reader);
            }
        } else {
            Files.createDirectories(file.getParent());
            properties.setProperty("compute.mode", "auto");
            properties.setProperty("compute.deviceIndex", "0");
            properties.setProperty("compute.memoryBudgetMiB", "64");
            try (var writer = Files.newBufferedWriter(file)) {
                properties.store(writer, "Neptune Milestone 0 compute settings. World generation settings arrive in Milestone 1.");
            }
        }
        return new NeptuneConfig(new ComputeOptions(properties.getProperty("compute.mode", "auto"),
            Integer.parseInt(properties.getProperty("compute.deviceIndex", "0")),
            Math.multiplyExact(Long.parseLong(properties.getProperty("compute.memoryBudgetMiB", "64")), 1024 * 1024)));
    }
}
