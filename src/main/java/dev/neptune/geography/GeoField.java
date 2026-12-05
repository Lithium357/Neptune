package dev.neptune.geography;

public enum GeoField {
    ELEVATION(true), CONTINENT(false), PLATE(false), BOUNDARY(false), BOUNDARY_DISTANCE(true),
    MOUNTAIN_INFLUENCE(true), VOLCANIC_INFLUENCE(true), OCEAN_DEPTH(true), OCEAN_REGION(false),
    VOLCANIC_FEATURE(false), CONTINENTALNESS(true), TRENCH_INFLUENCE(true), RIDGE_INFLUENCE(true), CANYON_INFLUENCE(true),
    WATER_LEVEL(false);

    public static final int COUNT = values().length;
    private final boolean continuous;

    GeoField(boolean continuous) {
        this.continuous = continuous;
    }

    public boolean continuous() {
        return continuous;
    }
}
