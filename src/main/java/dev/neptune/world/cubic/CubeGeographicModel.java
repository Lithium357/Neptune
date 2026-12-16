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
    public record SpawnCandidate(int x, int z) { }
    private final SpawnCandidate spawn;
    private CubeGeographicModel(ComputeBackend compute, RegionalTerrainStore regional, GeographicTerrain terrain, long initializationNanos, SpawnCandidate spawn) {
        this.compute = compute; this.regional = regional; this.terrain = terrain; this.initializationNanos = initializationNanos;
        this.spawn = spawn;
    }
    public static CubeGeographicModel open(Path directory, CubeGeographicSettings settings, ComputeOptions options) throws IOException {
        return open(directory, settings, options, false);
    }
    public static CubeGeographicModel open(Path directory, CubeGeographicSettings settings, ComputeOptions options, boolean findSpawn) throws IOException {
        long start = System.nanoTime();
        var compute = ComputeSelection.open(options, NeptuneMod.LOGGER::info);
        RegionalTerrainStore regional = null;
        try {
            var plan = GeographicPlan.create(settings.generation());
            var landscape = LandscapeStore.open(directory.resolve("landscape.npl.gz"), plan, settings.landscapeSpacing(), compute);
            var glaciers = GlacialStore.open(directory.resolve("glaciers.npi.gz"), landscape);
            regional = new RegionalTerrainStore(directory.resolve("regional"), landscape, settings.regional(), compute);
            var terrain = new GeographicTerrain(landscape, glaciers, regional, compute, settings.surface(), settings.reference());
            var spawn = findSpawn ? findSpawn(terrain) : null;
            return new CubeGeographicModel(compute, regional, terrain, System.nanoTime() - start, spawn);
        } catch (IOException | RuntimeException | Error failure) {
            try { if (regional != null) { regional.close(); } } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            try { compute.close(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    public GeographicTerrain terrain() { return terrain; }
    public SpawnCandidate spawn() {
        if (spawn == null) { throw new IllegalStateException("No new-world spawn search was requested"); }
        return spawn;
    }
    private static SpawnCandidate findSpawn(GeographicTerrain terrain) throws IOException {
        var landscape = terrain.landscape(); var settings = terrain.settings();
        record Candidate(int x, int z, long distance) { }
        var nearest = new java.util.PriorityQueue<Candidate>(java.util.Comparator.comparingLong(Candidate::distance).reversed()
            .thenComparingInt(Candidate::x).thenComparingInt(Candidate::z));
        for (int z = 0; z < landscape.height(); z++) {
            for (int x = 0; x < landscape.width(); x++) {
                int cell = z * landscape.width() + x;
                int elevation = landscape.value(dev.neptune.landscape.LandscapeField.BASE_ELEVATION, cell);
                int temperature = landscape.value(dev.neptune.landscape.LandscapeField.TEMPERATURE, cell);
                if (elevation < settings.seaLevel() + 16 || elevation > settings.seaLevel() + 1200 || temperature < 70 || temperature > 260
                    || landscape.value(dev.neptune.landscape.LandscapeField.ROUGHNESS, cell) > 120
                    || landscape.value(dev.neptune.landscape.LandscapeField.PRECIPITATION, cell) < 250) { continue; }
                int wx = -settings.width() / 2 + x * landscape.spacing(), wz = -settings.length() / 2 + z * landscape.spacing();
                if (!settings.contains(wx, wz)) { continue; }
                var candidate = new Candidate(wx, wz, (long) wx * wx + (long) wz * wz);
                nearest.add(candidate); if (nearest.size() > 128) { nearest.remove(); }
            }
        }
        var ordered = nearest.stream().sorted(java.util.Comparator.comparingLong(Candidate::distance).thenComparingInt(Candidate::x).thenComparingInt(Candidate::z)).toList();
        for (var candidate : ordered) {
            int x = candidate.x(), z = candidate.z(); var column = terrain.column(x, z);
            if (column.water(settings.seaLevel()) != Integer.MIN_VALUE || column.ice() > column.bed()
                || Math.abs(terrain.column(x + 8, z).ground() - column.ground()) > 5
                || Math.abs(terrain.column(x, z + 8).ground() - column.ground()) > 5) { continue; }
            return new SpawnCandidate(x, z);
        }
        throw new IOException("No dry, gently sloping climate-suitable geographic spawn found in bounded search");
    }
    public long initializationNanos() { return initializationNanos; }
    @Override public void close() throws IOException {
        try { regional.close(); } finally { compute.close(); }
    }
}
