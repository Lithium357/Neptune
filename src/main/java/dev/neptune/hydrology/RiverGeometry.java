package dev.neptune.hydrology;

import dev.neptune.geography.FixedMath;

/** Rounded graph junctions share edge midpoints and their exact water elevations. */
public final class RiverGeometry {
    private RiverGeometry() { }

    public record Projection(int distance, int fraction) { }

    public static int coordinate(int first, int control, int last, int fraction) {
        long remaining = 65536L - fraction;
        return (int) ((remaining * remaining * first + 2 * remaining * fraction * control
            + (long) fraction * fraction * last) / 4294967296L);
    }

    public static Projection project(int x, int z, int ax, int az, int bx, int bz, int cx, int cz, int radius) {
        if (x < Math.min(ax, Math.min(bx, cx)) - radius || x > Math.max(ax, Math.max(bx, cx)) + radius
            || z < Math.min(az, Math.min(bz, cz)) - radius || z > Math.max(az, Math.max(bz, cz)) + radius) {
            return null;
        }
        long bestSquared = Long.MAX_VALUE;
        int bestFraction = 0;
        int previousX = ax;
        int previousZ = az;
        for (int step = 1; step <= 8; step++) {
            int endFraction = step * 8192;
            int nextX = coordinate(ax, bx, cx, endFraction);
            int nextZ = coordinate(az, bz, cz, endFraction);
            long vx = nextX - (long) previousX;
            long vz = nextZ - (long) previousZ;
            long lengthSquared = vx * vx + vz * vz;
            long fraction = lengthSquared == 0 ? 0 : Math.max(0, Math.min(65536,
                ((x - (long) previousX) * vx + (z - (long) previousZ) * vz) * 65536 / lengthSquared));
            long dx = x - previousX - vx * fraction / 65536;
            long dz = z - previousZ - vz * fraction / 65536;
            long squared = dx * dx + dz * dz;
            if (squared < bestSquared) {
                bestSquared = squared;
                bestFraction = (step - 1) * 8192 + (int) (fraction / 8);
            }
            previousX = nextX;
            previousZ = nextZ;
        }
        if (bestSquared > (long) radius * radius) { return null; }
        return new Projection((int) FixedMath.squareRoot(bestSquared), bestFraction);
    }
}
