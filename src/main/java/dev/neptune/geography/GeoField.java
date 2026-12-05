package dev.neptune.geography;

public enum GeoField {
    ELEVATION(true), CONTINENT(false), PLATE(false), BOUNDARY(false), BOUNDARY_DISTANCE(true),
    MOUNTAIN_INFLUENCE(true), VOLCANIC_INFLUENCE(true);

    public static final int COUNT = values().length;
    private final boolean continuous;

    GeoField(boolean continuous) {
        this.continuous = continuous;
    }

    public boolean continuous() {
        return continuous;
    }
}
