package dev.neptune.cubic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Finite independently bounded horizontal/vertical cube interest, without loading or world access. */
public final class CubeInterestWindow {
    private CubeInterestWindow() { }

    public static List<CubePosition> around(CubeWorldDefinition definition, CubePosition center,
                                            int horizontalRadius, int verticalRadius, int maximumCubes) {
        return clipped(definition, center, horizontalRadius, verticalRadius, maximumCubes, 1024);
    }

    /** The drawing window's one-cube optical/model support, charged against the same residency budget. */
    public static List<CubePosition> withMeshHalo(CubeWorldDefinition definition, CubePosition center,
                                                 int horizontalRadius, int verticalRadius, int maximumCubes) {
        if (horizontalRadius < 0 || horizontalRadius > 1024 || verticalRadius < 0 || verticalRadius > 1024) {
            throw new IllegalArgumentException("Invalid cube drawing radii");
        }
        return clipped(definition, center, horizontalRadius + 1, verticalRadius + 1, maximumCubes, 1025);
    }

    private static List<CubePosition> clipped(CubeWorldDefinition definition, CubePosition center,
                                              int horizontalRadius, int verticalRadius, int maximumCubes, int maximumRadius) {
        Objects.requireNonNull(definition, "Cube world definition");
        Objects.requireNonNull(center, "Cube interest center");
        if (horizontalRadius < 0 || horizontalRadius > maximumRadius || verticalRadius < 0 || verticalRadius > maximumRadius
            || maximumCubes < 1 || maximumCubes > 65536) {
            throw new IllegalArgumentException("Invalid cube interest radii or count budget");
        }
        if (!definition.contains(center)) { throw new IllegalArgumentException("Cube interest center is outside the world definition"); }

        long minimumBlockX = -(long) definition.width() / 2;
        long minimumBlockZ = -(long) definition.length() / 2;
        long minimumX = Math.max((long) center.x() - horizontalRadius, Math.floorDiv(minimumBlockX, CubePosition.SIZE));
        long maximumX = Math.min((long) center.x() + horizontalRadius,
            Math.floorDiv(minimumBlockX + definition.width() - 1, CubePosition.SIZE));
        long minimumZ = Math.max((long) center.z() - horizontalRadius, Math.floorDiv(minimumBlockZ, CubePosition.SIZE));
        long maximumZ = Math.min((long) center.z() + horizontalRadius,
            Math.floorDiv(minimumBlockZ + definition.length() - 1, CubePosition.SIZE));
        long minimumY = Math.max((long) center.y() - verticalRadius, Math.floorDiv((long) definition.minimumY(), CubePosition.SIZE));
        long maximumY = Math.min((long) center.y() + verticalRadius, Math.floorDiv((long) definition.maxYInclusive(), CubePosition.SIZE));
        long count = Math.multiplyExact(Math.multiplyExact(maximumX - minimumX + 1, maximumZ - minimumZ + 1), maximumY - minimumY + 1);
        if (count > maximumCubes) { throw new IllegalArgumentException("Clipped cube interest exceeds its count budget"); }

        var cubes = new ArrayList<CubePosition>(Math.toIntExact(count));
        for (long y = minimumY; y <= maximumY; y++) {
            for (long z = minimumZ; z <= maximumZ; z++) {
                for (long x = minimumX; x <= maximumX; x++) {
                    cubes.add(new CubePosition(Math.toIntExact(x), Math.toIntExact(y), Math.toIntExact(z)));
                }
            }
        }
        cubes.sort(Comparator.comparingLong((CubePosition position) -> squaredDistance(position, center))
            .thenComparingInt(CubePosition::y).thenComparingInt(CubePosition::z).thenComparingInt(CubePosition::x));
        return List.copyOf(cubes);
    }

    private static long squaredDistance(CubePosition position, CubePosition center) {
        long x = (long) position.x() - center.x(), y = (long) position.y() - center.y(), z = (long) position.z() - center.z();
        return x * x + y * y + z * z;
    }
}
