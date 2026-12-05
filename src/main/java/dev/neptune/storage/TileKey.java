package dev.neptune.storage;

public record TileKey(int spacing, int x, int z) {
    public TileKey {
        if (spacing < 1 || spacing > 4096 || (spacing & (spacing - 1)) != 0) {
            throw new IllegalArgumentException("Spacing must be a power of two in 1..4096");
        }
    }
}
