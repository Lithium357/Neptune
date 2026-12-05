package dev.neptune.landscape;

public final class RegionalTerrainTile {
    private final int x;
    private final int z;
    private final RegionalSettings settings;
    private final int[] delta;

    RegionalTerrainTile(int x, int z, RegionalSettings settings, int[] delta) {
        if (delta.length != (settings.tileCells() + 1) * (settings.tileCells() + 1)) {
            throw new IllegalArgumentException("Regional tile has wrong payload size");
        }
        this.x = x;
        this.z = z;
        this.settings = settings;
        this.delta = delta;
    }

    public int value(int gridX, int gridZ) {
        if (gridX < 0 || gridZ < 0 || gridX > settings.tileCells() || gridZ > settings.tileCells()) {
            throw new IllegalArgumentException("Outside regional tile");
        }
        return delta[gridZ * (settings.tileCells() + 1) + gridX];
    }

    public int interpolate(int worldX, int worldZ) {
        int localX = worldX - Math.multiplyExact(x, settings.span());
        int localZ = worldZ - Math.multiplyExact(z, settings.span());
        if (localX < 0 || localZ < 0 || localX > settings.span() || localZ > settings.span()) {
            throw new IllegalArgumentException("Point belongs to another regional tile");
        }
        int gx = Math.min(settings.tileCells() - 1, localX / settings.spacing());
        int gz = Math.min(settings.tileCells() - 1, localZ / settings.spacing());
        int fx = localX - gx * settings.spacing();
        int fz = localZ - gz * settings.spacing();
        long north = value(gx, gz) + (value(gx + 1, gz) - (long) value(gx, gz)) * fx / settings.spacing();
        long south = value(gx, gz + 1) + (value(gx + 1, gz + 1) - (long) value(gx, gz + 1)) * fx / settings.spacing();
        return (int) (north + (south - north) * fz / settings.spacing());
    }

    public long bytes() { return delta.length * 4L; }
    public int tileX() { return x; }
    public int tileZ() { return z; }
    int[] payload() { return delta; }
}
