package dev.neptune.geography;

import dev.neptune.compute.ComputeBackend;
import dev.neptune.geology.GeologyRequest;
import dev.neptune.glaciation.*;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.RegionalTerrainStore;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Objects;

/** Shared immutable terrain sampling with finite caches; blocking callers must be generation workers. */
public final class GeographicTerrain {
    public static final int VERSION = 1;
    public record Limits(int columns, int surfaces, int regions) {
        public Limits {
            if (columns < 256 || columns > 65536 || surfaces < 1 || surfaces > 65536 || regions < 1 || regions > 256) {
                throw new IllegalArgumentException("Invalid bounded terrain cache limits");
            }
        }
        public static Limits defaults() { return new Limits(16384, 8192, 32); }
        public static Limits forBudget(long bytes) {
            if (bytes < 1048576) { throw new IllegalArgumentException("Terrain reference budget must be at least1MiB"); }
            return new Limits((int) Math.min(16384, bytes / 2 / 256), (int) Math.min(8192, bytes / 4 / 128), (int) Math.min(32, bytes / 4 / 65536));
        }
        public long estimatedBytes() { return columns * 256L + surfaces * 128L + regions * 65536L; }
    }
    public record Column(LandscapeDataset.Sample sample, int bed, int ice, int speed, int flowX, int flowZ, int arc,
                         int outlet, int source, boolean glacialContext) {
        public int ground() { return Math.max(bed, ice); }
        public int water(int sea) { return Math.max(sample.potentialWaterLevel(), bed < sea ? sea : Integer.MIN_VALUE); }
        static Column from(LandscapeDataset.Sample sample, int[] values, int at, boolean context) {
            return new Column(sample, values[at], values[at + 1], values[at + 2], values[at + 3], values[at + 4], values[at + 5], values[at + 6], values[at + 7], context);
        }
    }
    public static final class Region {
        private final GridRequest grid;
        private final Column[] columns;
        private final int[] geology;
        private Region(GridRequest grid, Column[] columns, int[] geology) { this.grid = grid; this.columns = columns; this.geology = geology; }
        public GridRequest grid() { return grid; }
        public Column column(int cell) { return columns[cell]; }
        public int[] geologyColumns() { return geology.clone(); }
        public int cells() { return columns.length; }
    }
    public record Metrics(int columns, int surfaces, int regions, long estimatedCacheLimitBytes) { }
    private final LandscapeDataset landscape;
    private final GlacialDataset glaciers;
    private final RegionalTerrainStore regional;
    private final ComputeBackend backend;
    private final SurfaceSettings surfaceSettings;
    private final Limits limits;
    private final LinkedHashMap<Long, Column> columns = new LinkedHashMap<>(256, .75f, true);
    private final LinkedHashMap<Long, SurfaceColumn> surfaces = new LinkedHashMap<>(256, .75f, true);
    private final LinkedHashMap<GridRequest, Region> regions = new LinkedHashMap<>(16, .75f, true);

    public GeographicTerrain(LandscapeDataset landscape, GlacialDataset glaciers, RegionalTerrainStore regional,
        ComputeBackend backend, SurfaceSettings surfaceSettings, Limits limits) {
        this.landscape = Objects.requireNonNull(landscape); this.glaciers = Objects.requireNonNull(glaciers);
        this.regional = Objects.requireNonNull(regional); this.backend = Objects.requireNonNull(backend);
        this.surfaceSettings = Objects.requireNonNull(surfaceSettings); this.limits = Objects.requireNonNull(limits);
        if (glaciers.landscape() != landscape || limits.estimatedBytes() > settings().cacheMiB() * 1048576L) {
            throw new IllegalArgumentException("Terrain datasets differ or cache exceeds configured geography budget");
        }
    }
    public GenerationSettings settings() { return landscape.plan().settings(); }
    public LandscapeDataset landscape() { return landscape; }
    public SurfaceSettings surfaceSettings() { return surfaceSettings; }
    public dev.neptune.landscape.RegionalSettings regionalSettings() { return regional.settings(); }
    private static long key(int x, int z) { return (long) x << 32 ^ Integer.toUnsignedLong(z); }
    public LandscapeDataset.Sample sample(int x, int z) throws IOException {
        int cx = Math.max(-settings().width() / 2, Math.min(-settings().width() / 2 + settings().width() - 1, x));
        int cz = Math.max(-settings().length() / 2, Math.min(-settings().length() / 2 + settings().length() - 1, z));
        return regional.refine(cx, cz, landscape.sample(cx, cz));
    }
    public Column column(int x, int z) throws IOException {
        long key = key(x, z); synchronized (columns) { var saved = columns.get(key); if (saved != null) { return saved; } }
        var sample = sample(x, z); var grid = new GridRequest(x, z, 1, 1, 1); var background = new int[4];
        glaciers.background(x, z, sample.elevation(), sample.temperature(), background, 0);
        int[] curves = glaciers.curves(grid);
        var ice = GlacialReference.calculate(new GlacialRequest(settings(), grid, new int[]{sample.elevation()}, curves, background));
        var result = Column.from(sample, ice, 0, settings().cubic() || curves.length > 0); remember(x, z, result); return result;
    }
    private void remember(int x, int z, Column value) {
        synchronized (columns) {
            columns.put(key(x, z), value);
            while (columns.size() > limits.columns()) { columns.remove(columns.keySet().iterator().next()); }
        }
    }
    public Region region(GridRequest grid) throws IOException {
        if (grid.spacing() != 1 || grid.width() > 16 || grid.height() > 16) { throw new IllegalArgumentException("Terrain region must fit one16x16 footprint"); }
        synchronized (regions) { var saved = regions.get(grid); if (saved != null) { return saved; } }
        int count = grid.width() * grid.height(); int[] geo = backend.geography(landscape.plan(), grid).values();
        var samples = new LandscapeDataset.Sample[count]; var heights = new int[count]; var background = new int[count * 4];
        for (int cell = 0; cell < count; cell++) {
            int x = grid.originX() + cell % grid.width(), z = grid.originZ() + cell / grid.width();
            if (settings().contains(x, z)) {
                int[] point = java.util.Arrays.copyOfRange(geo, cell * GeoField.COUNT, (cell + 1) * GeoField.COUNT);
                samples[cell] = regional.refine(x, z, landscape.sample(x, z, point));
            } else { samples[cell] = sample(x, z); }
            heights[cell] = samples[cell].elevation(); glaciers.background(x, z, heights[cell], samples[cell].temperature(), background, cell * 4);
        }
        int[] curves = glaciers.curves(grid), ice = backend.glacial(new GlacialRequest(settings(), grid, heights, curves, background)).values();
        var result = new Column[count]; var context = new int[count * GeologyRequest.STRIDE];
        for (int cell = 0; cell < count; cell++) {
            result[cell] = Column.from(samples[cell], ice, cell * GlacialRequest.FIELDS, settings().cubic() || curves.length > 0);
            remember(grid.originX() + cell % grid.width(), grid.originZ() + cell / grid.width(), result[cell]);
            int at = cell * GeologyRequest.STRIDE, from = cell * GeoField.COUNT; var sample = samples[cell];
            context[at] = result[cell].bed(); context[at + 1] = sample.waterLevel(); context[at + 2] = sample.accumulation();
            context[at + 3] = sample.temperature(); context[at + 4] = sample.precipitation();
            context[at + 5] = geo[from + GeoField.PLATE.ordinal()]; context[at + 6] = geo[from + GeoField.MOUNTAIN_INFLUENCE.ordinal()];
            context[at + 7] = geo[from + GeoField.VOLCANIC_INFLUENCE.ordinal()]; context[at + 8] = geo[from + GeoField.VOLCANIC_FEATURE.ordinal()];
            context[at + 9] = geo[from + GeoField.BOUNDARY.ordinal()]; context[at + 10] = geo[from + GeoField.CONTINENTALNESS.ordinal()];
            context[at + 11] = geo[from + GeoField.OCEAN_REGION.ordinal()];
        }
        var region = new Region(grid, result, context);
        synchronized (regions) {
            regions.put(grid, region); while (regions.size() > limits.regions()) { regions.remove(regions.keySet().iterator().next()); }
        }
        return region;
    }
    public SurfaceColumn surface(int x, int z) throws IOException {
        long key = key(x, z); synchronized (surfaces) { var saved = surfaces.get(key); if (saved != null) { return saved; } }
        var center = column(x, z); SurfaceColumn result;
        if (center.sample().temperature() > 0 && center.ice() == Integer.MIN_VALUE && !center.glacialContext()) { result = SurfaceColumn.bare(center.bed()); }
        else {
            var values = new int[SurfaceRequest.STRIDE]; var north = column(x, z - 4); var south = column(x, z + 4);
            var east = column(x + 4, z); var west = column(x - 4, z); boolean westWind = SurfaceProbes.westWind(x, z, settings().seed());
            var upwind = column(x - (westWind ? 32 : 0), z - (westWind ? 0 : 32));
            values[0] = center.bed(); values[1] = center.ice(); values[2] = center.speed(); values[3] = center.flowX();
            values[4] = center.flowZ(); values[5] = center.arc(); values[6] = center.outlet(); values[7] = center.source();
            int icy = (north.ice() == Integer.MIN_VALUE ? 0 : 1) + (south.ice() == Integer.MIN_VALUE ? 0 : 1)
                + (east.ice() == Integer.MIN_VALUE ? 0 : 1) + (west.ice() == Integer.MIN_VALUE ? 0 : 1);
            int temperature = center.sample().temperature() - (center.ground() - center.sample().elevation()) * 65 / 1000;
            SurfaceProbes.write(values, 0, center.ground(), temperature, center.sample().precipitation(), center.water(settings().seaLevel()),
                north.ground(), south.ground(), east.ground(), west.ground(), upwind.ground(), center.ice() != Integer.MIN_VALUE, icy, x, z, settings().seed());
            var grid = new GridRequest(x, z, 1, 1, 1);
            result = SurfaceColumn.from(SurfaceReference.calculate(new SurfaceRequest(settings(), surfaceSettings, grid, values, glaciers.curves(grid))), 0);
        }
        synchronized (surfaces) { surfaces.put(key, result); while (surfaces.size() > limits.surfaces()) { surfaces.remove(surfaces.keySet().iterator().next()); } }
        return result;
    }
    public dev.neptune.compute.ComputeResult geology(Region region, int originY) {
        return backend.geology(new GeologyRequest(settings(), region.grid(), region.geologyColumns(), originY, 16, 1, false));
    }
    public Metrics metrics() {
        int c, s, r; synchronized (columns) { c = columns.size(); } synchronized (surfaces) { s = surfaces.size(); } synchronized (regions) { r = regions.size(); }
        return new Metrics(c, s, r, limits.estimatedBytes());
    }
}
