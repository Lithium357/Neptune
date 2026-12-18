package dev.neptune.cubic;

import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicTerrain;
import dev.neptune.landscape.RegionalSettings;
import dev.neptune.glaciation.SurfaceSettings;
import java.util.Objects;

/** Saved geometry and explicit source budgets; hardware/backend selection remains a local runtime choice. */
public record CubeGeographicSettings(int format, String minecraft, GenerationSettings generation, int landscapeSpacing,
    RegionalSettings regional, SurfaceSettings surface, GeographicTerrain.Limits reference,
    CubeResidency.Limits sky, long retainedSkyBytes, int maximumSkyColumns, long initializationTimeoutNanos, CubeTreeSettings trees) {
    public CubeGeographicSettings(int format, String minecraft, GenerationSettings generation, int landscapeSpacing,
        RegionalSettings regional, SurfaceSettings surface, GeographicTerrain.Limits reference, CubeResidency.Limits sky,
        long retainedSkyBytes, int maximumSkyColumns, long initializationTimeoutNanos) {
        this(format, minecraft, generation, landscapeSpacing, regional, surface, reference, sky, retainedSkyBytes, maximumSkyColumns, initializationTimeoutNanos, null);
    }
    public CubeGeographicSettings {
        Objects.requireNonNull(generation); Objects.requireNonNull(regional); Objects.requireNonNull(surface);
        Objects.requireNonNull(reference); Objects.requireNonNull(sky);
        if ((format != 1 || trees != null) && (format != 2 || trees == null) || !"1.21.11".equals(minecraft) || !generation.cubic() || landscapeSpacing < 128 || landscapeSpacing > 1024
            || (landscapeSpacing & (landscapeSpacing - 1)) != 0 || reference.estimatedBytes() > generation.cacheMiB() * 1048576L
            || maximumSkyColumns < 1 || maximumSkyColumns > 65536 || sky.maximumCubeBytes() != 5120
            || sky.workingPerLoad() != 32L * 1048576 || sky.residentBytes() / 5120 < maximumSkyColumns
            || retainedSkyBytes / 5120 < maximumSkyColumns || initializationTimeoutNanos < 1000000000L
            || initializationTimeoutNanos > 86400000000000L) {
            throw new IllegalArgumentException("Unsupported or under-budget geographic cube source");
        }
    }
    public void requireDefinition(CubeWorldDefinition definition) {
        if (generation.seed() != definition.seed() || generation.width() != definition.width() || generation.length() != definition.length()
            || generation.minY() != definition.minimumY() || generation.height() != definition.height() || generation.seaLevel() != definition.seaLevel()) {
            throw new IllegalArgumentException("Geographic source bounds/seed differ from selected cube dataset");
        }
    }
    public long logicalModelBytes() {
        long cells = ((generation.width() - 1L) / landscapeSpacing + 2) * ((generation.length() - 1L) / landscapeSpacing + 2);
        // Initialization keeps several global field/flow arrays plus bounded regional and reference data.
        return Math.addExact(trees == null ? 0 : trees.retainedBytes(), Math.addExact(Math.multiplyExact(cells, 1024), Math.addExact(regional.cacheMiB() * 1048576L, reference.estimatedBytes())));
    }
}
