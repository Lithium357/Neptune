package dev.neptune.cubic;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Bounded conservative movement support; no world access or implicit cube acquisition. */
public final class CubeReadinessWindow {
    private static final double EPSILON = 1.0e-7;
    private static final int MARGIN = 2;
    private CubeReadinessWindow() { }

    public static Optional<List<CubePosition>> required(double minX, double minY, double minZ,
        double maxX, double maxY, double maxZ, double dx, double dy, double dz, double stepHeight, int maximumCubes) {
        if (maximumCubes < 1 || maximumCubes > 4096) { throw new IllegalArgumentException("Invalid cube readiness count budget"); }
        if (!finite(minX, minY, minZ, maxX, maxY, maxZ, dx, dy, dz, stepHeight)
            || minX >= maxX || minY >= maxY || minZ >= maxZ || stepHeight < 0) {
            return Optional.empty();
        }
        double sweptMinX = minX + Math.min(0, dx), sweptMinY = minY + Math.min(0, dy), sweptMinZ = minZ + Math.min(0, dz);
        double sweptMaxX = maxX + Math.max(0, dx), sweptMaxY = maxY + Math.max(0, dy) + stepHeight, sweptMaxZ = maxZ + Math.max(0, dz);
        if (!finite(sweptMinX, sweptMinY, sweptMinZ, sweptMaxX, sweptMaxY, sweptMaxZ)) { return Optional.empty(); }
        var lowerX = blockBound(sweptMinX, true); var lowerY = blockBound(sweptMinY, true); var lowerZ = blockBound(sweptMinZ, true);
        var upperX = blockBound(sweptMaxX, false); var upperY = blockBound(sweptMaxY, false); var upperZ = blockBound(sweptMaxZ, false);
        if (lowerX.isEmpty() || lowerY.isEmpty() || lowerZ.isEmpty() || upperX.isEmpty() || upperY.isEmpty() || upperZ.isEmpty()) {
            return Optional.empty();
        }
        int firstX = Math.floorDiv(lowerX.get(), CubePosition.SIZE), firstY = Math.floorDiv(lowerY.get(), CubePosition.SIZE), firstZ = Math.floorDiv(lowerZ.get(), CubePosition.SIZE);
        int lastX = Math.floorDiv(upperX.get(), CubePosition.SIZE), lastY = Math.floorDiv(upperY.get(), CubePosition.SIZE), lastZ = Math.floorDiv(upperZ.get(), CubePosition.SIZE);
        long count;
        try {
            count = Math.multiplyExact(Math.multiplyExact((long) lastX - firstX + 1, (long) lastY - firstY + 1), (long) lastZ - firstZ + 1);
        } catch (ArithmeticException overflow) { return Optional.empty(); }
        if (count > maximumCubes) { return Optional.empty(); }
        var cubes = new ArrayList<CubePosition>(Math.toIntExact(count));
        for (int y = firstY; y <= lastY; y++) {
            for (int z = firstZ; z <= lastZ; z++) {
                for (int x = firstX; x <= lastX; x++) { cubes.add(new CubePosition(x, y, z)); }
            }
        }
        return Optional.of(List.copyOf(cubes));
    }

    /** Apply epsilon using the fractional part so it remains conservative even near int-coordinate extremes. */
    private static Optional<Integer> blockBound(double coordinate, boolean lower) {
        double floor = Math.floor(coordinate);
        if (floor < Integer.MIN_VALUE || floor > Integer.MAX_VALUE) { return Optional.empty(); }
        double fraction = coordinate - floor;
        long bound = (long) floor;
        if (lower) { bound -= MARGIN; if (fraction < EPSILON) { bound--; } }
        else { bound += MARGIN; if (fraction >= 1.0 - EPSILON) { bound++; } }
        return bound < Integer.MIN_VALUE || bound > Integer.MAX_VALUE ? Optional.empty() : Optional.of((int) bound);
    }

    private static boolean finite(double... values) {
        for (double value : values) { if (!Double.isFinite(value)) { return false; } }
        return true;
    }
}
