package dev.neptune.geography;

public record GridRequest(int originX, int originZ, int spacing, int width, int height) {
    public GridRequest {
        if (spacing < 1 || spacing > 4096 || width < 1 || height < 1 || (long) width * height > 1_048_576) {
            throw new IllegalArgumentException("Invalid bounded grid request");
        }
        long endX = originX + (long) (width - 1) * spacing;
        long endZ = originZ + (long) (height - 1) * spacing;
        if (Math.abs((long) originX) > 31_000_000 || Math.abs((long) originZ) > 31_000_000
            || Math.abs(endX) > 31_000_000 || Math.abs(endZ) > 31_000_000) {
            throw new IllegalArgumentException("Grid exceeds supported coordinate envelope");
        }
    }

    public int outputElements() {
        return Math.multiplyExact(Math.multiplyExact(width, height), GeoField.COUNT);
    }
}
