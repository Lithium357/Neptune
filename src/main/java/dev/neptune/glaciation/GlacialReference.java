package dev.neptune.glaciation;

import dev.neptune.geography.FixedMath;
import dev.neptune.hydrology.RiverGeometry;

/** Rounded U-shaped bed profiles and shared absolute ice surfaces. */
public final class GlacialReference {
    public static final int VERSION = 2;
    private GlacialReference() { }

    public static int[] calculate(GlacialRequest request) {
        int[] terrain = request.terrain(), curves = request.curves(), background = request.background();
        int[] output = new int[request.outputElements()];
        for (int cell = 0; cell < request.cells(); cell++) {
            int x = request.grid().originX() + cell % request.grid().width() * request.grid().spacing();
            int z = request.grid().originZ() + cell / request.grid().width() * request.grid().spacing();
            int out = cell * GlacialRequest.FIELDS;
            int ground = terrain[cell], bed = ground, surface = Integer.MIN_VALUE;
            output[out + GlacialRequest.OUTLET] = -1;
            int back = cell * GlacialRequest.BACKGROUND_STRIDE;
            if (background[back + 1] > 0) {
                bed = Math.max(request.settings().minY() + 32, ground - background[back]);
                surface = Math.min(request.settings().maximumY() - 16, bed + background[back + 1]);
                output[out + GlacialRequest.OUTLET] = background[back + 3];
                output[out + GlacialRequest.SOURCE] = background[back + 2];
            }
            for (int offset = 0; offset < curves.length; offset += GlacialRequest.CURVE_STRIDE) {
                int radius = curves[offset + 23];
                var projection = RiverGeometry.project(x, z, curves[offset], curves[offset + 1], curves[offset + 2], curves[offset + 3],
                    curves[offset + 4], curves[offset + 5], radius);
                if (projection == null) { continue; }
                int t = projection.fraction(), d = projection.distance();
                int width = RiverGeometry.coordinate(curves[offset + 12], curves[offset + 13], curves[offset + 14], t);
                if (width <= 0 || d > width * 2) { continue; }
                int centerBed = RiverGeometry.coordinate(curves[offset + 6], curves[offset + 7], curves[offset + 8], t);
                long cross = (long) d * d;
                int valley = centerBed + (int) (Math.max(0, ground - centerBed) * cross / ((long) width * width * 4));
                bed = Math.min(bed, Math.max(Math.max(request.settings().minY() + 32, ground - 256), valley));
                if (d > width) { continue; }
                int centerHead = RiverGeometry.coordinate(curves[offset + 9], curves[offset + 10], curves[offset + 11], t);
                int head = centerHead - (int) (Math.max(0, centerHead - centerBed) * cross / ((long) width * width));
                head = Math.min(request.settings().maximumY() - 16, head);
                if (head <= valley || head <= surface) { continue; }
                surface = head;
                int dx = (int) (((long) curves[offset + 2] - curves[offset]) * (65536 - t)
                    + ((long) curves[offset + 4] - curves[offset + 2]) * t);
                int dz = (int) (((long) curves[offset + 3] - curves[offset + 1]) * (65536 - t)
                    + ((long) curves[offset + 5] - curves[offset + 3]) * t);
                long length = FixedMath.squareRoot((long) dx * dx + (long) dz * dz);
                output[out + GlacialRequest.FLOW_X] = length == 0 ? 0 : (int) (dx * 1024L / length);
                output[out + GlacialRequest.FLOW_Z] = length == 0 ? 0 : (int) (dz * 1024L / length);
                output[out + GlacialRequest.SPEED] = RiverGeometry.coordinate(curves[offset + 15], curves[offset + 16], curves[offset + 17], t);
                output[out + GlacialRequest.ARC_DISTANCE] = RiverGeometry.coordinate(curves[offset + 18], curves[offset + 19], curves[offset + 20], t);
                output[out + GlacialRequest.OUTLET] = curves[offset + 21];
                output[out + GlacialRequest.SOURCE] = curves[offset + 22];
            }
            output[out + GlacialRequest.BED] = bed;
            output[out + GlacialRequest.ICE_SURFACE] = surface > bed ? Math.min(surface, bed + 384) : Integer.MIN_VALUE;
            if (output[out + GlacialRequest.ICE_SURFACE] == Integer.MIN_VALUE) {
                for (int field = 2; field < GlacialRequest.FIELDS; field++) { output[out + field] = field == GlacialRequest.OUTLET ? -1 : 0; }
            }
        }
        return output;
    }
}
