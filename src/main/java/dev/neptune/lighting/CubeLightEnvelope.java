package dev.neptune.lighting;

import java.util.Objects;
import java.util.Optional;

/** Certifies an interior against every light boundary contained in explicit exterior intervals. */
public final class CubeLightEnvelope {
    public record Exterior(CubeLightEngine.Boundary minimum, CubeLightEngine.Boundary maximum) {
        public Exterior {
            Objects.requireNonNull(minimum); Objects.requireNonNull(maximum);
            if (!minimum.bounds().equals(maximum.bounds())) { throw new IllegalArgumentException("Light interval shapes differ"); }
            for (var face : CubeLightEngine.Face.values()) { for (int at = 0; at < minimum.bounds().faceCells(face); at++) {
                if (minimum.sky(face, at) > maximum.sky(face, at) || minimum.block(face, at) > maximum.block(face, at)) {
                    throw new IllegalArgumentException("Inverted exterior light interval");
                }
            } }
        }
        public static Exterior unknown(CubeLightEngine.Bounds bounds) {
            return new Exterior(CubeLightEngine.Boundary.dark(bounds), CubeLightEngine.Boundary.capture(bounds, (x, y, z) -> 15, (x, y, z) -> 15));
        }
        public static Exterior exact(CubeLightEngine.Boundary boundary) { return new Exterior(boundary, boundary); }
        public CubeLightEngine.Bounds bounds() { return minimum.bounds(); }
    }
    public record Result(Optional<CubeLightEngine.Field> field, int uncertainSkyCells, int uncertainBlockCells,
                         CubeLightEngine.Metrics lower, CubeLightEngine.Metrics upper, long elapsedNanos, long workingBytes) {
        public Result { Objects.requireNonNull(field); }
    }
    private CubeLightEnvelope() { }

    /** Conservative logical charge for immutable optics, both solves/fields, boundaries and cropped publication. */
    public static long workingBytes(CubeLightEngine.Bounds bounds) { return Math.addExact(32768, Math.multiplyExact(3, CubeLightEngine.workingBytes(bounds))); }

    public static Result solve(CubeLightEngine.Input optics, Exterior exterior, CubeLightEngine.Bounds interior, long maximumWorkingBytes) {
        Objects.requireNonNull(optics); Objects.requireNonNull(exterior); Objects.requireNonNull(interior);
        if (!optics.bounds().equals(exterior.bounds())) { throw new IllegalArgumentException("Light interval differs from captured optics"); }
        requireContained(optics.bounds(), interior);
        long bytes = workingBytes(optics.bounds());
        if (bytes > maximumWorkingBytes) { throw new IllegalArgumentException("Certified light solve exceeds working budget before allocation"); }
        long started = System.nanoTime();
        var lower = CubeLightEngine.solve(optics.withBoundary(exterior.minimum()), CubeLightEngine.workingBytes(optics.bounds()));
        var upper = exterior.minimum() == exterior.maximum() ? lower
            : CubeLightEngine.solve(optics.withBoundary(exterior.maximum()), CubeLightEngine.workingBytes(optics.bounds()));
        int sky = 0, block = 0;
        for (int y = 0; y < interior.height(); y++) { for (int z = 0; z < interior.depth(); z++) { for (int x = 0; x < interior.width(); x++) {
            int wx = interior.x() + x, wy = interior.y() + y, wz = interior.z() + z;
            int ls = lower.sky(wx, wy, wz), us = upper.sky(wx, wy, wz), lb = lower.block(wx, wy, wz), ub = upper.block(wx, wy, wz);
            if (ls > us || lb > ub) { throw new IllegalStateException("Light solver violated interval monotonicity"); }
            if (ls != us) { sky++; } if (lb != ub) { block++; }
        } } }
        var field = sky == 0 && block == 0 ? Optional.of(lower.crop(interior)) : Optional.<CubeLightEngine.Field>empty();
        return new Result(field, sky, block, lower.metrics(), upper.metrics(), System.nanoTime() - started, bytes);
    }
    public static void requireContained(CubeLightEngine.Bounds outer, CubeLightEngine.Bounds inner) {
        if (inner.x() < outer.x() || inner.y() < outer.y() || inner.z() < outer.z()
            || (long) inner.x() + inner.width() > (long) outer.x() + outer.width()
            || (long) inner.y() + inner.height() > (long) outer.y() + outer.height()
            || (long) inner.z() + inner.depth() > (long) outer.z() + outer.depth()) {
            throw new IllegalArgumentException("Certified interior lies outside captured optics");
        }
    }
}
