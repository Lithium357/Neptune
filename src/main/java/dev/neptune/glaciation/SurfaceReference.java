package dev.neptune.glaciation;

import dev.neptune.geography.FixedMath;
import dev.neptune.hydrology.RiverGeometry;

/** Flow-space fracture bands and sparse climate/shelter-dependent snow, independent of Minecraft APIs. */
public final class SurfaceReference {
    public static final int VERSION = 1;
    private SurfaceReference() { }

    public static int cover(int feature, SurfaceSettings settings) {
        int value = (feature >>> 1) % 100;
        return value < settings.openPercent() ? SurfaceRequest.OPEN
            : value < settings.openPercent() + settings.partialPercent() ? SurfaceRequest.PARTIAL : SurfaceRequest.COVERED;
    }

    public static int[] calculate(SurfaceRequest request) {
        int[] columns = request.columns(), curves = request.curves(), result = new int[request.outputElements()];
        var settings = request.settings();
        long seed = request.world().seed();
        for (int cell = 0; cell < request.cells(); cell++) {
            int at = cell * SurfaceRequest.STRIDE, out = cell * SurfaceRequest.FIELDS;
            int x = request.grid().originX() + cell % request.grid().width() * request.grid().spacing();
            int z = request.grid().originZ() + cell / request.grid().width() * request.grid().spacing();
            int bed = columns[at], head = columns[at + GlacialRequest.ICE_SURFACE];
            boolean ice = head != Integer.MIN_VALUE;
            int ground = ice ? head : bed;
            int moraine = ice || columns[at + SurfaceRequest.SLOPE] > 256 ? 0 : columns[at + SurfaceRequest.MORAINE];
            ground = Math.min(request.world().maximumY(), ground + moraine);
            result[out + SurfaceRequest.SURFACE] = ground;
            result[out + SurfaceRequest.MORAINE_DEPTH] = Math.max(0, ground - (ice ? head : bed));
            result[out + SurfaceRequest.CREVASSE_FLOOR] = Integer.MIN_VALUE;
            int speed = columns[at + GlacialRequest.SPEED];
            boolean icefall = ice && speed >= settings.icefallSpeed();
            result[out + SurfaceRequest.ICEFALL] = icefall ? 1 : 0;
            if (ice && head - bed >= settings.minimumIceDepth() && speed >= settings.minimumSpeed()) {
                int along = columns[at + GlacialRequest.ARC_DISTANCE] + FixedMath.preciseNoise(x, z, 128, 431, seed) / 16384;
                int band = Math.floorDiv(along + settings.fractureSpacing() / 2, settings.fractureSpacing());
                boolean transverse = Math.abs(along - band * settings.fractureSpacing()) <= settings.fractureWidth();
                int lateral = icefall ? lateral(x, z, columns, at, curves) : Integer.MAX_VALUE;
                int sideBand = lateral == Integer.MAX_VALUE ? 0 : Math.floorDiv(lateral + 12, 24);
                boolean longitudinal = icefall && lateral != Integer.MAX_VALUE && Math.abs(lateral - sideBand * 24) <= 1;
                if (transverse || longitudinal) {
                    int feature = FixedMath.hash(columns[at + GlacialRequest.OUTLET], transverse ? band : sideBand, transverse ? 433 : 439, seed);
                    int cover = cover(feature, settings);
                    boolean bridge = cover == SurfaceRequest.COVERED || cover == SurfaceRequest.PARTIAL
                        && FixedMath.preciseNoise(x, z, 64, 443, seed) > 0;
                    int depth = Math.min(settings.maximumCrevasseDepth(), Math.max(6, (head - bed) * 2 / 3));
                    result[out + SurfaceRequest.CREVASSE_FLOOR] = Math.max(bed + 2, head - depth);
                    result[out + SurfaceRequest.COVER] = cover;
                    result[out + SurfaceRequest.BRIDGE] = bridge ? 1 : 0;
                    result[out + SurfaceRequest.FEATURE_ID] = feature;
                    result[out + SurfaceRequest.FRACTURE_KIND] = transverse ? 1 : 2;
                    if (bridge) { result[out + SurfaceRequest.SNOW_KIND] = SurfaceRequest.POWDER_SNOW; result[out + SurfaceRequest.SNOW_DEPTH] = 1; }
                    continue;
                }
            }
            if (columns[at + SurfaceRequest.TEMPERATURE] > 0 || columns[at + SurfaceRequest.WATER] > ground && !ice
                || columns[at + SurfaceRequest.SLOPE] > 384 || ice && columns[at + GlacialRequest.SOURCE] == 0) { continue; }
            int shelter = columns[at + SurfaceRequest.SHELTER], rain = columns[at + SurfaceRequest.RAIN];
            int deposit = FixedMath.preciseNoise(x, z, 64, 449, seed);
            int kind = SurfaceRequest.REGULAR_SNOW;
            int depth = 1 + (FixedMath.hash(Math.floorDiv(x, 8), Math.floorDiv(z, 8), 457, seed) >>> 30);
            if (shelter >= 768 && columns[at + SurfaceRequest.SLOPE] <= 64 && rain >= 400
                && (FixedMath.hash(Math.floorDiv(x, 4), Math.floorDiv(z, 4), 461, seed) >>> 1) % 1000 < settings.shelteredPowderPermille()) {
                kind = SurfaceRequest.POWDER_SNOW; depth = 1;
            } else if (shelter >= 640 && columns[at + SurfaceRequest.SLOPE] <= 96 && rain >= 400 && deposit > 10000) {
                kind = SurfaceRequest.DEEP_SNOW; depth = 1 + Math.min(2, (deposit - 10000) / 8000);
            }
            if (kind != SurfaceRequest.REGULAR_SNOW) { depth = Math.min(depth, request.world().maximumY() - ground); }
            if (ground < request.world().maximumY() && depth > 0) {
                result[out + SurfaceRequest.SNOW_KIND] = kind; result[out + SurfaceRequest.SNOW_DEPTH] = depth;
            }
        }
        return result;
    }

    private static int lateral(int x, int z, int[] columns, int at, int[] curves) {
        int best = Integer.MAX_VALUE, signed = Integer.MAX_VALUE;
        for (int offset = 0; offset < curves.length; offset += GlacialRequest.CURVE_STRIDE) {
            if (curves[offset + 21] != columns[at + GlacialRequest.OUTLET]) { continue; }
            var projection = RiverGeometry.project(x, z, curves[offset], curves[offset + 1], curves[offset + 2], curves[offset + 3],
                curves[offset + 4], curves[offset + 5], curves[offset + 23]);
            if (projection == null || projection.distance() >= best) { continue; }
            best = projection.distance();
            int cx = RiverGeometry.coordinate(curves[offset], curves[offset + 2], curves[offset + 4], projection.fraction());
            int cz = RiverGeometry.coordinate(curves[offset + 1], curves[offset + 3], curves[offset + 5], projection.fraction());
            signed = (int) (((x - (long) cx) * columns[at + GlacialRequest.FLOW_Z]
                - (z - (long) cz) * columns[at + GlacialRequest.FLOW_X]) / 1024);
        }
        return signed;
    }
}
