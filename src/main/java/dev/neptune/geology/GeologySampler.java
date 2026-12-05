package dev.neptune.geology;

import dev.neptune.compute.ComputeBackend;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GridRequest;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.RegionalTerrainStore;

import java.io.IOException;

public final class GeologySampler {
    private final LandscapeDataset landscape;
    private final RegionalTerrainStore regional;
    private final ComputeBackend backend;

    public record Metrics(double hostMilliseconds, double kernelMilliseconds, double transferMilliseconds, long peakDeviceBytes) { }
    public record Batch(GeologyRequest request, int[] materials, Metrics metrics) { }

    public GeologySampler(LandscapeDataset landscape, RegionalTerrainStore regional, ComputeBackend backend) {
        this.landscape = landscape;
        this.regional = regional;
        this.backend = backend;
    }

    public Batch sample(GridRequest grid, int verticalOrigin, int verticalSamples, int verticalSpacing, boolean relative) throws IOException {
        long count = (long) grid.width() * grid.height();
        long outputs = count * verticalSamples;
        long working = count * (GeologyRequest.STRIDE * 24L + GeoField.COUNT * 12L) + outputs * 12 + 16384;
        if (outputs < 1 || outputs > 1048576 || working > landscape.plan().settings().workingMiB() * 1048576L) {
            throw new IllegalArgumentException("Geological sampling exceeds configured working budget; use a smaller batch");
        }
        long start = System.nanoTime();
        var geography = backend.geography(landscape.plan(), grid);
        int[] columns = new int[Math.toIntExact(count * GeologyRequest.STRIDE)];
        int[] geographic = new int[GeoField.COUNT];
        for (int index = 0; index < count; index++) {
            int x = grid.originX() + index % grid.width() * grid.spacing();
            int z = grid.originZ() + index / grid.width() * grid.spacing();
            System.arraycopy(geography.values(), index * GeoField.COUNT, geographic, 0, GeoField.COUNT);
            var surface = landscape.sample(x, z, geographic);
            if (regional != null) { surface = regional.refine(x, z, surface); }
            int offset = index * GeologyRequest.STRIDE;
            columns[offset + GeologyRequest.SURFACE] = surface.elevation();
            columns[offset + GeologyRequest.WATER] = surface.waterLevel();
            columns[offset + GeologyRequest.RUNOFF] = surface.accumulation();
            columns[offset + GeologyRequest.TEMPERATURE] = surface.temperature();
            columns[offset + GeologyRequest.PRECIPITATION] = surface.precipitation();
            columns[offset + GeologyRequest.PLATE] = geographic[GeoField.PLATE.ordinal()];
            columns[offset + GeologyRequest.MOUNTAIN] = geographic[GeoField.MOUNTAIN_INFLUENCE.ordinal()];
            columns[offset + GeologyRequest.VOLCANIC] = geographic[GeoField.VOLCANIC_INFLUENCE.ordinal()];
            columns[offset + GeologyRequest.VOLCANIC_FEATURE] = geographic[GeoField.VOLCANIC_FEATURE.ordinal()];
            columns[offset + GeologyRequest.BOUNDARY] = geographic[GeoField.BOUNDARY.ordinal()];
            columns[offset + GeologyRequest.CONTINENTALNESS] = geographic[GeoField.CONTINENTALNESS.ordinal()];
            columns[offset + GeologyRequest.OCEAN_REGION] = geographic[GeoField.OCEAN_REGION.ordinal()];
        }
        var request = new GeologyRequest(landscape.plan().settings(), grid, columns, verticalOrigin, verticalSamples, verticalSpacing, relative);
        var result = backend.geology(request);
        return new Batch(request, result.values(), new Metrics((System.nanoTime() - start) / 1e6,
            geography.kernelMilliseconds() + result.kernelMilliseconds(), geography.uploadMilliseconds() + geography.downloadMilliseconds()
            + result.uploadMilliseconds() + result.downloadMilliseconds(), Math.max(geography.deviceBytes(), result.deviceBytes())));
    }
}
