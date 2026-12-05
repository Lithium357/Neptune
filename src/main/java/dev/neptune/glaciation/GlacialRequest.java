package dev.neptune.glaciation;

import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GridRequest;

public record GlacialRequest(GenerationSettings settings, GridRequest grid, int[] terrain, int[] curves, int[] background) {
    public static final int CURVE_STRIDE = 24;
    public static final int FIELDS = 8;
    public static final int BACKGROUND_STRIDE = 4;
    public static final int BED = 0, ICE_SURFACE = 1, SPEED = 2, FLOW_X = 3, FLOW_Z = 4,
        ARC_DISTANCE = 5, OUTLET = 6, SOURCE = 7;

    public GlacialRequest {
        long cells = (long) grid.width() * grid.height();
        long working = cells * 160 + curves.length * 24L + 16384;
        if (cells > 65536 || terrain.length != cells || curves.length % CURVE_STRIDE != 0
            || background.length != cells * BACKGROUND_STRIDE
            || curves.length / CURVE_STRIDE > 4096 || working > settings.workingMiB() * 1048576L) {
            throw new IllegalArgumentException("Glacial batch exceeds configured shape or memory budget");
        }
        for (int cell = 0; cell < cells; cell++) {
            int at = cell * BACKGROUND_STRIDE;
            if (background[at] < 0 || background[at] > 64 || background[at + 1] < 0 || background[at + 1] > 192
                || background[at + 2] < 0 || background[at + 2] > 4096 || background[at + 3] < -1) {
                throw new IllegalArgumentException("Invalid background glacial cover");
            }
        }
        for (int elevation : terrain) {
            if (elevation < settings.minY() || elevation > settings.maximumY()) { throw new IllegalArgumentException("Terrain outside vertical profile"); }
        }
        for (int offset = 0; offset < curves.length; offset += CURVE_STRIDE) {
            for (int at = 0; at < 6; at++) {
                if (Math.abs((long) curves[offset + at]) > 31000000) { throw new IllegalArgumentException("Curve outside supported coordinate envelope"); }
            }
            for (int at = 6; at < 12; at++) {
                if (curves[offset + at] < settings.minY() || curves[offset + at] > settings.maximumY()) { throw new IllegalArgumentException("Curve height outside profile"); }
            }
            for (int at = 12; at < 15; at++) {
                if (curves[offset + at] < 0 || curves[offset + at] > 384) { throw new IllegalArgumentException("Invalid glacier width"); }
            }
            for (int at = 15; at < 18; at++) {
                if (curves[offset + at] < 0 || curves[offset + at] > 1000) { throw new IllegalArgumentException("Invalid glacier speed index"); }
            }
            for (int axis = 0; axis < 2; axis++) {
                int minimum = Math.min(curves[offset + axis], Math.min(curves[offset + axis + 2], curves[offset + axis + 4]));
                int maximum = Math.max(curves[offset + axis], Math.max(curves[offset + axis + 2], curves[offset + axis + 4]));
                if (maximum - minimum > 8192) { throw new IllegalArgumentException("Glacial curve exceeds bounded segment length"); }
            }
            int minimumRadius = Math.max(curves[offset + 12], Math.max(curves[offset + 13], curves[offset + 14])) * 2;
            if (curves[offset + 23] < Math.max(1, minimumRadius) || curves[offset + 23] > 768) { throw new IllegalArgumentException("Invalid glacial support radius"); }
        }
        terrain = terrain.clone(); curves = curves.clone(); background = background.clone();
    }

    public GlacialRequest(GenerationSettings settings, GridRequest grid, int[] terrain, int[] curves) {
        this(settings, grid, terrain, curves, emptyBackground(terrain.length));
    }

    private static int[] emptyBackground(int cells) {
        if (cells > 65536) { throw new IllegalArgumentException("Glacial batch exceeds bounded point count"); }
        return new int[cells * BACKGROUND_STRIDE];
    }

    @Override public int[] terrain() { return terrain.clone(); }
    @Override public int[] curves() { return curves.clone(); }
    @Override public int[] background() { return background.clone(); }
    public int cells() { return terrain.length; }
    public int outputElements() { return terrain.length * FIELDS; }
    public int curveCount() { return curves.length / CURVE_STRIDE; }
    public int[] packed() {
        int[] packed = java.util.Arrays.copyOf(terrain, terrain.length + background.length + curves.length);
        System.arraycopy(background, 0, packed, terrain.length, background.length);
        System.arraycopy(curves, 0, packed, terrain.length + background.length, curves.length);
        return packed;
    }
}
