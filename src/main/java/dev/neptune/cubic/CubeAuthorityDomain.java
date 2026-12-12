package dev.neptune.cubic;

import java.util.Collection;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/** Exact bounded cube ownership. Disconnected windows never acquire the space between them. */
public final class CubeAuthorityDomain {
    private final Set<CubePosition> positions;

    public CubeAuthorityDomain(Collection<CubePosition> positions, int maximumCubes) {
        if (maximumCubes < 1 || maximumCubes > 65536) {
            throw new IllegalArgumentException("Invalid cube authority domain capacity");
        }
        Objects.requireNonNull(positions, "Cube authority positions");
        if (positions.size() > maximumCubes) {
            throw new IllegalArgumentException("Cube authority positions exceed their bounded capacity");
        }
        var snapshot = new HashSet<CubePosition>();
        int visited = 0;
        for (var position : positions) {
            if (++visited > maximumCubes) {
                throw new IllegalArgumentException("Cube authority positions exceed their bounded capacity");
            }
            snapshot.add(Objects.requireNonNull(position, "Cube authority position"));
        }
        this.positions = Set.copyOf(snapshot);
    }

    public boolean contains(CubePosition position) {
        return positions.contains(Objects.requireNonNull(position, "Cube authority position"));
    }

    /** Column coordinates are cube X/Z coordinates; this does not imply ownership of every Y. */
    public boolean intersectsColumn(int cubeX, int cubeZ) {
        for (var position : positions) {
            if (position.x() == cubeX && position.z() == cubeZ) { return true; }
        }
        return false;
    }

    public Set<CubePosition> positions() { return positions; }

    /**
     * Tests the conservative axis-aligned union of the starting and translated body against each
     * owned cube. Invalid/nonfinite boxes, movement or overflow return true so the caller performs
     * its readiness rejection instead of bypassing that gate. Face contact without overlap is false.
     */
    public boolean touches(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                           double dx, double dy, double dz) {
        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
            || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)
            || !Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)
            || minX >= maxX || minY >= maxY || minZ >= maxZ) {
            return true;
        }
        double sweptMinX = minX + Math.min(0, dx), sweptMinY = minY + Math.min(0, dy), sweptMinZ = minZ + Math.min(0, dz);
        double sweptMaxX = maxX + Math.max(0, dx), sweptMaxY = maxY + Math.max(0, dy), sweptMaxZ = maxZ + Math.max(0, dz);
        if (!Double.isFinite(sweptMinX) || !Double.isFinite(sweptMinY) || !Double.isFinite(sweptMinZ)
            || !Double.isFinite(sweptMaxX) || !Double.isFinite(sweptMaxY) || !Double.isFinite(sweptMaxZ)) {
            return true;
        }
        for (var position : positions) {
            double cubeX = position.minBlockX(), cubeY = position.minBlockY(), cubeZ = position.minBlockZ();
            if (sweptMaxX > cubeX && sweptMinX < cubeX + CubePosition.SIZE
                && sweptMaxY > cubeY && sweptMinY < cubeY + CubePosition.SIZE
                && sweptMaxZ > cubeZ && sweptMinZ < cubeZ + CubePosition.SIZE) {
                return true;
            }
        }
        return false;
    }
}
