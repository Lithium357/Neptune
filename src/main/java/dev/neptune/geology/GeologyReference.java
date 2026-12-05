package dev.neptune.geology;

import dev.neptune.geography.FixedMath;

import static dev.neptune.geology.GeologicalMaterial.*;

/** Simplified lithologic provinces and displaced strata, not isolated ore-style rock blobs. */
public final class GeologyReference {
    public static final int VERSION = 1;

    private GeologyReference() { }

    public record Column(int surface, int water, int runoff, int temperature, int precipitation,
                         int province, int mountain, int volcanic, int feature,
                         int basementTop, int structuralOffset, int bedThickness) {
        public GeologicalMaterial at(int x, int y, int z, int seaLevel, long seed) {
            int depth = surface - y;
            if (depth < 0) { return AIR; }
            int stratum = Math.floorDiv(y - structuralOffset, bedThickness);
            int volcanicFloor = feature > 0 ? seaLevel - 800
                + FixedMath.preciseNoise(x, z, 4096, 353, seed) / 256 : surface - 96 - volcanic / 2;
            if ((volcanic >= 650 || feature > 0) && y >= volcanicFloor) {
                if (feature > 0 && Math.abs(surface - seaLevel) <= 24 && depth < 5) { return BLACK_VOLCANIC_SAND; }
                if (feature > 0 && surface > seaLevel + 128 && depth < 3
                    && FixedMath.preciseNoise(x, z, 1024, 293, seed) > 16000) { return VOLCANIC_ASH; }
                if (feature > 0 && y > seaLevel && depth < 80) { return SCORIA; }
                return Math.floorMod(stratum, 5) == 0 && depth < 256 ? TUFF : BASALT;
            }
            if (province == 0 && depth < 12 && surface > seaLevel + 4 && temperature > 0 && precipitation > 600
                && runoff > 0 && runoff < 4096 && water != Integer.MIN_VALUE
                && FixedMath.preciseNoise(x, z, 512, 307, seed) > 18000) { return TRAVERTINE; }
            int grade = Math.min(1000, mountain + Math.max(0, basementTop - y) / 2);
            if (y < basementTop) {
                int intrusion = FixedMath.preciseNoise(x + y * 3, z - y * 2, 8192, 283, seed);
                if (y < seaLevel - 800 + structuralOffset / 2 && intrusion < 18000) { return DEEPSLATE; }
                if (mountain >= 550) { return Math.floorMod(stratum, 3) == 0 ? SCHIST : GNEISS; }
                return intrusion > 10000 ? GRANITE : intrusion < -12000 ? DIORITE : ANDESITE;
            }
            int layer = Math.floorMod(stratum, 4);
            GeologicalMaterial original = switch (province) {
                case 0 -> layer < 2 ? LIMESTONE : layer == 2 ? SHALE : CALCITE;
                case 1 -> layer < 2 ? SHALE : layer == 2 ? SANDSTONE : LIMESTONE;
                case 2 -> layer < 2 ? SANDSTONE : layer == 2 ? LIMESTONE : STONE;
                default -> layer == 0 ? ANDESITE : layer == 3 ? GRANITE : STONE;
            };
            return metamorphose(original, grade);
        }
    }

    public static GeologicalMaterial metamorphose(GeologicalMaterial original, int grade) {
        if (grade < 550) { return original; }
        return switch (original) {
            case LIMESTONE, CALCITE -> MARBLE;
            case SHALE -> grade >= 850 ? SCHIST : SLATE;
            case SANDSTONE -> QUARTZITE;
            case STONE, ANDESITE, GRANITE, DIORITE -> grade >= 850 ? GNEISS : SCHIST;
            default -> original;
        };
    }

    public static Column prepare(int x, int z, int[] columns, int offset, int seaLevel, long seed) {
        int plate = columns[offset + GeologyRequest.PLATE];
        int mountain = columns[offset + GeologyRequest.MOUNTAIN];
        int provinceNoise = FixedMath.preciseNoise(x, z, 16384, 271 + plate * 313, seed);
        int province = provinceNoise < -11000 ? 0 : provinceNoise < 0 ? 1 : provinceNoise < 11000 ? 2 : 3;
        if (columns[offset] < seaLevel && columns[offset + GeologyRequest.OCEAN_REGION] == 1
            && columns[offset + GeologyRequest.TEMPERATURE] > 100) { province = 0; }
        int orientation = FixedMath.hash(plate, 0, 317, seed) & 3;
        int along = switch (orientation) { case 0 -> x; case 1 -> x + z; case 2 -> z; default -> -x + z; };
        int phase = Math.floorMod(along + (FixedMath.hash(plate, 0, 331, seed) & 2047), 2048);
        int wave = phase < 1024 ? phase : 2048 - phase;
        int roundedWave = (int) ((long) wave * wave * (3072 - 2 * wave) / 1048576);
        int fold = (roundedWave - 512) * mountain / 4000;
        int offsetY = FixedMath.preciseNoise(x, z, 4096, 277, seed) / 128 + fold;
        if (columns[offset + GeologyRequest.BOUNDARY] == 6) { offsetY += (FixedMath.hash(plate, 0, 337, seed) >>> 24) - 128; }
        int basement = seaLevel - 180 + (int) ((long) mountain * mountain * 1800 / 1000000)
            - Math.min(200, Math.max(0, columns[offset + GeologyRequest.CONTINENTALNESS]) / 4)
            + FixedMath.preciseNoise(x, z, 8192, 281, seed) / 256;
        int thickness = 24 + (FixedMath.hash(plate, 0, 347, seed) >>> 28) * 4;
        return new Column(columns[offset], columns[offset + GeologyRequest.WATER], columns[offset + GeologyRequest.RUNOFF],
            columns[offset + GeologyRequest.TEMPERATURE], columns[offset + GeologyRequest.PRECIPITATION], province, mountain,
            columns[offset + GeologyRequest.VOLCANIC], columns[offset + GeologyRequest.VOLCANIC_FEATURE], basement, offsetY, thickness);
    }

    public static int[] preparedColumns(GeologyRequest request) {
        int[] result = request.columns();
        for (int index = 0; index < request.columnCount(); index++) {
            int x = request.grid().originX() + index % request.grid().width() * request.grid().spacing();
            int z = request.grid().originZ() + index / request.grid().width() * request.grid().spacing();
            Column column = prepare(x, z, result, index * GeologyRequest.STRIDE, request.settings().seaLevel(), request.settings().seed());
            int offset = index * GeologyRequest.STRIDE;
            result[offset + 5] = column.province();
            result[offset + 9] = column.basementTop();
            result[offset + 10] = column.structuralOffset();
            result[offset + 11] = column.bedThickness();
        }
        return result;
    }

    public static int[] calculate(GeologyRequest request) {
        int[] input = request.columns();
        int[] result = new int[request.outputElements()];
        for (int columnIndex = 0; columnIndex < request.columnCount(); columnIndex++) {
            int x = request.grid().originX() + columnIndex % request.grid().width() * request.grid().spacing();
            int z = request.grid().originZ() + columnIndex / request.grid().width() * request.grid().spacing();
            var column = prepare(x, z, input, columnIndex * GeologyRequest.STRIDE, request.settings().seaLevel(), request.settings().seed());
            for (int level = 0; level < request.verticalSamples(); level++) {
                int y = request.surfaceRelative() ? column.surface() - request.verticalOrigin() - level * request.verticalSpacing()
                    : request.verticalOrigin() + level * request.verticalSpacing();
                result[level * request.columnCount() + columnIndex] = y < request.settings().minY() || y > request.settings().maximumY()
                    ? AIR.ordinal() : column.at(x, y, z, request.settings().seaLevel(), request.settings().seed()).ordinal();
            }
        }
        return result;
    }
}
