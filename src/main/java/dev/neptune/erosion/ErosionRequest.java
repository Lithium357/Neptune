package dev.neptune.erosion;

/** Bounded height/water grid. Water levels remain fixed while sediment moves between cells. */
public record ErosionRequest(int[] elevations, int[] waterLevels, int width, int height,
                             int spacing, int iterations, int seaLevel) {
    public ErosionRequest {
        if (width < 2 || height < 2 || (long) width * height > 4194304
            || (long) width * height != elevations.length || elevations.length != waterLevels.length
            || spacing < 1 || spacing > 4096 || iterations < 0 || iterations > 32
            || seaLevel < -4096 || seaLevel > 4096) {
            throw new IllegalArgumentException("Invalid bounded erosion request");
        }
        for (int index = 0; index < elevations.length; index++) {
            if (elevations[index] < -4096 || elevations[index] > 4096
                || waterLevels[index] != Integer.MIN_VALUE && (waterLevels[index] < -4096 || waterLevels[index] > 4096)) {
                throw new IllegalArgumentException("Erosion heights outside supported range");
            }
        }
        elevations = elevations.clone();
        waterLevels = waterLevels.clone();
    }

    @Override public int[] elevations() { return elevations.clone(); }
    @Override public int[] waterLevels() { return waterLevels.clone(); }
    public int cells() { return elevations.length; }

    public int[] packed() {
        int[] result = new int[elevations.length * 2];
        for (int index = 0; index < elevations.length; index++) {
            result[index * 2] = elevations[index];
            result[index * 2 + 1] = waterLevels[index];
        }
        return result;
    }
}
