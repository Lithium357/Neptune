package dev.neptune.climate;

/** A complete west/east transect per row; splitting rows preserves moisture transport. */
public record ClimateRequest(int[] elevations, int width, int originX, int originZ, int spacing,
                             int worldLength, int seaLevel, long seed) {
    public ClimateRequest {
        if (width < 1 || elevations.length == 0 || elevations.length % width != 0
            || elevations.length > 1048576 || spacing < 1 || spacing > 4096 || worldLength < 1) {
            throw new IllegalArgumentException("Invalid climate transects");
        }
        long endX = originX + (width - 1L) * spacing;
        long endZ = originZ + (elevations.length / width - 1L) * spacing;
        if (Math.abs((long) originX) > 31000000 || Math.abs((long) originZ) > 31000000
            || Math.abs(endX) > 31000000 || Math.abs(endZ) > 31000000) {
            throw new IllegalArgumentException("Climate coordinates exceed supported envelope");
        }
        elevations = elevations.clone();
    }

    @Override
    public int[] elevations() {
        return elevations.clone();
    }

    public int elevation(int index) {
        return elevations[index];
    }

    public int cells() {
        return elevations.length;
    }

    public int rows() {
        return elevations.length / width;
    }
}
