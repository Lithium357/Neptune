package dev.neptune.geography;

/** Versioned continental nuclei/branches/basins and invertible coordinate deformations for cubic geography. */
final class CubicMorphology {
    static final int LOBES = 14;
    private static final long SHAPE_SEED = 0x434f4e54494e454eL;
    record Score(int value, int nearest) { }
    private CubicMorphology() { }

    static void initialize(GenerationSettings settings, int[] plan, SeedStream random) {
        double base = Math.min(settings.width(), settings.length()) * .29 / StrictMath.sqrt(settings.continents());
        double[] centersX = new double[settings.continents()], centersZ = new double[settings.continents()], sizes = new double[settings.continents()];
        for (int continent = 0; continent < settings.continents(); continent++) {
            double sizeDraw = random.unit(), size = .55 + sizeDraw * sizeDraw * 1.35;
            double angle = random.unit() * StrictMath.PI * 2, dx = StrictMath.cos(angle), dz = StrictMath.sin(angle);
            double length = base * size * (.9 + random.unit() * 1.6), width = base * size * (.3 + random.unit() * .7);
            double cx = (random.unit() - .5) * settings.width() * .78, cz = (random.unit() - .5) * settings.length() * .78;
            if (continent > 0 && random.unit() < .2) {
                int parent = (int) (random.unit() * continent); double bearing = random.unit() * StrictMath.PI * 2;
                cx = centersX[parent] + StrictMath.cos(bearing) * base * (1.0 + random.unit() * .6);
                cz = centersZ[parent] + StrictMath.sin(bearing) * base * (1.0 + random.unit() * .6);
            } else if (continent > 0) {
                double bestSeparation = -1;
                for (int attempt = 0; attempt < 64; attempt++) {
                    double candidateX = (random.unit() - .5) * settings.width() * .78;
                    double candidateZ = (random.unit() - .5) * settings.length() * .78;
                    double separation = Double.POSITIVE_INFINITY;
                    for (int previous = 0; previous < continent; previous++) {
                        separation = Math.min(separation, StrictMath.hypot(candidateX - centersX[previous], candidateZ - centersZ[previous])
                            / (base * (size + sizes[previous])));
                    }
                    if (separation > bestSeparation) { bestSeparation = separation; cx = candidateX; cz = candidateZ; }
                    if (separation >= 1.45) { break; }
                }
            }
            cx = Math.max(-settings.width() * .39, Math.min(settings.width() * .39, cx));
            cz = Math.max(-settings.length() * .39, Math.min(settings.length() * .39, cz));
            centersX[continent] = cx; centersZ[continent] = cz; sizes[continent] = size;
            int start = GeographicPlan.HEADER + continent * LOBES * 5;
            put(plan, start, cx, cz, width * 1.05, width, continent);
            double bend = (random.unit() - .5) * 1.8;
            for (int lobe = 1; lobe < 8; lobe++) {
                double along = (lobe - 4) / 3.5, side = StrictMath.sin(along * StrictMath.PI) * width * bend;
                double radius = width * (.7 + random.unit() * .35) * (1 - Math.abs(along) * .5);
                double x = cx + dx * along * length - dz * side + (random.unit() - .5) * width * .3;
                double z = cz + dz * along * length + dx * side + (random.unit() - .5) * width * .3;
                put(plan, start + lobe * 5, x, z, radius * (.8 + random.unit() * .4), radius, continent);
            }
            double branchAngle = angle + (random.unit() < .5 ? -1 : 1) * (.6 + random.unit());
            double root = (random.unit() - .5) * length * .65;
            for (int lobe = 8; lobe < 12; lobe++) {
                int step = lobe - 7; double radius = width * (.62 - step * .085);
                put(plan, start + lobe * 5, cx + dx * root + StrictMath.cos(branchAngle) * width * step * .55,
                    cz + dz * root + StrictMath.sin(branchAngle) * width * step * .55, radius, radius * .85, continent);
            }
            for (int lobe = 12; lobe < 14; lobe++) {
                int at = start + lobe * 5;
                if (random.unit() < .55) {
                    double along = (random.unit() - .5) * length * .6, side = (random.unit() - .5) * width * .4;
                    put(plan, at, cx + dx * along - dz * side, cz + dz * along + dx * side,
                        width * (.2 + random.unit() * .3), width * (.15 + random.unit() * .2), -1);
                } else { plan[at + 4] = -1; }
            }
        }
    }
    private static void put(int[] plan, int at, double x, double z, double rx, double rz, int id) {
        plan[at] = (int) StrictMath.round(x); plan[at + 1] = (int) StrictMath.round(z);
        plan[at + 2] = Math.max(128, (int) rx); plan[at + 3] = Math.max(128, (int) rz); plan[at + 4] = id;
    }
    static int shearX(int z, long seed) {
        return FixedMath.preciseNoise(z, 0, 65536, 211, seed) / 2 + FixedMath.preciseNoise(z, 0, 16384, 223, seed) / 6
            + FixedMath.preciseNoise(z, 0, 8192, 251, seed) / 8;
    }
    static int shearZ(int x, long seed) {
        return FixedMath.preciseNoise(x, 0, 65536, 227, seed) / 2 + FixedMath.preciseNoise(x, 0, 24576, 239, seed) / 7
            + FixedMath.preciseNoise(x, 0, 8192, 253, seed) / 8;
    }
    static int shapeX(int x, int z, long seed) { return x + shearX(z, seed ^ SHAPE_SEED) / 2; }
    static int shapeZ(int warpedX, int z, long seed) { return z + shearZ(warpedX, seed ^ SHAPE_SEED) / 2; }
    static int[] worldFromShape(int x, int z, long seed) {
        int worldZ = z - shearZ(x, seed ^ SHAPE_SEED) / 2;
        return new int[]{x - shearX(worldZ, seed ^ SHAPE_SEED) / 2, worldZ};
    }
    static int[] landAnchor(GenerationSettings settings, int[] plan, int continent, long seed) {
        for (int lobe = 0; lobe < 12; lobe++) {
            int at = GeographicPlan.HEADER + (continent * LOBES + lobe) * 5;
            var world = worldFromShape(plan[at], plan[at + 1], seed);
            if (settings.contains(world[0], world[1]) && score(plan, world[0], world[1], seed).value() < plan[5] * 64) { return world; }
        }
        return null;
    }
    static Score score(int[] plan, int x, int z, long seed) {
        int wx = shapeX(x, z, seed), wz = shapeZ(wx, z, seed), value = Integer.MAX_VALUE, hole = Integer.MIN_VALUE, nearest = -1;
        for (int lobe = 0; lobe < plan[6]; lobe++) {
            int at = GeographicPlan.HEADER + lobe * 5;
            if (plan[at + 2] == 0 || plan[at + 3] == 0) { continue; }
            long nx = Math.max(-1000000000L, Math.min(1000000000L, ((long) wx - plan[at]) * 65536 / plan[at + 2]));
            long nz = Math.max(-1000000000L, Math.min(1000000000L, ((long) wz - plan[at + 1]) * 65536 / plan[at + 3]));
            int distance = (int) FixedMath.squareRoot(nx * nx + nz * nz);
            if (plan[at + 4] < 0) { hole = Math.max(hole, 196608 - distance); }
            else {
                int local = lobe % LOBES;
                int previous = local >= 2 && local <= 7 || local >= 9 && local <= 11 ? at - 5 : local == 8 ? at - 40 : -1;
                if (previous >= 0) { distance = Math.min(distance, segmentDistance(plan, previous, at, wx, wz)); }
                if (distance < value) { value = distance; nearest = at; }
            }
        }
        value = Math.max(value, hole) - FixedMath.preciseNoise(x, z, 49152, 257, seed) / 2
            - FixedMath.preciseNoise(x, z, 16384, 263, seed) / 3 - FixedMath.preciseNoise(x, z, 4096, 17, seed) / 6;
        return new Score(value, nearest);
    }
    private static int segmentDistance(int[] plan, int from, int to, int x, int z) {
        long dx = plan[to] - (long) plan[from], dz = plan[to + 1] - (long) plan[from + 1];
        long squared = dx * dx + dz * dz;
        if (squared == 0) { return Integer.MAX_VALUE; }
        long dot = (x - (long) plan[from]) * dx + (z - (long) plan[from + 1]) * dz;
        dot = Math.max(0, Math.min(squared, dot));
        long fraction = squared <= Long.MAX_VALUE / 65536 ? dot * 65536 / squared : dot / Math.max(1, squared / 65536);
        fraction = Math.min(65536, fraction);
        long rx = plan[from + 2] + (plan[to + 2] - (long) plan[from + 2]) * fraction / 65536;
        long rz = plan[from + 3] + (plan[to + 3] - (long) plan[from + 3]) * fraction / 65536;
        long nx = Math.max(-1000000000L, Math.min(1000000000L, (x - plan[from] - dx * fraction / 65536) * 65536 / rx));
        long nz = Math.max(-1000000000L, Math.min(1000000000L, (z - plan[from + 1] - dz * fraction / 65536) * 65536 / rz));
        return (int) FixedMath.squareRoot(nx * nx + nz * nz);
    }
    static void seedContinentalPair(GenerationSettings settings, int[] plan, int plateStart, int continent, SeedStream random) {
        int[] sites = new int[4];
        for (int side = 0; side < 2; side++) {
            int[] chosen = null;
            for (int attempt = 0; attempt < 128; attempt++) {
                int lobe = GeographicPlan.HEADER + (continent * LOBES + (int) (random.unit() * 8)) * 5;
                int x = plan[lobe] + (int) ((random.unit() - .5) * plan[lobe + 2]), z = plan[lobe + 1] + (int) ((random.unit() - .5) * plan[lobe + 3]);
                var world = worldFromShape(x, z, settings.seed());
                if (!settings.contains(world[0], world[1]) || score(plan, world[0], world[1], settings.seed()).value() >= plan[5] * 64) { continue; }
                int bx = world[0] + shearX(world[1], settings.seed()), bz = world[1] + shearZ(bx, settings.seed());
                if (side == 1 && Math.abs((long) bx - sites[0]) + Math.abs((long) bz - sites[1]) < 6000) { continue; }
                chosen = new int[]{bx, bz}; break;
            }
            if (chosen == null) { return; }
            sites[side * 2] = chosen[0]; sites[side * 2 + 1] = chosen[1];
        }
        long dx = (long) sites[2] - sites[0], dz = (long) sites[3] - sites[1], distance = FixedMath.squareRoot(dx * dx + dz * dz);
        if (distance == 0) { return; }
        for (int side = 0; side < 2; side++) {
            int at = plateStart + (continent * 2 + side) * 5, sign = side == 0 ? 1 : -1;
            plan[at] = sites[side * 2]; plan[at + 1] = sites[side * 2 + 1];
            plan[at + 2] = (int) (sign * dx * 700 / distance); plan[at + 3] = (int) (sign * dz * 700 / distance); plan[at + 4] = 1;
        }
    }
}
