package dev.neptune.cubic;

/** Three signed section coordinates; deliberately never encoded with BlockPos.asLong. */
public record CubePosition(int x, int y, int z) {
    public static final int SIZE = 16;
    public static final int VOLUME = SIZE * SIZE * SIZE;

    public CubePosition {
        for (int coordinate : new int[]{x, y, z}) {
            if (coordinate < Integer.MIN_VALUE / SIZE || coordinate > Integer.MAX_VALUE / SIZE) {
                throw new IllegalArgumentException("Cube cannot be represented by integer block coordinates");
            }
        }
    }

    public static CubePosition fromBlock(int x, int y, int z) {
        return new CubePosition(Math.floorDiv(x, SIZE), Math.floorDiv(y, SIZE), Math.floorDiv(z, SIZE));
    }
    public int minBlockX() { return Math.multiplyExact(x, SIZE); }
    public int minBlockY() { return Math.multiplyExact(y, SIZE); }
    public int minBlockZ() { return Math.multiplyExact(z, SIZE); }

    public static int localIndex(int x, int y, int z) {
        if (x < 0 || x >= SIZE || y < 0 || y >= SIZE || z < 0 || z >= SIZE) {
            throw new IllegalArgumentException("Block outside local cube");
        }
        return y * SIZE * SIZE + z * SIZE + x;
    }
}
