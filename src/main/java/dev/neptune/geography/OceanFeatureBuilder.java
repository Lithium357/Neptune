package dev.neptune.geography;

import java.util.ArrayList;
import java.util.Arrays;

final class OceanFeatureBuilder {
    static final int VOLCANO_STRIDE = 9;
    static final int CANYON_STRIDE = 8;

    private OceanFeatureBuilder() {
    }

    static int[] append(GenerationSettings settings, int[] plan) {
        var random = new SeedStream(settings.seed() ^ 0x4f4345414e534545L);
        var volcanoes = new ArrayList<Integer>();
        var canyons = new ArrayList<Integer>();
        int plateStart = GeographicPlan.HEADER + plan[6] * 5;
        int edgeStart = plateStart + plan[7] * 5;
        int scale = Math.max(16, Math.min(1000, Math.min(settings.width(), settings.length()) / 250));
        for (int chain = 0; chain < settings.ocean().hotspotChains(); chain++) {
            for (int attempt = 0; attempt < 200; attempt++) {
                int x = (int) ((random.unit() - 0.5) * settings.width() * 0.85);
                int z = (int) ((random.unit() - 0.5) * settings.length() * 0.85);
                if (GeographicPlan.continentalScore(plan, x, z, settings.cubic()) < plan[5] + 120) {
                    continue;
                }
                int[] origin = GeographicPlan.boundarySpace(x, z, settings.seed(), settings.cubic());
                int plate = nearestPlate(plan, plateStart, settings.cubic() ? origin[0] : x, settings.cubic() ? origin[1] : z);
                double vx = plan[plate + 2];
                double vz = plan[plate + 3];
                double speed = StrictMath.hypot(vx, vz);
                if (speed < 1) {
                    vx = 1;
                    speed = 1;
                }
                int islands = 4 + (int) (random.unit() * 4);
                int step = Math.max(256, (int) (((settings.cubic() ? 9000 : 4000) + random.unit() * 2000) * scale / 1000));
                for (int age = 0; age < islands; age++) {
                    int cx = x + (int) (vx * step * age / speed);
                    int cz = z + (int) (vz * step * age / speed);
                    if (settings.cubic()) {
                        int[] point = GeographicPlan.worldFromBoundarySpace(origin[0] + (int) (vx * step * age / speed),
                            origin[1] + (int) (vz * step * age / speed), settings.seed(), true);
                        cx = point[0]; cz = point[1];
                    }
                    int peak = (int) ((settings.cubic() ? 1900 : 650) + random.unit() * 250 - age * (settings.cubic() ? 400 : 160));
                    int radius = Math.max(256, (int) ((4200 - age * 180 + random.unit() * 600) * scale / 1000));
                    addVolcano(settings, plan, volcanoes, cx, cz, radius, peak, 1, age, random);
                }
                break;
            }
        }
        int arcs = 0;
        int ridges = 0;
        for (int edge = 0; edge < plan[8]; edge++) {
            int offset = edgeStart + edge * 6;
            int type = plan[offset + 4];
            if (type != 3 && type != 5) {
                continue;
            }
            int count = Math.min(10, Math.max(1, plan[offset + 5] / Math.max(512, 7000 * scale / 1000)));
            double dx = (double) plan[offset + 2] - plan[offset];
            double dz = (double) plan[offset + 3] - plan[offset + 1];
            double length = StrictMath.hypot(dx, dz);
            for (int island = 0; island < count; island++) {
                if (type == 3 ? arcs >= 64 : ridges >= 32) {
                    break;
                }
                double fraction = (island + 0.5) / count;
                int x = (int) (plan[offset] + dx * fraction);
                int z = (int) (plan[offset + 1] + dz * fraction);
                int shift = type == 3 ? (int) ((3500 + random.unit() * 1500) * scale / 1000) : 0;
                x += (int) (-dz * shift / length);
                z += (int) (dx * shift / length);
                int[] curved = GeographicPlan.worldFromBoundarySpace(x, z, settings.seed(), settings.cubic());
                x = curved[0];
                z = curved[1];
                int radius = Math.max(256, (int) ((type == 3 ? 3000 : 3600) * scale / 1000));
                int peak = type == 3 ? (int) ((settings.cubic() ? 600 : 200) + random.unit() * (settings.cubic() ? 1600 : 650))
                    : (int) ((settings.cubic() ? -1200 : -250) + random.unit() * (settings.cubic() ? 1400 : 400));
                int before = volcanoes.size();
                addVolcano(settings, plan, volcanoes, x, z, radius, peak, type == 3 ? 2 : 3, island, random);
                if (volcanoes.size() > before) {
                    if (type == 3) {
                        arcs++;
                    } else {
                        ridges++;
                    }
                }
            }
        }
        for (int continent = 0; continent < settings.continents(); continent++) {
            int lobe = GeographicPlan.HEADER + continent * GeographicPlan.lobesPerContinent(settings) * 5;
            int centerX = plan[lobe];
            int centerZ = plan[lobe + 1];
            if (settings.cubic()) {
                var center = CubicMorphology.landAnchor(settings, plan, continent, settings.seed());
                if (center == null) { continue; }
                centerX = center[0]; centerZ = center[1];
            }
            for (int channel = 0; channel < 3; channel++) {
                double angle = random.unit() * StrictMath.PI * 2;
                double dx = StrictMath.cos(angle);
                double dz = StrictMath.sin(angle);
                int inside = 0;
                int outside = Math.max(plan[lobe + 2], plan[lobe + 3]);
                while (outside < Math.max(settings.width(), settings.length())
                    && GeographicPlan.continentalScore(plan, centerX + (int) (dx * outside), centerZ + (int) (dz * outside), settings.cubic()) < plan[5]) {
                    outside *= 2;
                }
                for (int iteration = 0; iteration < 20; iteration++) {
                    int middle = inside + (outside - inside) / 2;
                    if (GeographicPlan.continentalScore(plan, centerX + (int) (dx * middle), centerZ + (int) (dz * middle), settings.cubic()) < plan[5]) {
                        inside = middle;
                    } else {
                        outside = middle;
                    }
                }
                int coastX = centerX + (int) (dx * outside);
                int coastZ = centerZ + (int) (dz * outside);
                int previousX = coastX;
                int previousZ = coastZ;
                for (int section = 1; section <= 4; section++) {
                    int distance = Math.max(256, 4500 * scale / 1000) * section;
                    int bend = (int) ((random.unit() - 0.5) * 1200 * scale / 1000);
                    int x = coastX + (int) (dx * distance - dz * bend);
                    int z = coastZ + (int) (dz * distance + dx * bend);
                    long segmentX = (long) x - previousX;
                    long segmentZ = (long) z - previousZ;
                    int segmentLength = (int) FixedMath.squareRoot(segmentX * segmentX + segmentZ * segmentZ);
                    if (segmentLength > 0) {
                        int width = Math.max(64, (150 + section * 120) * scale / 1000) * (settings.cubic() ? 3 : 1);
                        int firstDepth = section == 1 ? 0 : settings.cubic() ? 800 : 200;
                        int lastDepth = section == 4 ? 0 : settings.cubic() ? 800 : 200;
                        for (int value : new int[]{previousX, previousZ, x, z, segmentLength, width, firstDepth, lastDepth}) {
                            canyons.add(value);
                        }
                    }
                    previousX = x;
                    previousZ = z;
                }
            }
        }
        plan[9] = volcanoes.size() / VOLCANO_STRIDE;
        plan[10] = canyons.size() / CANYON_STRIDE;
        int[] complete = Arrays.copyOf(plan, plan.length + volcanoes.size() + canyons.size());
        int write = plan.length;
        for (int value : volcanoes) {
            complete[write++] = value;
        }
        for (int value : canyons) {
            complete[write++] = value;
        }
        return complete;
    }

    private static int nearestPlate(int[] plan, int start, int x, int z) {
        long best = Long.MAX_VALUE;
        int nearest = start;
        for (int plate = 0; plate < plan[7]; plate++) {
            int offset = start + plate * 5;
            long dx = (long) x - plan[offset];
            long dz = (long) z - plan[offset + 1];
            long distance = dx * dx + dz * dz;
            if (distance < best) {
                best = distance;
                nearest = offset;
            }
        }
        return nearest;
    }

    private static void addVolcano(GenerationSettings settings, int[] plan, ArrayList<Integer> volcanoes,
                                   int x, int z, int radius, int peak, int kind, int age, SeedStream random) {
        if (volcanoes.size() / VOLCANO_STRIDE >= 256 || !settings.contains(x, z)
            || GeographicPlan.continentalScore(plan, x, z, settings.cubic()) < plan[5] + 80) {
            return;
        }
        radius = Math.max(128, radius * settings.ocean().islandScalePermille() / 1000) * (settings.cubic() ? 3 : 1);
        int calderaRadius = peak > 200 && random.unit() < 0.18 ? radius / 8 : 0;
        int calderaDepth = calderaRadius > 0 ? peak / 2 + 200 : 0;
        for (int value : new int[]{x, z, radius, peak, kind, calderaRadius, calderaDepth, age, Integer.MIN_VALUE}) {
            volcanoes.add(value);
        }
    }
}
