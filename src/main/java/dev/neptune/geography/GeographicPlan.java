package dev.neptune.geography;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.ArrayList;

/** Immutable global continental geometry and moving-plate model, shared by every tile and backend. */
public final class GeographicPlan {
    public static final int ALGORITHM_VERSION = 11;
    public static final int CUBIC_ALGORITHM_VERSION = 13;
    public static final int CUBIC_RELIEF_REVISION = 5;
    public static final int HEADER = 18;
    private final GenerationSettings settings;
    private final int[] packed;
    private final String fingerprint;

    private GeographicPlan(GenerationSettings settings, int[] packed) {
        this.settings = settings;
        this.packed = packed.clone();
        fingerprint = fingerprint(settings, packed);
    }

    public static GeographicPlan create(GenerationSettings settings) {
        int lobes = settings.continents() * lobesPerContinent(settings);
        int[] packed = new int[HEADER + lobes * 5 + settings.plates() * 5];
        packed[0] = (int) settings.seed();
        packed[1] = (int) (settings.seed() >>> 32);
        packed[2] = settings.seaLevel();
        packed[3] = settings.minY();
        packed[4] = settings.maximumY();
        packed[6] = lobes;
        packed[7] = settings.plates();
        packed[17] = settings.ocean().maximumDepth();
        SeedStream random = new SeedStream(settings.seed());
        if (settings.cubic()) { CubicMorphology.initialize(settings, packed, random); }
        else {
        double rotation = random.unit() * StrictMath.PI * 2;
        double baseRadiusX = settings.width() * 0.26 / StrictMath.sqrt(settings.continents());
        double baseRadiusZ = settings.length() * 0.26 / StrictMath.sqrt(settings.continents());
        for (int continent = 0; continent < settings.continents(); continent++) {
            double angle = rotation + continent * StrictMath.PI * 2 / settings.continents();
            int centerX = settings.continents() == 1 ? 0 : (int) (StrictMath.cos(angle) * settings.width() * 0.28);
            int centerZ = settings.continents() == 1 ? 0 : (int) (StrictMath.sin(angle) * settings.length() * 0.28);
            centerX += (int) ((random.unit() - 0.5) * settings.width() * 0.08);
            centerZ += (int) ((random.unit() - 0.5) * settings.length() * 0.08);
            for (int lobe = 0; lobe < 4; lobe++) {
                int offset = HEADER + (continent * 4 + lobe) * 5;
                packed[offset] = centerX + (int) ((random.unit() - 0.5) * baseRadiusX * 1.4);
                packed[offset + 1] = centerZ + (int) ((random.unit() - 0.5) * baseRadiusZ * 1.4);
                packed[offset + 2] = Math.max(128, (int) (baseRadiusX * (0.65 + random.unit() * 0.6)));
                packed[offset + 3] = Math.max(128, (int) (baseRadiusZ * (0.65 + random.unit() * 0.6)));
                packed[offset + 4] = continent;
            }
        }
        }
        int calibrationWidth = Math.min(512, Math.max(32, settings.width() / 256));
        int calibrationLength = Math.min(512, Math.max(32, settings.length() / 256));
        int[] scores = new int[calibrationWidth * calibrationLength];
        for (int z = 0; z < calibrationLength; z++) {
            for (int x = 0; x < calibrationWidth; x++) {
                int worldX = (int) (-settings.width() / 2L + (2L * x + 1) * settings.width() / (2L * calibrationWidth));
                int worldZ = (int) (-settings.length() / 2L + (2L * z + 1) * settings.length() / (2L * calibrationLength));
                scores[z * calibrationWidth + x] = continentalScore(packed, worldX, worldZ, settings.cubic());
            }
        }
        Arrays.sort(scores);
        packed[5] = scores[(int) ((long) scores.length * (1000 - settings.oceanPermille()) / 1000)];
        int plateStart = HEADER + lobes * 5;
        for (int plate = 0; plate < settings.plates(); plate++) {
            int offset = plateStart + plate * 5;
            packed[offset] = (int) ((random.unit() - 0.5) * settings.width());
            packed[offset + 1] = (int) ((random.unit() - 0.5) * settings.length());
            packed[offset + 2] = (int) ((random.unit() - 0.5) * 2048);
            packed[offset + 3] = (int) ((random.unit() - 0.5) * 2048);
            int[] world = settings.cubic() ? worldFromBoundarySpace(packed[offset], packed[offset + 1], settings.seed(), true)
                : new int[]{packed[offset], packed[offset + 1]};
            packed[offset + 4] = continentalScore(packed, world[0], world[1], settings.cubic()) < packed[5] ? 1 : 0;
        }
        if (settings.cubic()) {
            for (int continent = 0; continent < Math.min(settings.continents(), settings.plates() / 2); continent++) {
                CubicMorphology.seedContinentalPair(settings, packed, plateStart, continent, random);
            }
        }
        var edges = new ArrayList<Integer>();
        for (int first = 0; first < settings.plates(); first++) {
            for (int second = first + 1; second < settings.plates(); second++) {
                appendBoundary(settings, packed, plateStart, first, second, edges);
            }
        }
        packed[8] = edges.size() / 6;
        int[] complete = Arrays.copyOf(packed, packed.length + edges.size());
        for (int index = 0; index < edges.size(); index++) {
            complete[packed.length + index] = edges.get(index);
        }
        complete = OceanFeatureBuilder.append(settings, complete);
        var calibration = new GeographicPlan(settings, complete);
        int[] oceanScores = new int[128 * 128];
        int oceanCount = 0;
        for (int z = 0; z < 128; z++) {
            for (int x = 0; x < 128; x++) {
                int worldX = (int) (-settings.width() / 2L + (2L * x + 1) * settings.width() / 256);
                int worldZ = (int) (-settings.length() / 2L + (2L * z + 1) * settings.length() / 256);
                int severity = calibration.sampleInternal(worldX, worldZ, null, 0, true);
                if (severity >= 0) {
                    oceanScores[oceanCount++] = severity;
                }
            }
        }
        if (oceanCount < 100) {
            throw new IllegalArgumentException("Insufficient ocean samples for depth calibration");
        }
        Arrays.sort(oceanScores, 0, oceanCount);
        int cumulative = 0;
        int previous = 0;
        int[] fractions = settings.ocean().packed();
        for (int band = 0; band < 6; band++) {
            cumulative += fractions[band];
            complete[11 + band] = Math.max(previous + 1, oceanScores[Math.min(oceanCount - 1, (int) ((long) oceanCount * cumulative / 1000))]);
            previous = complete[11 + band];
        }
        var relief = new GeographicPlan(settings, complete);
        int volcanoStart = HEADER + complete[6] * 5 + complete[7] * 5 + complete[8] * 6;
        int[] point = new int[GeoField.COUNT];
        for (int volcano = 0; volcano < complete[9]; volcano++) {
            int offset = volcanoStart + volcano * OceanFeatureBuilder.VOLCANO_STRIDE;
            int radius = complete[offset + 5];
            if (radius == 0) {
                continue;
            }
            relief.sample(complete[offset], complete[offset + 1], point, 0);
            int center = point[GeoField.ELEVATION.ordinal()];
            int rim = Integer.MAX_VALUE;
            int samples = Math.max(16, Math.min(256, radius / 8));
            for (int sample = 0; sample < samples; sample++) {
                double angle = sample * StrictMath.PI * 2 / samples;
                int x = complete[offset] + (int) StrictMath.round(StrictMath.cos(angle) * radius);
                int z = complete[offset + 1] + (int) StrictMath.round(StrictMath.sin(angle) * radius);
                relief.sample(x, z, point, 0);
                rim = Math.min(rim, point[GeoField.ELEVATION.ordinal()]);
            }
            if (rim > settings.seaLevel() + 8 && center < rim - 8) {
                complete[offset + 8] = rim - 4;
            }
        }
        return new GeographicPlan(settings, complete);
    }

    private static void appendBoundary(GenerationSettings settings, int[] plan, int start, int first, int second,
                                       ArrayList<Integer> result) {
        int a = start + first * 5;
        int b = start + second * 5;
        long deltaX = (long) plan[b] - plan[a];
        long deltaZ = (long) plan[b + 1] - plan[a + 1];
        long separation = FixedMath.squareRoot(deltaX * deltaX + deltaZ * deltaZ);
        if (separation == 0) {
            return;
        }
        double middleX = (plan[a] + (double) plan[b]) / 2;
        double middleZ = (plan[a + 1] + (double) plan[b + 1]) / 2;
        double directionX = -deltaZ / (double) separation;
        double directionZ = deltaX / (double) separation;
        double extent = (Math.max(settings.width(), settings.length()) + 64000.0) * 2;
        double[] interval = {-extent, extent};
        for (int other = 0; other < settings.plates(); other++) {
            if (other == first || other == second) {
                continue;
            }
            int k = start + other * 5;
            double normalX = 2.0 * (plan[k] - plan[a]);
            double normalZ = 2.0 * (plan[k + 1] - plan[a + 1]);
            double limit = (double) plan[k] * plan[k] + (double) plan[k + 1] * plan[k + 1]
                - (double) plan[a] * plan[a] - (double) plan[a + 1] * plan[a + 1];
            if (!clip(interval, normalX * directionX + normalZ * directionZ, limit - normalX * middleX - normalZ * middleZ)) {
                return;
            }
        }
        double boundX = settings.width() / 2.0 + 32000;
        double boundZ = settings.length() / 2.0 + 32000;
        if (!clip(interval, directionX, boundX - middleX) || !clip(interval, -directionX, boundX + middleX)
            || !clip(interval, directionZ, boundZ - middleZ) || !clip(interval, -directionZ, boundZ + middleZ)
            || interval[1] - interval[0] < 1) {
            return;
        }
        int firstX = (int) StrictMath.round(middleX + directionX * interval[0]);
        int firstZ = (int) StrictMath.round(middleZ + directionZ * interval[0]);
        int secondX = (int) StrictMath.round(middleX + directionX * interval[1]);
        int secondZ = (int) StrictMath.round(middleZ + directionZ * interval[1]);
        long lengthX = (long) secondX - firstX;
        long lengthZ = (long) secondZ - firstZ;
        int length = (int) FixedMath.squareRoot(lengthX * lengthX + lengthZ * lengthZ);
        if (length < 1) {
            return;
        }
        long normal = ((plan[b + 2] - plan[a + 2]) * deltaX + (plan[b + 3] - plan[a + 3]) * deltaZ) / separation;
        int continental = plan[a + 4] + plan[b + 4];
        int type = normal < -128 ? (continental == 2 ? 1 : continental == 1 ? 2 : 3)
            : normal > 128 ? (continental == 2 ? 4 : 5) : 6;
        for (int value : new int[]{firstX, firstZ, secondX, secondZ, type, length}) {
            result.add(value);
        }
    }

    private static boolean clip(double[] interval, double coefficient, double limit) {
        if (StrictMath.abs(coefficient) < 1e-9) {
            return limit >= -1e-6;
        }
        double value = limit / coefficient;
        if (coefficient > 0) {
            interval[1] = Math.min(interval[1], value);
        } else {
            interval[0] = Math.max(interval[0], value);
        }
        return interval[0] <= interval[1];
    }

    public GenerationSettings settings() {
        return settings;
    }

    public int[] packed() {
        return packed.clone();
    }

    public String fingerprint() {
        return fingerprint;
    }

    public int algorithmVersion() { return settings.cubic() ? CUBIC_ALGORITHM_VERSION : ALGORITHM_VERSION; }
    static int lobesPerContinent(GenerationSettings settings) { return settings.cubic() ? CubicMorphology.LOBES : 4; }

    static int boundaryDisplacement(int x, int z, boolean northSouth, long seed) {
        return FixedMath.preciseNoise(x, z, 16384, northSouth ? 89 : 71, seed) / 20
            + FixedMath.preciseNoise(x, z, 65536, northSouth ? 233 : 229, seed) / 40;
    }

    static int[] worldFromBoundarySpace(int x, int z, long seed) {
        int worldX = x;
        int worldZ = z;
        for (int iteration = 0; iteration < 24; iteration++) {
            int nextX = x - boundaryDisplacement(worldX, worldZ, false, seed);
            int nextZ = z - boundaryDisplacement(worldX, worldZ, true, seed);
            if (nextX == worldX && nextZ == worldZ) { break; }
            worldX = nextX;
            worldZ = nextZ;
        }
        return new int[]{worldX, worldZ};
    }
    static int[] worldFromBoundarySpace(int x, int z, long seed, boolean cubic) {
        if (!cubic) { return worldFromBoundarySpace(x, z, seed); }
        int worldZ = z - CubicMorphology.shearZ(x, seed);
        return new int[]{x - CubicMorphology.shearX(worldZ, seed), worldZ};
    }
    static int[] boundarySpace(int x, int z, long seed, boolean cubic) {
        if (!cubic) { return new int[]{x + boundaryDisplacement(x, z, false, seed), z + boundaryDisplacement(x, z, true, seed)}; }
        int wx = x + CubicMorphology.shearX(z, seed);
        return new int[]{wx, z + CubicMorphology.shearZ(wx, seed)};
    }
    static int continentalScore(int[] plan, int x, int z, boolean cubic) {
        if (!cubic) { return continentalScore(plan, x, z); }
        long seed = Integer.toUnsignedLong(plan[0]) | (long) plan[1] << 32;
        return Math.floorDiv(CubicMorphology.score(plan, x, z, seed).value(), 64);
    }

    static int continentalScore(int[] plan, int x, int z) {
        int score = Integer.MAX_VALUE;
        for (int lobe = 0; lobe < plan[6]; lobe++) {
            int offset = HEADER + lobe * 5;
            long normalizedX = ((long) x - plan[offset]) * 1024 / plan[offset + 2];
            long normalizedZ = ((long) z - plan[offset + 1]) * 1024 / plan[offset + 3];
            score = Math.min(score, (int) FixedMath.squareRoot(normalizedX * normalizedX + normalizedZ * normalizedZ));
        }
        long seed = Integer.toUnsignedLong(plan[0]) | (long) plan[1] << 32;
        return score - FixedMath.noise(x, z, 4096, 17, seed) / 256;
    }

    public void sample(int x, int z, int[] target, int outputOffset) {
        sampleInternal(x, z, target, outputOffset, false);
    }

    private int sampleInternal(int x, int z, int[] target, int outputOffset, boolean calibrating) {
        int nearestLobe = -1;
        int score = Integer.MAX_VALUE;
        if (settings.cubic()) {
            var continental = CubicMorphology.score(packed, x, z, settings.seed()); score = continental.value(); nearestLobe = continental.nearest();
        } else {
        for (int lobe = 0; lobe < packed[6]; lobe++) {
            int offset = HEADER + lobe * 5;
            long normalizedX = Math.max(-1000000000L, Math.min(1000000000L, ((long) x - packed[offset]) * 65536 / packed[offset + 2]));
            long normalizedZ = Math.max(-1000000000L, Math.min(1000000000L, ((long) z - packed[offset + 1]) * 65536 / packed[offset + 3]));
            int distance = (int) FixedMath.squareRoot(normalizedX * normalizedX + normalizedZ * normalizedZ);
            if (distance < score) {
                score = distance;
                nearestLobe = offset;
            }
        }
        score -= FixedMath.preciseNoise(x, z, 4096, 17, settings.seed()) / 4;
        }
        int fineMargin = packed[5] * 64 - score;
        int margin = fineMargin / 64;
        int first = -1;
        long firstDistance = Long.MAX_VALUE;
        int plateStart = HEADER + packed[6] * 5;
        int warpedX = settings.cubic() ? x + CubicMorphology.shearX(z, settings.seed()) : x + boundaryDisplacement(x, z, false, settings.seed());
        int warpedZ = settings.cubic() ? z + CubicMorphology.shearZ(warpedX, settings.seed()) : z + boundaryDisplacement(x, z, true, settings.seed());
        for (int plate = 0; plate < packed[7]; plate++) {
            int offset = plateStart + plate * 5;
            long deltaX = (long) warpedX - packed[offset];
            long deltaZ = (long) warpedZ - packed[offset + 1];
            long distance = deltaX * deltaX + deltaZ * deltaZ;
            if (distance < firstDistance) {
                first = offset;
                firstDistance = distance;
            }
        }
        int boundaryDistance = Integer.MAX_VALUE;
        int boundary = 0;
        int mountain = 0;
        int volcanic = 0;
        int trench = 0;
        int ridge = 0;
        int rift = 0;
        int faultOffset = 0;
        boolean cliff = false;
        int edgeStart = plateStart + packed[7] * 5;
        for (int edge = 0; edge < packed[8]; edge++) {
            int offset = edgeStart + edge * 6;
            long deltaX = (long) packed[offset + 2] - packed[offset];
            long deltaZ = (long) packed[offset + 3] - packed[offset + 1];
            long length = packed[offset + 5];
            long along = (((long) warpedX - packed[offset]) * deltaX + ((long) warpedZ - packed[offset + 1]) * deltaZ) / length;
            along = Math.max(0, Math.min(length, along));
            long nearestX = packed[offset] + deltaX * along / length;
            long nearestZ = packed[offset + 1] + deltaZ * along / length;
            long distanceX = warpedX - nearestX;
            long distanceZ = warpedZ - nearestZ;
            int distance = (int) FixedMath.squareRoot(distanceX * distanceX + distanceZ * distanceZ);
            int type = packed[offset + 4];
            if (distance < boundaryDistance) {
                boundaryDistance = distance;
                boundary = type;
            }
            int influence = Math.max(0, 1000 - (int) Math.min(1000, distance * 1000L / 16000));
            if (type == 1 || type == 2) {
                int belt = settings.cubic() ? Math.max(0, 1000 - (int) Math.min(1000, distance * 1000L / 32000)) : influence;
                mountain = Math.max(mountain, belt);
            }
            if (type == 2 || type == 3 || type == 5) {
                volcanic = Math.max(volcanic, influence);
            }
            if (type == 2 || type == 3) {
                trench = Math.max(trench, influence);
            }
            if (type == 5) {
                ridge = Math.max(ridge, influence);
            }
            if (type == 4 || type == 6) {
                rift = Math.max(rift, influence);
            }
            if (type == 6) {
                long crossDistance = (((long) warpedX - packed[offset]) * deltaZ
                    - ((long) warpedZ - packed[offset + 1]) * deltaX) / length;
                int side = (int) Math.max(-1000, Math.min(1000, crossDistance * 1000 / 32));
                int endFade = (int) Math.min(1000, Math.min(along, length - along) * 1000 / 2000);
                faultOffset += (int) ((long) side * influence * endFade * 128 / 1000000000);
                cliff |= Math.abs(crossDistance) < 80 && influence > 800 && endFade > 500;
            }
        }
        int coast = Math.max(0, -margin);
        int narrowTrench = (int) ((long) trench * trench * trench * trench / 1000000000);
        int offshore = (int) Math.max(0, Math.min(1000, (coast - 60L) * 1000 / 180));
        int severity = (int) Math.max(1, Math.min(1000000000L, coast * 64L + 4096
            + FixedMath.noise(x, z, 16384, 53, settings.seed()) / 64
            + (long) narrowTrench * offshore * 2048 / 1000 - ridge * (settings.cubic() ? 8L : 32L) + faultOffset * 128L));
        if (calibrating) {
            return fineMargin > 0 ? -1 : severity;
        }
        if (fineMargin <= 0) {
            mountain = 0;
        }
        int detailX = x + FixedMath.noise(x, z, 256, 1013, settings.seed()) / 512;
        int detailZ = z + FixedMath.noise(x, z, 256, 1019, settings.seed()) / 512;
        long detail = (FixedMath.noise(detailX, detailZ, 64, 991, settings.seed()) * 8L
            + FixedMath.noise(detailX, detailZ, 192, 997, settings.seed()) * 5L
            + FixedMath.noise(detailX, detailZ, 512, 1009, settings.seed()) * 3L) * 2;
        int height;
        int region = 0;
        long coastWidth = settings.cubic() ? 16384L : 3200L;
        if (fineMargin > 0) {
            long upland = (settings.cubic() ? 40 : 20) * 65536L + Math.min((settings.cubic() ? 1100 : 400) * 65536L, fineMargin * 1024L / 3)
                + FixedMath.noise(x, z, 2048, 29, settings.seed()) * (settings.cubic() ? 96L : 64L)
                + mountain * (long) mountain * ((settings.cubic() ? 7800 : 1600) * 65536L) / 1000000 - rift * 65536L / (settings.cubic() ? 2 : 5);
            int foldX = x + FixedMath.noise(x, z, 8192, 157, settings.seed()) / 64;
            int ridges = 32768 - Math.abs(FixedMath.noise(foldX, z, settings.cubic() ? 4096 : 1024, 163, settings.seed()));
            long relief = ridges * (settings.cubic() ? 2400L : 640L) - (settings.cubic() ? 600 : 240) * 65536L + FixedMath.noise(x, z, 8192, 167, settings.seed()) * (settings.cubic() ? 512L : 256L)
                + FixedMath.noise(x, z, 128, 173, settings.seed()) * 32L;
            upland += relief * mountain * mountain / 1000000;
            long landHeight = Math.max(65536L, upland * Math.min(coastWidth, fineMargin) / coastWidth) + detail;
            if (settings.cubic()) { landHeight = Math.max(65536L, landHeight); }
            height = settings.seaLevel() + (int) Math.floorDiv(landHeight, 65536L);
        } else {
            int depth = calibratedDepth(severity);
            long oceanHeight = -Math.max(65536L, depth * Math.min(coastWidth, -(long) fineMargin) * 65536 / coastWidth) + detail;
            if (settings.cubic()) { oceanHeight = Math.min(-65536L, oceanHeight); }
            height = settings.seaLevel() + (int) Math.floorDiv(oceanHeight, 65536L);
            depth = Math.max(0, settings.seaLevel() - height);
            region = depth <= 50 ? 1 : depth <= 200 ? 2 : depth <= settings.ocean().depthBand(2, settings.cubic()) ? 3
                : depth <= settings.ocean().depthBand(3, settings.cubic()) ? 4 : 5;
            if (ridge > 700 && depth > 50) {
                region = 6;
            }
            if (cliff) {
                region = 9;
            }
        }
        int canyon = 0;
        int canyonStart = edgeStart + packed[8] * 6 + packed[9] * OceanFeatureBuilder.VOLCANO_STRIDE;
        if (fineMargin <= 0) {
            int cut = 0;
            for (int channel = 0; channel < packed[10]; channel++) {
                int offset = canyonStart + channel * OceanFeatureBuilder.CANYON_STRIDE;
                long dx = (long) packed[offset + 2] - packed[offset];
                long dz = (long) packed[offset + 3] - packed[offset + 1];
                long length = packed[offset + 4];
                long along = (((long) x - packed[offset]) * dx + ((long) z - packed[offset + 1]) * dz) / length;
                along = Math.max(0, Math.min(length, along));
                long rx = x - packed[offset] - dx * along / length;
                long rz = z - packed[offset + 1] - dz * along / length;
                int distance = (int) FixedMath.squareRoot(rx * rx + rz * rz);
                int influence = Math.max(0, 1000 - (int) Math.min(1000, distance * 1000L / packed[offset + 5]));
                int incision = packed[offset + 6] + (int) ((packed[offset + 7] - packed[offset + 6]) * along / length);
                int localCut = (int) (incision * (long) influence * influence / 1000000);
                if (localCut > cut) {
                    cut = localCut;
                    canyon = influence;
                }
            }
            height -= cut;
            if (cut > 30) {
                region = 8;
            }
        }
        int volcanicFeature = 0;
        int localWaterLevel = Integer.MIN_VALUE;
        int volcanoStart = edgeStart + packed[8] * 6;
        for (int volcano = 0; volcano < packed[9]; volcano++) {
            int offset = volcanoStart + volcano * OceanFeatureBuilder.VOLCANO_STRIDE;
            long dx = (long) x - packed[offset];
            long dz = (long) z - packed[offset + 1];
            int distance = (int) FixedMath.squareRoot(dx * dx + dz * dz);
            int radius = packed[offset + 2];
            if (distance >= radius) {
                continue;
            }
            int fraction = (int) ((radius - (long) distance) * 1000 / radius);
            int weight = fraction * fraction / 1000;
            int peak = settings.seaLevel() + packed[offset + 3];
            int candidate = settings.cubic()
                ? (int) Math.max(height, peak - (packed[17] + (long) packed[offset + 3]) * distance / radius)
                : height + (int) ((peak - (long) height) * weight / 1000);
            int calderaRadius = packed[offset + 5];
            if (calderaRadius > 0 && distance < calderaRadius) {
                int depression = Math.max(packed[offset + 6], (peak - height) / 3);
                candidate -= (int) (depression * (calderaRadius - (long) distance) / calderaRadius);
                localWaterLevel = Math.max(localWaterLevel, packed[offset + 8]);
            }
            if (candidate > height) {
                height = candidate;
                volcanic = Math.max(volcanic, fraction);
                if (weight > 100 || settings.cubic() && height >= settings.seaLevel()) {
                    volcanicFeature = calderaRadius > 0 && distance < calderaRadius ? 4 : packed[offset + 4];
                    region = height < settings.seaLevel() ? 7 : 0;
                }
            }
        }
        height = Math.max(Math.max(settings.minY() + 32, settings.seaLevel() - packed[17]),
            Math.min(settings.maximumTerrainY(), height));
        int depth = Math.max(0, settings.seaLevel() - height);
        if (depth == 0) {
            region = 0;
        }
        target[outputOffset] = height;
        target[outputOffset + 1] = fineMargin > 0 ? packed[nearestLobe + 4] : -1;
        target[outputOffset + 2] = (first - plateStart) / 5;
        target[outputOffset + 3] = boundaryDistance >= (settings.cubic() ? 32000 : 16000) ? 0 : boundary;
        target[outputOffset + 4] = boundaryDistance;
        target[outputOffset + 5] = mountain;
        target[outputOffset + 6] = volcanic;
        target[outputOffset + 7] = depth;
        target[outputOffset + 8] = region;
        target[outputOffset + 9] = volcanicFeature;
        target[outputOffset + 10] = margin;
        target[outputOffset + 11] = trench;
        target[outputOffset + 12] = ridge;
        target[outputOffset + 13] = canyon;
        target[outputOffset + 14] = height < localWaterLevel ? localWaterLevel
            : height < settings.seaLevel() ? settings.seaLevel() : Integer.MIN_VALUE;
        return severity;
    }

    private int calibratedDepth(int severity) {
        int previousScore = 0;
        int previousDepth = 0;
        for (int band = 0; band < 6; band++) {
            int limit = packed[11 + band];
            int depth = settings.ocean().depthBand(band, settings.cubic());
            if (severity <= limit) {
                return previousDepth + (int) ((severity - (long) previousScore) * (depth - previousDepth) / Math.max(1, limit - previousScore));
            }
            previousScore = limit;
            previousDepth = depth;
        }
        return packed[17];
    }

    private static String fingerprint(GenerationSettings settings, int[] packed) {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(bytes)) {
                output.writeInt(settings.cubic() ? CUBIC_ALGORITHM_VERSION : ALGORITHM_VERSION);
                if (settings.cubic()) { output.writeInt(CUBIC_RELIEF_REVISION); }
                output.writeInt(settings.width());
                output.writeInt(settings.length());
                output.writeInt(settings.tileCells());
                output.writeInt(settings.oceanPermille());
                output.writeInt(settings.continents());
                output.writeInt(settings.plates());
                for (int value : settings.ocean().packed()) {
                    output.writeInt(value);
                }
                for (int value : packed) {
                    output.writeInt(value);
                }
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Cannot identify geographic plan", exception);
        }
    }

}
