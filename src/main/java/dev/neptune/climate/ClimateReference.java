package dev.neptune.climate;

import dev.neptune.geography.FixedMath;

/** Simplified steady prevailing-wind moisture balance, not a meteorological simulation. */
public final class ClimateReference {
    private ClimateReference() {
    }

    public static int[] calculate(ClimateRequest request) {
        int[] result = new int[request.cells() * 2];
        for (int row = 0; row < request.rows(); row++) {
            int z = request.originZ() + row * request.spacing();
            int latitude = (int) Math.min(1000, Math.abs((long) z) * 2000 / request.worldLength());
            int westWeight = 100 + Math.max(0, Math.min(800, (latitude - 250) * 4))
                - Math.max(0, Math.min(800, (latitude - 650) * 4));
            for (int direction = 0; direction < 2; direction++) {
                int moisture = 1800;
                int previous = request.seaLevel();
                for (int step = 0; step < request.width(); step++) {
                    int column = direction == 0 ? step : request.width() - 1 - step;
                    int index = row * request.width() + column;
                    int x = request.originX() + column * request.spacing();
                    int height = request.elevation(index);
                    int temperature = Math.max(-600, Math.min(450, 300 - latitude * 500 / 1000
                        - Math.max(0, height - request.seaLevel()) * 65 / 1000
                        + FixedMath.noise(x, z, 8192, 137, request.seed()) / 8192));
                    if (height <= request.seaLevel()) {
                        moisture = Math.min(2400, moisture + request.spacing() / 8 + 1);
                    }
                    int uplift = Math.max(0, height - Math.max(previous, request.seaLevel()));
                    int tropical = Math.max(0, 333 - latitude) * 2;
                    int rain = Math.max(30, Math.min(5000, 100 + moisture / 3 + uplift * 4 + tropical
                        + FixedMath.noise(x, z, 16384, 149, request.seed()) / 256));
                    if (height > request.seaLevel()) {
                        moisture = Math.max(60, moisture - (int) ((long) rain * request.spacing() / 8192)
                            - uplift / 2 + request.spacing() / 128);
                    }
                    result[index * 2] = temperature;
                    if (direction == 0) {
                        result[index * 2 + 1] = rain * westWeight;
                    } else {
                        result[index * 2 + 1] = (result[index * 2 + 1] + rain * (1000 - westWeight)) / 1000;
                    }
                    previous = height;
                }
            }
        }
        return result;
    }
}
