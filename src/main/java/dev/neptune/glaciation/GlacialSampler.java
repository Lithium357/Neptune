package dev.neptune.glaciation;

import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeResult;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GridRequest;
import dev.neptune.landscape.RegionalTerrainStore;

import java.io.IOException;

public final class GlacialSampler {
    private final GlacialDataset dataset;
    private final RegionalTerrainStore regional;
    private final ComputeBackend backend;

    public record Batch(GlacialRequest request, ComputeResult result, int[] water, int[] temperature, int[] precipitation,
                        double samplingHostMilliseconds) { }

    public GlacialSampler(GlacialDataset dataset, RegionalTerrainStore regional, ComputeBackend backend) {
        this.dataset = dataset; this.regional = regional; this.backend = backend;
    }

    public Batch sample(GridRequest grid) throws IOException {
        long count = (long) grid.width() * grid.height();
        if (count > 65536 || count * 256 + 4194304 > dataset.landscape().plan().settings().workingMiB() * 1048576L) {
            throw new IllegalArgumentException("Glacial sampling exceeds working budget");
        }
        long start = System.nanoTime();
        int[] curves = dataset.curves(grid);
        var geography = backend.geography(dataset.landscape().plan(), grid);
        int[] heights = new int[(int) count], water = new int[(int) count], temperature = new int[(int) count], rain = new int[(int) count];
        int[] background = new int[(int) count * GlacialRequest.BACKGROUND_STRIDE];
        int[] geographic = new int[GeoField.COUNT];
        for (int cell = 0; cell < count; cell++) {
            int x = grid.originX() + cell % grid.width() * grid.spacing(), z = grid.originZ() + cell / grid.width() * grid.spacing();
            System.arraycopy(geography.values(), cell * GeoField.COUNT, geographic, 0, GeoField.COUNT);
            var terrain = dataset.landscape().sample(x, z, geographic);
            if (regional != null) { terrain = regional.refine(x, z, terrain); }
            heights[cell] = terrain.elevation(); water[cell] = terrain.waterLevel();
            temperature[cell] = terrain.temperature(); rain[cell] = terrain.precipitation();
            dataset.background(x, z, heights[cell], temperature[cell], background, cell * GlacialRequest.BACKGROUND_STRIDE);
        }
        var request = new GlacialRequest(dataset.landscape().plan().settings(), grid, heights, curves, background);
        var result = backend.glacial(request);
        return new Batch(request, result, water, temperature, rain, (System.nanoTime() - start) / 1e6);
    }
}
