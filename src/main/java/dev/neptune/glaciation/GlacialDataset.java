package dev.neptune.glaciation;

import dev.neptune.geography.FixedMath;
import dev.neptune.geography.GridRequest;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.LandscapeField;

import java.util.ArrayList;
import java.util.Arrays;

/** Immutable coarse ice geometry with canonical rounded junctions, sampled only where requested. */
public final class GlacialDataset {
    public static final int VERSION = 3;
    public static final int BED = 0, HEAD = 1, WIDTH = 2, SPEED = 3, SOURCE = 4, RECEIVER = 5, OUTLET = 6, DISTANCE = 7;
    public static final int FIELDS = 8;
    private static final int INTERPOLATED_THICKNESS = FIELDS, INTERPOLATED_EROSION = FIELDS + 1;
    private final LandscapeDataset landscape;
    private final int[][] fields;
    private final IceFlowNetwork.Metrics flowMetrics;

    GlacialDataset(LandscapeDataset landscape, int[][] fields, IceFlowNetwork.Metrics flowMetrics) {
        this.landscape = landscape; this.fields = fields; this.flowMetrics = flowMetrics;
    }

    public static GlacialDataset generate(LandscapeDataset landscape) {
        int count = landscape.width() * landscape.height();
        if (count * 128L + 16777216 > landscape.plan().settings().workingMiB() * 1048576L) {
            throw new IllegalArgumentException("Global glacial geometry exceeds working budget");
        }
        int[] elevation = new int[count], temperature = new int[count], rain = new int[count];
        for (int cell = 0; cell < count; cell++) {
            elevation[cell] = landscape.value(LandscapeField.BASE_ELEVATION, cell) + landscape.value(LandscapeField.THERMAL_DELTA, cell);
            temperature[cell] = landscape.value(LandscapeField.TEMPERATURE, cell);
            rain[cell] = landscape.value(LandscapeField.PRECIPITATION, cell);
        }
        var settings = landscape.plan().settings();
        var network = IceFlowNetwork.calculate(landscape.width(), landscape.height(), landscape.spacing(), settings.seaLevel(),
            elevation, temperature, rain, settings.workingMiB() * 1048576L);
        int[][] fields = new int[FIELDS][count];
        int[] buckets = new int[4064], links = new int[count];
        Arrays.fill(buckets, -1);
        for (int cell = 0; cell < count; cell++) {
            int bucket = elevation[cell] + 2032;
            links[cell] = buckets[bucket]; buckets[bucket] = cell;
            fields[BED][cell] = Math.max(settings.minY() + 32, elevation[cell] - network.erosion(cell));
            fields[HEAD][cell] = network.thickness(cell) > 0
                ? Math.min(settings.maximumY() - 16, fields[BED][cell] + network.thickness(cell)) : Math.max(elevation[cell], settings.seaLevel());
            fields[WIDTH][cell] = network.thickness(cell) == 0 ? 0 : Math.min(192, 16 + (int) FixedMath.squareRoot(network.flux(cell)));
            fields[SPEED][cell] = network.speed(cell);
            fields[SOURCE][cell] = network.source(cell);
            fields[RECEIVER][cell] = network.receiver(cell);
        }
        for (int bucket = 0; bucket < buckets.length; bucket++) {
            for (int cell = buckets[bucket]; cell >= 0; cell = links[cell]) {
                int next = fields[RECEIVER][cell];
                fields[OUTLET][cell] = next < 0 ? cell : fields[OUTLET][next];
                if (next >= 0) {
                    int dx = cell % landscape.width() - next % landscape.width();
                    int dz = cell / landscape.width() - next / landscape.width();
                    int length = (int) FixedMath.squareRoot((long) (dx * dx + dz * dz) * landscape.spacing() * landscape.spacing());
                    fields[DISTANCE][cell] = fields[DISTANCE][next] + length;
                    if (fields[WIDTH][cell] > 0) {
                        fields[HEAD][cell] = Math.min(settings.maximumY() - 16, Math.max(fields[HEAD][cell], fields[HEAD][next]));
                    }
                }
            }
        }
        return new GlacialDataset(landscape, fields, network.metrics());
    }

    public int[] curves(GridRequest grid) {
        int padding = 1024 + landscape.spacing() * 2;
        int minimumX = Math.max(0, Math.floorDiv(grid.originX() + landscape.plan().settings().width() / 2 - padding, landscape.spacing()));
        int minimumZ = Math.max(0, Math.floorDiv(grid.originZ() + landscape.plan().settings().length() / 2 - padding, landscape.spacing()));
        int maximumX = Math.min(landscape.width() - 1, Math.floorDiv(grid.originX() + (grid.width() - 1) * grid.spacing()
            + landscape.plan().settings().width() / 2 + padding, landscape.spacing()));
        int maximumZ = Math.min(landscape.height() - 1, Math.floorDiv(grid.originZ() + (grid.height() - 1) * grid.spacing()
            + landscape.plan().settings().length() / 2 + padding, landscape.spacing()));
        if ((long) (maximumX - minimumX + 1) * (maximumZ - minimumZ + 1) > 65536) {
            throw new IllegalArgumentException("Glacial region is too wide; sample bounded regional batches");
        }
        var curves = new ArrayList<int[]>();
        for (int gz = minimumZ; gz <= maximumZ; gz++) {
            for (int gx = minimumX; gx <= maximumX; gx++) {
                int from = gz * landscape.width() + gx;
                if (fields[WIDTH][from] == 0) { continue; }
                int to = fields[RECEIVER][from];
                if (to < 0) {
                    if (!hasIceDonor(from)) { curves.add(primitive(from, from, from, true)); }
                } else {
                    int next = fields[RECEIVER][to];
                    if (next < 0 || fields[WIDTH][to] == 0) { next = to; }
                    curves.add(primitive(from, to, next, false));
                    if (!hasIceDonor(from)) { curves.add(primitive(from, to, to, true)); }
                }
                if (curves.size() > 4096) { throw new IllegalArgumentException("Too many glacial curves; use a smaller batch"); }
            }
        }
        int[] packed = new int[curves.size() * GlacialRequest.CURVE_STRIDE];
        for (int index = 0; index < curves.size(); index++) {
            System.arraycopy(curves.get(index), 0, packed, index * GlacialRequest.CURVE_STRIDE, GlacialRequest.CURVE_STRIDE);
        }
        return packed;
    }

    private boolean hasIceDonor(int cell) {
        int x = cell % landscape.width(), z = cell / landscape.width();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int nx = x + dx, nz = z + dz;
                if (nx < 0 || nz < 0 || nx >= landscape.width() || nz >= landscape.height()) { continue; }
                int neighbor = nz * landscape.width() + nx;
                if (fields[WIDTH][neighbor] > 0 && fields[RECEIVER][neighbor] == cell) { return true; }
            }
        }
        return false;
    }

    private int[] primitive(int from, int to, int next, boolean headwater) {
        int[] curve = new int[GlacialRequest.CURVE_STRIDE];
        for (int axis = 0; axis < 2; axis++) {
            int a = coordinate(from, axis), b = coordinate(to, axis), c = coordinate(next, axis);
            curve[axis] = headwater ? a : (a + b) / 2;
            curve[axis + 2] = headwater ? (a + (a + b) / 2) / 2 : b;
            curve[axis + 4] = headwater ? (a + b) / 2 : (b + c) / 2;
        }
        int[] map = {BED, HEAD, WIDTH, SPEED, DISTANCE};
        for (int group = 0; group < map.length; group++) {
            int field = map[group], a = fields[field][from], b = fields[field][to], c = fields[field][next];
            int offset = 6 + group * 3;
            curve[offset] = headwater ? a : (a + b) / 2;
            curve[offset + 1] = headwater ? (a + (a + b) / 2) / 2 : b;
            curve[offset + 2] = headwater ? (a + b) / 2 : (b + c) / 2;
        }
        curve[21] = fields[OUTLET][from];
        curve[22] = fields[SOURCE][headwater ? from : to];
        curve[23] = Math.max(1, Math.max(curve[12], Math.max(curve[13], curve[14])) * 2);
        return curve;
    }

    private int coordinate(int cell, int axis) {
        int x = -landscape.plan().settings().width() / 2 + cell % landscape.width() * landscape.spacing();
        int z = -landscape.plan().settings().length() / 2 + cell / landscape.width() * landscape.spacing();
        int displacement = FixedMath.preciseNoise(x, z, 1024, axis == 0 ? 419 : 421, landscape.plan().settings().seed()) / 384;
        return (axis == 0 ? x : z) + displacement;
    }

    public void background(int x, int z, int ground, int temperature, int[] target, int offset) {
        int source = interpolate(x, z, SOURCE);
        int cover = Math.max(0, Math.min(1024, (source - 64) * 4));
        cover = cover * Math.max(0, Math.min(1024, (-temperature - 10) * 24)) / 1024;
        cover = cover * Math.max(0, Math.min(1024, (ground - landscape.plan().settings().seaLevel() - 32) * 16)) / 1024;
        int thick = interpolate(x, z, INTERPOLATED_THICKNESS);
        int erosion = interpolate(x, z, INTERPOLATED_EROSION);
        target[offset] = Math.min(64, erosion / 4) * cover / 1024;
        target[offset + 1] = Math.min(192, thick / 2) * cover / 1024;
        target[offset + 2] = source;
        target[offset + 3] = fields[OUTLET][landscape.nearestCell(x, z)];
    }

    private int interpolate(int x, int z, int field) {
        int spacing = landscape.spacing();
        int gx = Math.max(0, Math.min(landscape.width() - 2, Math.floorDiv(x + landscape.plan().settings().width() / 2, spacing)));
        int gz = Math.max(0, Math.min(landscape.height() - 2, Math.floorDiv(z + landscape.plan().settings().length() / 2, spacing)));
        int fx = Math.max(0, Math.min(spacing, x + landscape.plan().settings().width() / 2 - gx * spacing));
        int fz = Math.max(0, Math.min(spacing, z + landscape.plan().settings().length() / 2 - gz * spacing));
        int at = gz * landscape.width() + gx;
        long north = interpolationValue(field, at) + (interpolationValue(field, at + 1) - (long) interpolationValue(field, at)) * fx / spacing;
        long south = interpolationValue(field, at + landscape.width())
            + (interpolationValue(field, at + landscape.width() + 1) - (long) interpolationValue(field, at + landscape.width())) * fx / spacing;
        return (int) (north + (south - north) * fz / spacing);
    }

    private int interpolationValue(int field, int cell) {
        if (field == INTERPOLATED_THICKNESS) { return fields[WIDTH][cell] > 0 ? Math.max(0, Math.min(192, fields[HEAD][cell] - fields[BED][cell])) : 0; }
        if (field == INTERPOLATED_EROSION) {
            return Math.max(0, landscape.value(LandscapeField.BASE_ELEVATION, cell) + landscape.value(LandscapeField.THERMAL_DELTA, cell) - fields[BED][cell]);
        }
        return fields[field][cell];
    }

    public int value(int field, int cell) { return fields[field][cell]; }
    public LandscapeDataset landscape() { return landscape; }
    public IceFlowNetwork.Metrics flowMetrics() { return flowMetrics; }
    int[][] fields() { return fields; }
}
