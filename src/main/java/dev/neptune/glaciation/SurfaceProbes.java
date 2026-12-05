package dev.neptune.glaciation;

import dev.neptune.geography.FixedMath;

/** Fixed physical probe radii make normals/shelter independent of batch and preview sampling spacing. */
public final class SurfaceProbes {
    private SurfaceProbes() { }
    public static boolean westWind(int x, int z, long seed) { return FixedMath.preciseNoise(x, z, 1024, 467, seed) >= 0; }

    public static void write(int[] columns, int at, int ground, int temperature, int rain, int water,
                             int north, int south, int east, int west, int upwind, boolean ice, int icyNeighbors,
                             int x, int z, long seed) {
        int relief = Math.max(Math.max(Math.abs(north - ground), Math.abs(south - ground)), Math.max(Math.abs(east - ground), Math.abs(west - ground)));
        int slope = Math.min(65536, relief * 64);
        int curvature = (north + south + east + west) / 4 - ground;
        int shelter = Math.max(0, Math.min(1024, 256 + Math.max(0, upwind - ground) * 64 + curvature * 32 - slope / 2));
        if (north < ground && south < ground || east < ground && west < ground) { shelter = 0; }
        columns[at + SurfaceRequest.TEMPERATURE] = temperature;
        columns[at + SurfaceRequest.RAIN] = rain;
        columns[at + SurfaceRequest.WATER] = water;
        columns[at + SurfaceRequest.SLOPE] = slope;
        columns[at + SurfaceRequest.SHELTER] = shelter;
        columns[at + SurfaceRequest.MORAINE] = !ice && icyNeighbors > 0 && slope <= 256
            ? 2 + (FixedMath.hash(Math.floorDiv(x, 8), Math.floorDiv(z, 8), 479, seed) >>> 30) : 0;
    }
}
