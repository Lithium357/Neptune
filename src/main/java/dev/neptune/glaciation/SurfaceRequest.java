package dev.neptune.glaciation;

import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GridRequest;

/** Glacial geometry, local climate and fixed four-block terrain probes. */
public record SurfaceRequest(GenerationSettings world, SurfaceSettings settings, GridRequest grid, int[] columns, int[] curves) {
    public static final int STRIDE = 14;
    public static final int TEMPERATURE = 8, RAIN = 9, WATER = 10, SLOPE = 11, SHELTER = 12, MORAINE = 13;
    public static final int FIELDS = 10;
    public static final int SURFACE = 0, SNOW_KIND = 1, SNOW_DEPTH = 2, CREVASSE_FLOOR = 3, COVER = 4,
        BRIDGE = 5, ICEFALL = 6, MORAINE_DEPTH = 7, FEATURE_ID = 8, FRACTURE_KIND = 9;
    public static final int NONE = 0, REGULAR_SNOW = 1, DEEP_SNOW = 2, POWDER_SNOW = 3;
    public static final int OPEN = 1, PARTIAL = 2, COVERED = 3;

    public SurfaceRequest {
        long cells = (long) grid.width() * grid.height();
        if (cells > 16384 || columns.length != cells * STRIDE || curves.length % GlacialRequest.CURVE_STRIDE != 0
            || curves.length / GlacialRequest.CURVE_STRIDE > 4096
            || cells * 320 + curves.length * 24L + 16384 > world.workingMiB() * 1048576L) {
            throw new IllegalArgumentException("Surface batch exceeds configured memory or shape budget");
        }
        for (int offset = 0; offset < columns.length; offset += STRIDE) {
            int bed = columns[offset], ice = columns[offset + GlacialRequest.ICE_SURFACE];
            if (bed < world.minY() || bed > world.maximumY() || ice != Integer.MIN_VALUE && (ice <= bed || ice > world.maximumY() || ice - bed > 384)
                || columns[offset + GlacialRequest.SPEED] < 0 || columns[offset + GlacialRequest.SPEED] > 1000
                || Math.abs((long) columns[offset + GlacialRequest.FLOW_X]) > 1024 || Math.abs((long) columns[offset + GlacialRequest.FLOW_Z]) > 1024
                || columns[offset + GlacialRequest.ARC_DISTANCE] < 0 || columns[offset + GlacialRequest.SOURCE] < 0 || columns[offset + GlacialRequest.SOURCE] > 4096
                || columns[offset + TEMPERATURE] < -1000 || columns[offset + TEMPERATURE] > 1000
                || columns[offset + RAIN] < 0 || columns[offset + RAIN] > 10000 || columns[offset + SLOPE] < 0 || columns[offset + SLOPE] > 65536
                || columns[offset + SHELTER] < 0 || columns[offset + SHELTER] > 1024 || columns[offset + MORAINE] < 0 || columns[offset + MORAINE] > 8) {
                throw new IllegalArgumentException("Invalid surface column context");
            }
        }
        columns = columns.clone(); curves = curves.clone();
    }

    @Override public int[] columns() { return columns.clone(); }
    @Override public int[] curves() { return curves.clone(); }
    public int cells() { return columns.length / STRIDE; }
    public int outputElements() { return cells() * FIELDS; }
    public int[] packed() {
        int[] result = java.util.Arrays.copyOf(columns, columns.length + curves.length);
        System.arraycopy(curves, 0, result, columns.length, curves.length);
        return result;
    }
}
