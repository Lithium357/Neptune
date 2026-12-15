package dev.neptune.cubic;

/** Immutable direct-sky blocker heights for one16x16 horizontal footprint. */
public final class CubeSkyColumn {
    public static final long RESIDENT_BYTES = 2048;
    private final int x, z;
    private final int[] blockers;

    public CubeSkyColumn(int x, int z, int[] blockers) {
        new CubePosition(x, 0, z);
        if (blockers == null || blockers.length != 256) { throw new IllegalArgumentException("Sky footprint requires256 rays"); }
        this.x = x; this.z = z; this.blockers = blockers.clone();
    }
    public int x() { return x; }
    public int z() { return z; }
    public int[] blockers() { return blockers.clone(); }
    public int highestBlockingY(int localX, int localZ) {
        if (localX < 0 || localX > 15 || localZ < 0 || localZ > 15) { throw new IllegalArgumentException("Ray outside sky footprint"); }
        return blockers[localZ * 16 + localX];
    }
    public void validate(CubeWorldDefinition definition) {
        if (!definition.contains(new CubePosition(x, Math.floorDiv(definition.minimumY(), 16), z))) {
            throw new IllegalArgumentException("Sky footprint outside world");
        }
        for (int blocker : blockers) {
            if (blocker < (long) definition.minimumY() - 1 || blocker > definition.maxYInclusive()) {
                throw new IllegalArgumentException("Sky blocker outside world");
            }
        }
    }
}
