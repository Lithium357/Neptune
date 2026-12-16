package dev.neptune.world.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import dev.neptune.cubic.CubeGeographicSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GeographicTerrain;
import dev.neptune.glaciation.GlacialStore;
import dev.neptune.landscape.LandscapeStore;
import dev.neptune.landscape.RegionalTerrainStore;
import java.nio.file.Path;
import java.io.IOException;

/** Background-opened saved geographic model. Close only after its borrowing terrain and sky workers drain. */
public final class CubeGeographicModel implements AutoCloseable {
    private final ComputeBackend compute;
    private final RegionalTerrainStore regional;
    private final GeographicTerrain terrain;
    private final long initializationNanos;
    private CubeGeographicModel(ComputeBackend compute, RegionalTerrainStore regional, GeographicTerrain terrain, long initializationNanos) {
        this.compute = compute; this.regional = regional; this.terrain = terrain; this.initializationNanos = initializationNanos;
    }
    public static CubeGeographicModel open(Path directory, CubeGeographicSettings settings, ComputeOptions options) throws IOException {
        long start = System.nanoTime();
        var compute = ComputeSelection.open(options, NeptuneMod.LOGGER::info);
        RegionalTerrainStore regional = null;
        try {
            var plan = GeographicPlan.create(settings.generation());
            var landscape = LandscapeStore.open(directory.resolve("landscape.npl.gz"), plan, settings.landscapeSpacing(), compute);
            var glaciers = GlacialStore.open(directory.resolve("glaciers.npi.gz"), landscape);
            regional = new RegionalTerrainStore(directory.resolve("regional"), landscape, settings.regional(), compute);
            var terrain = new GeographicTerrain(landscape, glaciers, regional, compute, settings.surface(), settings.reference());
            return new CubeGeographicModel(compute, regional, terrain, System.nanoTime() - start);
        } catch (IOException | RuntimeException | Error failure) {
            try { if (regional != null) { regional.close(); } } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            try { compute.close(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    public GeographicTerrain terrain() { return terrain; }
    public long initializationNanos() { return initializationNanos; }
    @Override public void close() throws IOException {
        try { regional.close(); } finally { compute.close(); }
    }
}
