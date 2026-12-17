package dev.neptune.config;

import dev.neptune.geography.GenerationSettings;
import dev.neptune.landscape.RegionalSettings;
import dev.neptune.glaciation.SurfaceSettings;
import dev.neptune.network.cubic.CubeStreamLimits;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public record NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface, ClientMemorySettings clientMemory, int maximumVegetationWrites, int referenceCacheMiB, CubeStreamLimits cubeStreams, CubeInterestSettings cubeInterest, CubeMeshingSettings cubeMeshing, CubeInterestSettings cubeSimulation, CubePlayerEditSettings cubePlayerEdits, CubeItemSettings cubeItems) {
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface, ClientMemorySettings clientMemory, int maximumVegetationWrites, int referenceCacheMiB, CubeStreamLimits cubeStreams, CubeInterestSettings cubeInterest, CubeMeshingSettings cubeMeshing, CubeInterestSettings cubeSimulation, CubePlayerEditSettings cubePlayerEdits) {
        this(compute, generation, regional, surface, clientMemory, maximumVegetationWrites, referenceCacheMiB, cubeStreams, cubeInterest, cubeMeshing, cubeSimulation, cubePlayerEdits, CubeItemSettings.defaults());
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface, ClientMemorySettings clientMemory, int maximumVegetationWrites, int referenceCacheMiB, CubeStreamLimits cubeStreams, CubeInterestSettings cubeInterest, CubeMeshingSettings cubeMeshing, CubeInterestSettings cubeSimulation) {
        this(compute, generation, regional, surface, clientMemory, maximumVegetationWrites, referenceCacheMiB, cubeStreams, cubeInterest, cubeMeshing, cubeSimulation, CubePlayerEditSettings.defaults());
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface, ClientMemorySettings clientMemory, int maximumVegetationWrites, int referenceCacheMiB, CubeStreamLimits cubeStreams, CubeInterestSettings cubeInterest, CubeMeshingSettings cubeMeshing) {
        this(compute, generation, regional, surface, clientMemory, maximumVegetationWrites, referenceCacheMiB, cubeStreams, cubeInterest, cubeMeshing, CubeInterestSettings.simulationDefaults());
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface, ClientMemorySettings clientMemory, int maximumVegetationWrites, int referenceCacheMiB, CubeStreamLimits cubeStreams, CubeInterestSettings cubeInterest) {
        this(compute, generation, regional, surface, clientMemory, maximumVegetationWrites, referenceCacheMiB, cubeStreams, cubeInterest, CubeMeshingSettings.defaults());
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface, ClientMemorySettings clientMemory, int maximumVegetationWrites, int referenceCacheMiB, CubeStreamLimits cubeStreams) {
        this(compute, generation, regional, surface, clientMemory, maximumVegetationWrites, referenceCacheMiB, cubeStreams, CubeInterestSettings.defaults());
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface, ClientMemorySettings clientMemory, int maximumVegetationWrites, int referenceCacheMiB) {
        this(compute, generation, regional, surface, clientMemory, maximumVegetationWrites, referenceCacheMiB, CubeStreamLimits.defaults());
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface, ClientMemorySettings clientMemory, int maximumVegetationWrites) {
        this(compute, generation, regional, surface, clientMemory, maximumVegetationWrites, 8);
    }
    public NeptuneConfig {
        java.util.Objects.requireNonNull(cubeStreams);
        java.util.Objects.requireNonNull(cubeInterest);
        java.util.Objects.requireNonNull(cubeMeshing);
        java.util.Objects.requireNonNull(cubeSimulation);
        java.util.Objects.requireNonNull(cubePlayerEdits); java.util.Objects.requireNonNull(cubeItems);
        if (Math.addExact(Math.addExact(cubeStreams.maximumResidentBytes(), cubeStreams.maximumPendingBytes()), cubeMeshing.buildCpuBytes()) > generation.systemBudgetMiB() * 1048576L) {
            throw new IllegalArgumentException("Cube stream and mesh build budgets exceed the configured system memory budget");
        }
        if (referenceCacheMiB < 1 || referenceCacheMiB > 128) { throw new IllegalArgumentException("Invalid underground reference cache budget"); }
        if (maximumVegetationWrites < 1024 || maximumVegetationWrites > 1040384) { throw new IllegalArgumentException("Invalid vegetation write budget"); }
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface, ClientMemorySettings clientMemory) {
        this(compute, generation, regional, surface, clientMemory, 65536);
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface) {
        this(compute, generation, regional, surface, ClientMemorySettings.defaults());
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation, RegionalSettings regional) {
        this(compute, generation, regional, SurfaceSettings.defaults());
    }
    public NeptuneConfig(ComputeOptions compute, GenerationSettings generation) {
        this(compute, generation, RegionalSettings.defaults());
    }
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
            properties.setProperty("world.width", "250000");
            properties.setProperty("world.length", "250000");
            properties.setProperty("world.minY", "-2032");
            properties.setProperty("world.height", "4064");
            properties.setProperty("world.seaLevel", "48");
            properties.setProperty("geography.continents", "5");
            properties.setProperty("geography.plates", "24");
            properties.setProperty("geography.oceanPermille", "750");
            properties.setProperty("geography.tileCells", "128");
            properties.setProperty("geography.cacheMiB", "256");
            properties.setProperty("geography.workingMiB", "256");
            properties.setProperty("geography.workers", Integer.toString(GenerationSettings.defaults(0).workers()));
            properties.setProperty("geography.storageMiB", "16384");
            properties.setProperty("system.memoryBudgetMiB", "24576");
            properties.setProperty("ocean.shelfPermille", "200");
            properties.setProperty("ocean.slopePermille", "350");
            properties.setProperty("ocean.abyssPermille", "300");
            properties.setProperty("ocean.basinPermille", "100");
            properties.setProperty("ocean.deepPermille", "40");
            properties.setProperty("ocean.trenchPermille", "10");
            properties.setProperty("ocean.maximumDepth", "1950");
            properties.setProperty("ocean.hotspotChains", "5");
            properties.setProperty("ocean.islandScalePermille", "1000");
            properties.setProperty("regional.spacing", "16");
            properties.setProperty("regional.tileCells", "64");
            properties.setProperty("regional.erosionPasses", "8");
            properties.setProperty("regional.cacheMiB", "16");
            SurfaceSettings.defaults().write(properties);
            ClientMemorySettings.defaults().write(properties);
            CubeStreamLimits.defaults().write(properties);
            CubeInterestSettings.defaults().write(properties);
            CubeInterestSettings.simulationDefaults().write(properties, "cubes.simulation.");
            CubeMeshingSettings.defaults().write(properties);
            CubePlayerEditSettings.defaults().write(properties); CubeItemSettings.defaults().write(properties);
            properties.setProperty("vegetation.maximumPlannedWrites", "65536");
            properties.setProperty("vegetation.referenceCacheMiB", "8");
            try (var writer = Files.newBufferedWriter(file)) {
                properties.store(writer, "Neptune compute and generation settings. Persisted worlds retain their own geographic settings.");
            }
        }
        return new NeptuneConfig(new ComputeOptions(properties.getProperty("compute.mode", "auto"),
            Integer.parseInt(properties.getProperty("compute.deviceIndex", "0")),
            Math.multiplyExact(Long.parseLong(properties.getProperty("compute.memoryBudgetMiB", "64")), 1024 * 1024)),
            GenerationSettings.fromProperties(properties, 0), RegionalSettings.fromProperties(properties), SurfaceSettings.fromProperties(properties), ClientMemorySettings.fromProperties(properties),
            Integer.parseInt(properties.getProperty("vegetation.maximumPlannedWrites", "65536")),
            Integer.parseInt(properties.getProperty("vegetation.referenceCacheMiB", "8")), CubeStreamLimits.fromProperties(properties), CubeInterestSettings.fromProperties(properties), CubeMeshingSettings.fromProperties(properties),
            CubeInterestSettings.fromProperties(properties, "cubes.simulation.", CubeInterestSettings.simulationDefaults()), CubePlayerEditSettings.fromProperties(properties), CubeItemSettings.fromProperties(properties));
    }
}
