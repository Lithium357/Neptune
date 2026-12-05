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
        return apply(input, null, width, height, spacing, iterations, seaLevel);
    }

    public static int[] apply(ErosionRequest request) {
        return apply(request.elevations(), request.waterLevels(), request.width(), request.height(),
            request.spacing(), request.iterations(), request.seaLevel());
    }

    private static int[] apply(int[] input, int[] water, int width, int height, int spacing, int iterations, int seaLevel) {
        int[] elevation = input.clone();
        int[] change = new int[input.length];
        int talus = Math.max(1, spacing * 7 / 10);
        for (int pass = 0; pass < iterations; pass++) {
            java.util.Arrays.fill(change, 0);
            for (int z = 0; z < height; z++) {
                for (int x = 0; x < width; x++) {
                    int cell = z * width + x;
                    if (elevation[cell] <= seaLevel || water != null && elevation[cell] < water[cell]) {
                        continue;
                    }
                    int lowest = cell;
                    int protectedLevel = seaLevel;
                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            int nx = x + dx;
                            int nz = z + dz;
                            if (nx >= 0 && nz >= 0 && nx < width && nz < height) {
                                int neighbor = nz * width + nx;
                                if (water != null) {
                                    protectedLevel = Math.max(protectedLevel, water[neighbor]);
                                }
                                if (elevation[neighbor] < elevation[lowest]) {
                                    lowest = neighbor;
                                }
                            }
                        }
                    }
                    int difference = elevation[cell] - elevation[lowest] - talus;
                    if (difference > 0) {
                        int transfer = Math.min(16, difference / 8);
                        if (water != null) {
                            transfer = Math.max(0, Math.min(transfer, elevation[cell] - protectedLevel));
                        }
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
