package dev.neptune.cubic;

/** Explicit identity for the new cube dataset, separate from historical column world formats. */
public record CubeWorldDefinition(long seed, int width, int length, int minimumY, int height,
                                  int seaLevel, String generatorFingerprint) {
    public CubeWorldDefinition {
        if (width < 16 || length < 16 || width > 60000000 || length > 60000000
            || height < 16 || height % CubePosition.SIZE != 0 || minimumY % CubePosition.SIZE != 0
            || (long) minimumY + height - 1 > Integer.MAX_VALUE
            || seaLevel < minimumY || seaLevel >= (long) minimumY + height
            || generatorFingerprint == null || generatorFingerprint.isBlank() || generatorFingerprint.length() > 256) {
            throw new IllegalArgumentException("Invalid cube world definition");
        }
    }

    /** Candidate engine bounds include 3,239 blocks above peaks and 1,336 below deepest seabed. */
    public static CubeWorldDefinition proposedPrimary(long seed, String fingerprint) {
        return new CubeWorldDefinition(seed, 250000, 250000, -12288, 24576, 48, fingerprint);
    }
    public int maxYInclusive() { return Math.toIntExact((long) minimumY + height - 1); }

    public boolean containsBlock(int x, int y, int z) {
        long minX = -(long) width / 2, minZ = -(long) length / 2;
        return x >= minX && x < minX + width && z >= minZ && z < minZ + length
            && y >= minimumY && (long) y < (long) minimumY + height;
    }

    public boolean contains(CubePosition position) {
        long x = position.minBlockX(), y = position.minBlockY(), z = position.minBlockZ();
        long minX = -width / 2, minZ = -length / 2;
        return y >= minimumY && y + 15 <= maxYInclusive()
            && x <= minX + width - 1 && x + 15 >= minX
            && z <= minZ + length - 1 && z + 15 >= minZ;
    }
}
