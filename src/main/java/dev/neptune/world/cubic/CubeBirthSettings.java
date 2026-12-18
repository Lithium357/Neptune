package dev.neptune.world.cubic;

import dev.neptune.config.NeptuneConfig;
import dev.neptune.cubic.*;
import dev.neptune.geography.*;

/** Concrete initial budgets for the explicitly selected cubic preset, persisted before player admission. */
final class CubeBirthSettings {
    static CubeBootstrapSelection create(NeptuneConfig config, long seed, net.minecraft.registry.RegistryWrapper.WrapperLookup registries) {
        var configured = config.generation();
        var generation = configured.cubic() ? configured.withSeed(seed) : new GenerationSettings(seed, configured.width(), configured.length(),
            -12288, 24576, 48, configured.continents(), configured.plates(), configured.oceanPermille(), configured.tileCells(),
            configured.cacheMiB(), configured.workingMiB(), configured.systemBudgetMiB(), configured.workers(), configured.storageBudgetMiB(), OceanProfile.cubicDefaults(), true);
        var visual = config.cubeInterest(); var physics = config.cubeSimulation();
        int columns = visual.maximumTrackedCubes();
        long ray = NativeCubeSkyCache.CERTIFICATE_BYTES;
        var geographic = new CubeGeographicSettings(2, "1.21.11", generation, 256, config.regional(), config.surface(),
            GeographicTerrain.Limits.forBudget(Math.min(config.referenceCacheMiB(), generation.cacheMiB()) * 1048576L),
            new CubeResidency.Limits(columns * ray, ray, 64L * 1048576, NativeCubeSkyColumns.WORKING_BYTES, 2, 32, Math.min(65536, columns * 2)),
            columns * ray * 2, columns, 3600000000000L, NativeCubeForest.capture(registries));
        long clientBytes = config.cubeStreams().maximumResidentBytes();
        var roles = new CubeRoleBudgets(visual.maximumTrackedCubes(), clientBytes - clientBytes / 4, physics.maximumTrackedCubes(), clientBytes / 4);
        roles.requireWithin(config.cubeStreams().maximumResidentCubes(), clientBytes);
        return new CubeBootstrapSelection(7, CubeBootstrapSelection.TREE_GEOGRAPHIC, NativeGeographicCubeGenerator.definition(geographic), visual, physics, roles,
            new CubeResidency.Limits(Math.max(16, generation.cacheMiB()) * 1048576L, 1048576,
                Math.max(64, generation.workingMiB()) * 1048576L, 32L * 1048576, Math.min(2, generation.workers()), 64,
                Math.min(65536, Math.max(256, visual.maximumTrackedCubes() + physics.maximumTrackedCubes()))),
            generation.storageBudgetMiB() * 1048576L, 60000000000L, geographic, config.cubePlayerEdits(), config.cubeItems());
    }
}
