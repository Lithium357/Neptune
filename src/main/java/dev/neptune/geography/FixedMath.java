package dev.neptune.geography;

public final class FixedMath {
    private FixedMath() {
    }

    public static int hash(int x, int z, int salt, long seed) {
        int value = x * 0x9e3779b9 ^ z * 0x85ebca6b ^ (int) seed ^ (int) (seed >>> 32) * 0xc2b2ae35 ^ salt;
        value ^= value >>> 16;
        value *= 0x7feb352d;
        value ^= value >>> 15;
        value *= 0x846ca68b;
        return value ^ value >>> 16;
    }

    public static int noise(int x, int z, int scale, int salt, long seed) {
        return preciseNoise(x, z, scale, salt, seed);
    }

    public static int bilinear(int northWest, int northEast, int southWest, int southEast,
                               int fractionX, int fractionZ, int span) {
        long north = (long) northWest * (span - fractionX) + (long) northEast * fractionX;
        long south = (long) southWest * (span - fractionX) + (long) southEast * fractionX;
        return (int) ((north * (span - fractionZ) + south * fractionZ) / ((long) span * span));
    }

    public static int preciseNoise(int x, int z, int scale, int salt, long seed) {
        int gridX = Math.floorDiv(x, scale);
        int gridZ = Math.floorDiv(z, scale);
        int fractionX = preciseFade(Math.floorMod(x, scale) * 65536L / scale);
        int fractionZ = preciseFade(Math.floorMod(z, scale) * 65536L / scale);
        int north = preciseLerp((hash(gridX, gridZ, salt, seed) >>> 16) - 32768,
            (hash(gridX + 1, gridZ, salt, seed) >>> 16) - 32768, fractionX);
        int south = preciseLerp((hash(gridX, gridZ + 1, salt, seed) >>> 16) - 32768,
            (hash(gridX + 1, gridZ + 1, salt, seed) >>> 16) - 32768, fractionX);
        return preciseLerp(north, south, fractionZ);
    }

    private static int preciseFade(long value) {
        return (int) (value * value * (196608 - 2 * value) / 4294967296L);
    }

    private static int preciseLerp(int first, int second, int fraction) {
        return first + (int) ((second - (long) first) * fraction / 65536);
    }

    public static long squareRoot(long value) {
        long remainder = value;
        long result = 0;
        long bit = 1L << 62;
        while (bit > remainder) {
            bit >>>= 2;
        }
        while (bit != 0) {
            if (remainder >= result + bit) {
                remainder -= result + bit;
                result = (result >>> 1) + bit;
            } else {
                result >>>= 1;
            }
            bit >>>= 2;
        }
        return result;
    }
}
