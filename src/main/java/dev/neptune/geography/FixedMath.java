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
        int gridX = Math.floorDiv(x, scale);
        int gridZ = Math.floorDiv(z, scale);
        int fractionX = fade(Math.floorMod(x, scale) * 1024L / scale);
        int fractionZ = fade(Math.floorMod(z, scale) * 1024L / scale);
        int north = lerp((hash(gridX, gridZ, salt, seed) >>> 16) - 32768,
            (hash(gridX + 1, gridZ, salt, seed) >>> 16) - 32768, fractionX);
        int south = lerp((hash(gridX, gridZ + 1, salt, seed) >>> 16) - 32768,
            (hash(gridX + 1, gridZ + 1, salt, seed) >>> 16) - 32768, fractionX);
        return lerp(north, south, fractionZ);
    }

    private static int fade(long value) {
        return (int) (value * value * (3072 - 2 * value) / 1048576);
    }

    private static int lerp(int first, int second, int fraction) {
        return first + (int) ((long) (second - first) * fraction / 1024);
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
