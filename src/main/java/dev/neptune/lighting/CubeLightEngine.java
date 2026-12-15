package dev.neptune.lighting;

import java.util.Arrays;
import java.util.Objects;

/** Deterministic bounded voxel light with explicit known exterior values and no packed world positions. */
public final class CubeLightEngine {
    @FunctionalInterface public interface Samples { int at(int x, int y, int z); }
    public enum Face {
        DOWN(0, -1, 0), UP(0, 1, 0), NORTH(0, 0, -1), SOUTH(0, 0, 1), WEST(-1, 0, 0), EAST(1, 0, 0);
        public final int dx, dy, dz;
        Face(int dx, int dy, int dz) { this.dx = dx; this.dy = dy; this.dz = dz; }
        public Face opposite() { return FACES[ordinal() ^ 1]; }
    }
    private static final Face[] FACES = Face.values();
    private static final Face[] POSITIVE = {Face.UP, Face.SOUTH, Face.EAST};
    public record Bounds(int x, int y, int z, int width, int height, int depth) {
        public Bounds {
            if (width < 1 || width > 128 || height < 1 || height > 128 || depth < 1 || depth > 128
                || (long) width * height * depth > 1048576) { throw new IllegalArgumentException("Light region exceeds bounded dimensions"); }
            Math.addExact(x, width - 1); Math.addExact(y, height - 1); Math.addExact(z, depth - 1);
        }
        public int cells() { return width * height * depth; }
        public int faceCells(Face face) {
            return switch (face) { case DOWN, UP -> width * depth; case NORTH, SOUTH -> width * height; case WEST, EAST -> depth * height; };
        }
        public int index(int localX, int localY, int localZ) {
            if (localX < 0 || localX >= width || localY < 0 || localY >= height || localZ < 0 || localZ >= depth) {
                throw new IllegalArgumentException("Light sample outside bounded region");
            }
            return (localY * depth + localZ) * width + localX;
        }
        private int faceIndex(Face face, int localX, int localY, int localZ) {
            return switch (face) { case DOWN, UP -> localZ * width + localX; case NORTH, SOUTH -> localY * width + localX; case WEST, EAST -> localY * depth + localZ; };
        }
    }
    /** Each face is the actual adjacent exterior voxel's light, not a default for unknown neighbors. */
    public static final class Boundary {
        private final Bounds bounds;
        private final byte[][] sky = new byte[6][], block = new byte[6][];
        public Boundary(Bounds bounds, byte[][] sky, byte[][] block) {
            this.bounds = Objects.requireNonNull(bounds);
            if (sky.length != 6 || block.length != 6) { throw new IllegalArgumentException("Six explicit light boundary faces are required"); }
            for (var face : FACES) {
                int f = face.ordinal(), count = bounds.faceCells(face);
                if (sky[f] == null || block[f] == null || sky[f].length != count || block[f].length != count) {
                    throw new IllegalArgumentException("Missing or malformed light boundary face");
                }
                validateLevels(sky[f]); validateLevels(block[f]); this.sky[f] = sky[f].clone(); this.block[f] = block[f].clone();
            }
        }
        public static Boundary dark(Bounds bounds) {
            var sky = new byte[6][]; var block = new byte[6][];
            for (var face : FACES) { sky[face.ordinal()] = new byte[bounds.faceCells(face)]; block[face.ordinal()] = new byte[bounds.faceCells(face)]; }
            return new Boundary(bounds, sky, block);
        }
        public static Boundary skyAbove(Bounds bounds) {
            var sky = new byte[6][]; var block = new byte[6][];
            for (var face : FACES) { sky[face.ordinal()] = new byte[bounds.faceCells(face)]; block[face.ordinal()] = new byte[bounds.faceCells(face)]; }
            Arrays.fill(sky[Face.UP.ordinal()], (byte) 15);
            return new Boundary(bounds, sky, block);
        }
        public Bounds bounds() { return bounds; }
        public int sky(Face face, int offset) { return sky[face.ordinal()][offset] & 15; }
        public int block(Face face, int offset) { return block[face.ordinal()][offset] & 15; }
        public static Boundary capture(Bounds bounds, Samples skySource, Samples blockSource) {
            Objects.requireNonNull(skySource); Objects.requireNonNull(blockSource);
            Math.subtractExact(bounds.x(), 1); Math.subtractExact(bounds.y(), 1); Math.subtractExact(bounds.z(), 1);
            Math.addExact(bounds.x(), bounds.width()); Math.addExact(bounds.y(), bounds.height()); Math.addExact(bounds.z(), bounds.depth());
            var sky = new byte[6][]; var block = new byte[6][];
            for (var face : FACES) {
                int f = face.ordinal(), count = bounds.faceCells(face); sky[f] = new byte[count]; block[f] = new byte[count];
                for (int at = 0; at < count; at++) {
                    int x, y, z;
                    switch (face) {
                        case DOWN, UP -> { x = at % bounds.width(); z = at / bounds.width(); y = face == Face.DOWN ? -1 : bounds.height(); }
                        case NORTH, SOUTH -> { x = at % bounds.width(); y = at / bounds.width(); z = face == Face.NORTH ? -1 : bounds.depth(); }
                        case WEST, EAST -> { z = at % bounds.depth(); y = at / bounds.depth(); x = face == Face.WEST ? -1 : bounds.width(); }
                        default -> throw new IllegalStateException("Unknown light face");
                    }
                    int s = skySource.at(bounds.x() + x, bounds.y() + y, bounds.z() + z), b = blockSource.at(bounds.x() + x, bounds.y() + y, bounds.z() + z);
                    if (s < 0 || s > 15 || b < 0 || b > 15) { throw new IllegalArgumentException("Unknown or invalid exterior light level"); }
                    sky[f][at] = (byte) s; block[f][at] = (byte) b;
                }
            }
            return new Boundary(bounds, sky, block);
        }
    }
    public static final class Input {
        private final Bounds bounds;
        private final byte[] opacity, emission, blocked;
        private final Boundary boundary;
        private final long sourceVersion;
        public Input(Bounds bounds, byte[] opacity, byte[] emission, byte[] blocked, Boundary boundary, long sourceVersion) {
            this.bounds = Objects.requireNonNull(bounds); this.boundary = Objects.requireNonNull(boundary);
            if (sourceVersion < 1) { throw new IllegalArgumentException("Light input requires an explicit positive source version"); }
            this.sourceVersion = sourceVersion;
            int count = bounds.cells();
            if (!bounds.equals(boundary.bounds) || opacity.length != count || emission.length != count || blocked.length != count) {
                throw new IllegalArgumentException("Light input shape differs from its bounds");
            }
            validateLevels(opacity); validateLevels(emission);
            for (byte value : blocked) { if ((value & 255) > 63) { throw new IllegalArgumentException("Invalid light face mask"); } }
            this.opacity = opacity.clone(); this.emission = emission.clone(); this.blocked = blocked.clone();
            for (int y = 0; y < bounds.height(); y++) {
                for (int z = 0; z < bounds.depth(); z++) {
                    for (int x = 0; x < bounds.width(); x++) {
                        int at = bounds.index(x, y, z);
                        for (var face : POSITIVE) {
                            int nx = x + face.dx, ny = y + face.dy, nz = z + face.dz;
                            if (nx >= bounds.width() || ny >= bounds.height() || nz >= bounds.depth()) { continue; }
                            int neighbor = bounds.index(nx, ny, nz);
                            if (closed(at, face) != closed(neighbor, face.opposite())) { throw new IllegalArgumentException("Asymmetric interior light edge"); }
                        }
                    }
                }
            }
        }
        private boolean closed(int cell, Face face) { return (blocked[cell] & (1 << face.ordinal())) != 0; }
        public Bounds bounds() { return bounds; }
        private Input(Input original, Boundary replacement) {
            if (!original.bounds.equals(replacement.bounds())) { throw new IllegalArgumentException("Replacement light boundary differs from optics"); }
            bounds = original.bounds; boundary = replacement; sourceVersion = original.sourceVersion;
            opacity = original.opacity; emission = original.emission; blocked = original.blocked;
        }
        Input withBoundary(Boundary replacement) { return new Input(this, Objects.requireNonNull(replacement)); }
        /** Logical conservative primitive-array charge including immutable input, output and bounded queue; not JVM RSS. */
        public long workingBytes() {
            return CubeLightEngine.workingBytes(bounds);
        }
    }
    public record Metrics(int cells, long updates, int peakQueue, long elapsedNanos, long workingBytes) { }
    public static final class Field {
        private final Bounds bounds;
        private final byte[] sky, block;
        private final Metrics metrics;
        private final long sourceVersion;
        private Field(Bounds bounds, byte[] sky, byte[] block, Metrics metrics, long sourceVersion) { this.bounds = bounds; this.sky = sky; this.block = block; this.metrics = metrics; this.sourceVersion = sourceVersion; }
        private int index(int x, int y, int z) {
            long lx = (long) x - bounds.x(), ly = (long) y - bounds.y(), lz = (long) z - bounds.z();
            if (lx < 0 || lx >= bounds.width() || ly < 0 || ly >= bounds.height() || lz < 0 || lz >= bounds.depth()) { throw new IllegalArgumentException("Missing independently addressed light sample"); }
            return bounds.index((int) lx, (int) ly, (int) lz);
        }
        public int sky(int x, int y, int z) { return sky[index(x, y, z)] & 15; }
        public int block(int x, int y, int z) { return block[index(x, y, z)] & 15; }
        public boolean visibleSky(int x, int y, int z) { return sky(x, y, z) == 15; }
        public Bounds bounds() { return bounds; }
        public Metrics metrics() { return metrics; }
        public long sourceVersion() { return sourceVersion; }
        public long residentBytes() { return 4096L + sky.length + block.length; }
        /** Owns only the requested samples; metrics retain the original full solver-domain measurements. */
        public Field crop(Bounds target) {
            CubeLightEnvelope.requireContained(bounds, target);
            var croppedSky = new byte[target.cells()]; var croppedBlock = new byte[target.cells()];
            for (int y = 0; y < target.height(); y++) { for (int z = 0; z < target.depth(); z++) { for (int x = 0; x < target.width(); x++) {
                int at = target.index(x, y, z), from = index(target.x() + x, target.y() + y, target.z() + z);
                croppedSky[at] = sky[from]; croppedBlock[at] = block[from];
            } } }
            return new Field(target, croppedSky, croppedBlock, metrics, sourceVersion);
        }
    }
    private CubeLightEngine() { }
    public static long workingBytes(Bounds bounds) {
        long faceCells = 0;
        for (var face : FACES) { faceCells += bounds.faceCells(face); }
        return 8192L + 10L * bounds.cells() + 2L * faceCells;
    }
    public static Field solve(Input input, long maximumWorkingBytes) {
        Objects.requireNonNull(input);
        if (input.workingBytes() > maximumWorkingBytes) { throw new IllegalArgumentException("Independent light working budget exceeded before solve allocation"); }
        long started = System.nanoTime(); var bounds = input.bounds;
        var sky = new byte[bounds.cells()]; var block = input.emission.clone();
        for (int z = 0; z < bounds.depth(); z++) {
            for (int x = 0; x < bounds.width(); x++) {
                boolean direct = input.boundary.sky[Face.UP.ordinal()][z * bounds.width() + x] == 15;
                for (int y = bounds.height() - 1; y >= 0; y--) {
                    int at = bounds.index(x, y, z);
                    if (input.opacity[at] != 0 || input.closed(at, Face.UP)) { direct = false; }
                    if (direct) { sky[at] = 15; }
                }
            }
        }
        for (int y = 0; y < bounds.height(); y++) {
            for (int z = 0; z < bounds.depth(); z++) {
                for (int x = 0; x < bounds.width(); x++) {
                    int at = bounds.index(x, y, z), loss = Math.max(1, input.opacity[at]);
                    for (var face : FACES) {
                        int nx = x + face.dx, ny = y + face.dy, nz = z + face.dz;
                        if (nx >= 0 && nx < bounds.width() && ny >= 0 && ny < bounds.height() && nz >= 0 && nz < bounds.depth() || input.closed(at, face)) { continue; }
                        int f = face.ordinal(), offset = bounds.faceIndex(face, x, y, z);
                        sky[at] = (byte) Math.max(sky[at], Math.max(0, input.boundary.sky[f][offset] - loss));
                        block[at] = (byte) Math.max(block[at], Math.max(0, input.boundary.block[f][offset] - loss));
                    }
                }
            }
        }
        var queue = new int[bounds.cells()]; var queued = new boolean[bounds.cells()];
        var skyStats = propagate(input, sky, queue, queued); var blockStats = propagate(input, block, queue, queued);
        return new Field(bounds, sky, block, new Metrics(bounds.cells(), skyStats[0] + blockStats[0],
            (int) Math.max(skyStats[1], blockStats[1]), System.nanoTime() - started, input.workingBytes()), input.sourceVersion);
    }
    private static long[] propagate(Input input, byte[] levels, int[] queue, boolean[] queued) {
        var bounds = input.bounds; int head = 0, tail = 0, count = 0, peak = 0; long updates = 0;
        for (int at = 0; at < levels.length; at++) {
            if (levels[at] > 1) { queue[tail] = at; tail = (tail + 1) % queue.length; queued[at] = true; count++; }
        }
        peak = count;
        while (count > 0) {
            int at = queue[head]; head = (head + 1) % queue.length; count--; queued[at] = false;
            int x = at % bounds.width(), yz = at / bounds.width(), z = yz % bounds.depth(), y = yz / bounds.depth();
            for (var face : FACES) {
                int nx = x + face.dx, ny = y + face.dy, nz = z + face.dz;
                if (nx < 0 || nx >= bounds.width() || ny < 0 || ny >= bounds.height() || nz < 0 || nz >= bounds.depth() || input.closed(at, face)) { continue; }
                int neighbor = bounds.index(nx, ny, nz), level = levels[at] - Math.max(1, input.opacity[neighbor]);
                if (level <= levels[neighbor]) { continue; }
                levels[neighbor] = (byte) level; updates++;
                if (level > 1 && !queued[neighbor]) { queue[tail] = neighbor; tail = (tail + 1) % queue.length; queued[neighbor] = true; count++; peak = Math.max(peak, count); }
            }
        }
        return new long[]{updates, peak};
    }
    private static void validateLevels(byte[] values) {
        for (byte value : values) { if (value < 0 || value > 15) { throw new IllegalArgumentException("Light levels/opacity must be0..15"); } }
    }
}
