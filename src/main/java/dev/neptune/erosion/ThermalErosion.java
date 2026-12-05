package dev.neptune.erosion;

/** Synchronous conservative talus relaxation; every transfer is subtracted and deposited once. */
public final class ThermalErosion {
    private ThermalErosion() {
    }

    public static int[] apply(int[] input, int width, int height, int spacing, int iterations, int seaLevel) {
        if (width < 2 || height < 2 || (long) width * height != input.length || spacing < 1
            || iterations < 0 || iterations > 64) {
            throw new IllegalArgumentException("Invalid thermal erosion grid");
        }
        int[] elevation = input.clone();
        int[] change = new int[input.length];
        int talus = Math.max(1, spacing * 7 / 10);
        for (int pass = 0; pass < iterations; pass++) {
            java.util.Arrays.fill(change, 0);
            for (int z = 0; z < height; z++) {
                for (int x = 0; x < width; x++) {
                    int cell = z * width + x;
                    if (elevation[cell] <= seaLevel) {
                        continue;
                    }
                    int lowest = cell;
                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            int nx = x + dx;
                            int nz = z + dz;
                            if (nx >= 0 && nz >= 0 && nx < width && nz < height) {
                                int neighbor = nz * width + nx;
                                if (elevation[neighbor] < elevation[lowest]) {
                                    lowest = neighbor;
                                }
                            }
                        }
                    }
                    int difference = elevation[cell] - elevation[lowest] - talus;
                    if (difference > 0) {
                        int transfer = Math.min(16, difference / 8);
                        change[cell] -= transfer;
                        change[lowest] += transfer;
                    }
                }
            }
            for (int cell = 0; cell < elevation.length; cell++) {
                elevation[cell] += change[cell];
            }
        }
        return elevation;
    }
}
