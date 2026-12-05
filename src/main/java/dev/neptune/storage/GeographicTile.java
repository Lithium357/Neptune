package dev.neptune.storage;

import dev.neptune.geography.GeoField;

public final class GeographicTile {
    private final TileKey key;
    private final int cells;
    private final int[] data;

    public GeographicTile(TileKey key, int cells, int[] values) {
        if (values.length != (cells + 1) * (cells + 1) * GeoField.COUNT) {
            throw new IllegalArgumentException("Unexpected geographic tile dimensions");
        }
        this.key = key;
        this.cells = cells;
        data = values.clone();
    }

    public TileKey key() {
        return key;
    }

    public int cells() {
        return cells;
    }

    public int value(int x, int z, GeoField field) {
        if (x < 0 || z < 0 || x > cells || z > cells) {
            throw new IndexOutOfBoundsException("Tile sample is outside its halo");
        }
        return data[(z * (cells + 1) + x) * GeoField.COUNT + field.ordinal()];
    }

    public int rawValue(int index) {
        return data[index];
    }

    public int elements() {
        return data.length;
    }

    public long bytes() {
        return data.length * (long) Integer.BYTES;
    }
}
