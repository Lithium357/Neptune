package dev.neptune.geography;

final class SeedStream {
    private long state;

    SeedStream(long seed) {
        state = seed;
    }

    double unit() {
        state += 0x9e3779b97f4a7c15L;
        long value = state;
        value = (value ^ value >>> 30) * 0xbf58476d1ce4e5b9L;
        value = (value ^ value >>> 27) * 0x94d049bb133111ebL;
        value ^= value >>> 31;
        return (value >>> 11) * 0x1.0p-53;
    }
}
