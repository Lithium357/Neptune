package dev.neptune.geology;

import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GridRequest;

/** Layer-major output; each column supplies final terrain and its shared geographic context. */
public record GeologyRequest(GenerationSettings settings, GridRequest grid, int[] columns,
                             int verticalOrigin, int verticalSamples, int verticalSpacing, boolean surfaceRelative) {
    public static final int STRIDE = 12;
    public static final int SURFACE = 0, WATER = 1, RUNOFF = 2, TEMPERATURE = 3, PRECIPITATION = 4,
        PLATE = 5, MOUNTAIN = 6, VOLCANIC = 7, VOLCANIC_FEATURE = 8, BOUNDARY = 9,
        CONTINENTALNESS = 10, OCEAN_REGION = 11;

    public GeologyRequest {
        if (settings == null || grid == null || columns.length != (long) grid.width() * grid.height() * STRIDE
            || verticalSamples < 1 || verticalSpacing < 1 || verticalSpacing > 256
            || (long) grid.width() * grid.height() * verticalSamples > 1048576
            || (long) verticalSamples * verticalSpacing > 8192) {
            throw new IllegalArgumentException("Invalid bounded geological volume");
        }
        if (surfaceRelative ? verticalOrigin < 0 || verticalOrigin > 8192
            : verticalOrigin < settings.minY() || verticalOrigin + (verticalSamples - 1L) * verticalSpacing > settings.maximumY()) {
            throw new IllegalArgumentException("Geological vertical interval is outside configured bounds");
        }
        long estimatedBytes = columns.length * 24L + (long) grid.width() * grid.height() * verticalSamples * 12L + 16384;
        if (estimatedBytes > settings.workingMiB() * 1048576L) {
            throw new IllegalArgumentException("Geological volume exceeds configured working budget");
        }
        for (int column = 0; column < columns.length; column += STRIDE) {
            if (columns[column] < settings.minY() || columns[column] > settings.maximumY()
                || columns[column + PLATE] < 0 || columns[column + PLATE] >= settings.plates()
                || columns[column + MOUNTAIN] < 0 || columns[column + MOUNTAIN] > 1000
                || columns[column + VOLCANIC] < 0 || columns[column + VOLCANIC] > 1000
                || columns[column + RUNOFF] < 0 || columns[column + PRECIPITATION] < 0 || columns[column + PRECIPITATION] > 10000) {
                throw new IllegalArgumentException("Invalid geological column context");
            }
        }
        columns = columns.clone();
    }

    @Override public int[] columns() { return columns.clone(); }
    public int columnCount() { return grid.width() * grid.height(); }
    public int outputElements() { return columnCount() * verticalSamples; }
    public long estimatedWorkingBytes() { return columns.length * 24L + outputElements() * 12L + 16384; }
}
