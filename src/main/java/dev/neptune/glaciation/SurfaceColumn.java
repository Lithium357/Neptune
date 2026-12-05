package dev.neptune.glaciation;

public record SurfaceColumn(int surface, int snowKind, int snowDepth, int crevasseFloor, int cover,
                            boolean bridge, boolean icefall, int moraineDepth, int featureId, int fractureKind) {
    public static SurfaceColumn from(int[] values, int offset) {
        return new SurfaceColumn(values[offset], values[offset + 1], values[offset + 2], values[offset + 3], values[offset + 4],
            values[offset + 5] != 0, values[offset + 6] != 0, values[offset + 7], values[offset + 8], values[offset + 9]);
    }
    public static SurfaceColumn bare(int ground) { return new SurfaceColumn(ground, 0, 0, Integer.MIN_VALUE, 0, false, false, 0, 0, 0); }
    public boolean fractured() { return crevasseFloor != Integer.MIN_VALUE; }
    public int highestSolid() {
        if (fractured()) { return bridge ? surface : crevasseFloor; }
        return surface + (snowKind == SurfaceRequest.REGULAR_SNOW ? 1 : snowDepth);
    }
}
