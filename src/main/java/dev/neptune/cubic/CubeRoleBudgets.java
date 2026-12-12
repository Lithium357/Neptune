package dev.neptune.cubic;

/** Explicit disjoint residency reservations within one negotiated cube-stream budget. */
public record CubeRoleBudgets(int visualCubes, long visualBytes, int physicsCubes, long physicsBytes) {
    public CubeRoleBudgets {
        if (visualCubes < 1 || physicsCubes < 1 || visualBytes < 1 || physicsBytes < 1) {
            throw new IllegalArgumentException("Both cube roles require positive count and byte reservations");
        }
        if ((long) visualCubes + physicsCubes > 1048576 || visualBytes > Long.MAX_VALUE - physicsBytes) {
            throw new IllegalArgumentException("Combined cube role reservations exceed supported bounds");
        }
    }

    public void requireWithin(int negotiatedCubes, long negotiatedBytes) {
        if (negotiatedCubes < 1 || negotiatedBytes < 1
            || visualCubes > negotiatedCubes || physicsCubes > negotiatedCubes - visualCubes
            || visualBytes > negotiatedBytes || physicsBytes > negotiatedBytes - visualBytes) {
            throw new IllegalArgumentException("Cube role reservations exceed negotiated residency capacity");
        }
    }

    public static CubeRoleBudgets reservePhysics(int totalCubes, long totalBytes,
                                                int physicsCubes, long physicsBytes) {
        if (totalCubes < 1 || totalBytes < 1 || physicsCubes < 1 || physicsBytes < 1
            || physicsCubes >= totalCubes || physicsBytes >= totalBytes) {
            throw new IllegalArgumentException("Physics reservation must leave positive visual capacity");
        }
        return new CubeRoleBudgets(totalCubes - physicsCubes, totalBytes - physicsBytes,
            physicsCubes, physicsBytes);
    }
}
