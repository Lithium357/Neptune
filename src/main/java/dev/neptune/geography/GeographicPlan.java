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
    public static final int ALGORITHM_VERSION = 2;
    public static final int HEADER = 9;
    private final GenerationSettings settings;
    private final int[] packed;
    private final String fingerprint;

    private GeographicPlan(GenerationSettings settings, int[] packed) {
        this.settings = settings;
        this.packed = packed.clone();
        fingerprint = fingerprint(settings, packed);
    }

    public static GeographicPlan create(GenerationSettings settings) {
        int lobes = settings.continents() * 4;
        int[] packed = new int[HEADER + lobes * 5 + settings.plates() * 5];
        packed[0] = (int) settings.seed();
        packed[1] = (int) (settings.seed() >>> 32);
        packed[2] = settings.seaLevel();
        packed[3] = settings.minY();
        packed[4] = settings.maximumY();
        packed[6] = lobes;
        packed[7] = settings.plates();
        SeedStream random = new SeedStream(settings.seed());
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
        int calibrationWidth = Math.min(512, Math.max(32, settings.width() / 256));
        int calibrationLength = Math.min(512, Math.max(32, settings.length() / 256));
        int[] scores = new int[calibrationWidth * calibrationLength];
        for (int z = 0; z < calibrationLength; z++) {
            for (int x = 0; x < calibrationWidth; x++) {
                int worldX = (int) (-settings.width() / 2L + (2L * x + 1) * settings.width() / (2L * calibrationWidth));
                int worldZ = (int) (-settings.length() / 2L + (2L * z + 1) * settings.length() / (2L * calibrationLength));
                scores[z * calibrationWidth + x] = continentalScore(packed, worldX, worldZ);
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
            packed[offset + 4] = continentalScore(packed, packed[offset], packed[offset + 1]) < packed[5] ? 1 : 0;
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

    private static int continentalScore(int[] plan, int x, int z) {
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
        int nearestLobe = -1;
        int score = Integer.MAX_VALUE;
        for (int lobe = 0; lobe < packed[6]; lobe++) {
            int offset = HEADER + lobe * 5;
            long normalizedX = ((long) x - packed[offset]) * 1024 / packed[offset + 2];
            long normalizedZ = ((long) z - packed[offset + 1]) * 1024 / packed[offset + 3];
            int distance = (int) FixedMath.squareRoot(normalizedX * normalizedX + normalizedZ * normalizedZ);
            if (distance < score) {
                score = distance;
                nearestLobe = offset;
            }
        }
        score -= FixedMath.noise(x, z, 4096, 17, settings.seed()) / 256;
        int margin = packed[5] - score;
        int first = -1;
        long firstDistance = Long.MAX_VALUE;
        int plateStart = HEADER + packed[6] * 5;
        int warpedX = x + FixedMath.noise(x, z, 32768, 71, settings.seed()) / 16;
        int warpedZ = z + FixedMath.noise(x, z, 32768, 89, settings.seed()) / 16;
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
                mountain = Math.max(mountain, influence);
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
        }
        if (margin <= 0) {
            mountain = 0;
        }
        int height;
        if (margin > 0) {
            height = settings.seaLevel() + Math.max(1, 20 + Math.min(400, margin / 3)
                + FixedMath.noise(x, z, 2048, 29, settings.seed()) / 1024
                + (int) (mountain * (long) mountain * 1600 / 1000000) - rift / 5);
        } else {
            int depth = 200 + Math.min(600, -margin / 2) + FixedMath.noise(x, z, 8192, 53, settings.seed()) / 400;
            if (margin > -100) {
                depth = 10 + (-margin * depth / 100);
            }
            depth += trench * 900 / 1000;
            depth = Math.max(1, depth - ridge / 5);
            height = settings.seaLevel() - Math.max(1, depth);
        }
        target[outputOffset] = Math.max(settings.minY() + 32, Math.min(settings.maximumY() - 64, height));
        target[outputOffset + 1] = margin > 0 ? packed[nearestLobe + 4] : -1;
        target[outputOffset + 2] = (first - plateStart) / 5;
        target[outputOffset + 3] = boundaryDistance >= 16000 ? 0 : boundary;
        target[outputOffset + 4] = boundaryDistance;
        target[outputOffset + 5] = mountain;
        target[outputOffset + 6] = volcanic;
    }

    private static String fingerprint(GenerationSettings settings, int[] packed) {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(bytes)) {
                output.writeInt(ALGORITHM_VERSION);
                output.writeInt(settings.width());
                output.writeInt(settings.length());
                output.writeInt(settings.tileCells());
                output.writeInt(settings.oceanPermille());
                output.writeInt(settings.continents());
                output.writeInt(settings.plates());
                for (int value : packed) {
                    output.writeInt(value);
                }
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Cannot identify geographic plan", exception);
        }
    }

    private static final class SeedStream {
        private long state;

        private SeedStream(long seed) {
            state = seed;
        }

        private double unit() {
            state += 0x9e3779b97f4a7c15L;
            long value = state;
            value = (value ^ value >>> 30) * 0xbf58476d1ce4e5b9L;
            value = (value ^ value >>> 27) * 0x94d049bb133111ebL;
            value ^= value >>> 31;
            return (value >>> 11) * 0x1.0p-53;
        }
    }
}
