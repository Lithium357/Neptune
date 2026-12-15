package dev.neptune.world.cubic;

import dev.neptune.lighting.CubeLightEngine;
import dev.neptune.lighting.CubeLightEnvelope;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.chunk.light.ChunkLightProvider;

import java.util.Objects;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Exact native optics: live World capture stays on its owner; frozen palette capture can run on a worker. */
public final class NativeCubeLightInput {
    private static final CubeLightEngine.Face[] FACES = CubeLightEngine.Face.values();
    private NativeCubeLightInput() { }
    /** Frozen palette ownership for worker capture. The caller must reserve workingBytes through completion. */
    public static final class Prepared {
        private final CubeWorldDefinition definition;
        private final CubeLightEngine.Bounds bounds;
        private final CubeLightEngine.Boundary boundary;
        private final Map<CubePosition, NativeCubeSnapshot> snapshots;
        private final long sourceVersion, workingBytes;
        private Prepared(CubeWorldDefinition definition, CubeLightEngine.Bounds bounds, CubeLightEngine.Boundary boundary,
            Map<CubePosition, NativeCubeSnapshot> snapshots, long sourceVersion, long workingBytes) {
            this.definition = definition; this.bounds = bounds; this.boundary = boundary; this.snapshots = snapshots;
            this.sourceVersion = sourceVersion; this.workingBytes = workingBytes;
        }
        public long workingBytes() { return workingBytes; }
        public int supportCubes() { return snapshots.size(); }
        /** No World, live lookup, IO or mutable section is retained or accessed here. */
        public Solved solve() {
            long started = System.nanoTime();
            var input = captureInput();
            long captured = System.nanoTime() - started;
            return new Solved(CubeLightEngine.solve(input, input.workingBytes()), captured, workingBytes, supportCubes());
        }
        private CubeLightEngine.Input captureInput() {
            var view = new CubePaletteView(definition, cube -> Optional.ofNullable(snapshots.get(cube)));
            return capture(view, bounds, boundary, sourceVersion, CubeLightEngine.workingBytes(bounds));
        }
    }
    public record Solved(CubeLightEngine.Field field, long captureNanos, long workingBytes, int supportCubes) { }
    public static final class PreparedCertified {
        private final Prepared frozen;
        private final CubeLightEnvelope.Exterior exterior;
        private final CubeLightEngine.Bounds interior;
        private PreparedCertified(Prepared frozen, CubeLightEnvelope.Exterior exterior, CubeLightEngine.Bounds interior) {
            this.frozen = frozen; this.exterior = exterior; this.interior = interior;
        }
        public long workingBytes() { return frozen.workingBytes(); }
        public int supportCubes() { return frozen.supportCubes(); }
        public SolvedCertified solve() {
            long started = System.nanoTime(); var input = frozen.captureInput(); long captured = System.nanoTime() - started;
            return new SolvedCertified(CubeLightEnvelope.solve(input, exterior, interior, CubeLightEnvelope.workingBytes(input.bounds())),
                captured, workingBytes(), supportCubes());
        }
    }
    public record SolvedCertified(CubeLightEnvelope.Result result, long captureNanos, long workingBytes, int supportCubes) { }

    public static PreparedCertified prepareCertified(CubeWorldDefinition definition, CubeLightEngine.Bounds bounds,
        CubeLightEngine.Bounds interior, Map<CubePosition, NativeCubeSnapshot> available, CubeLightEnvelope.Exterior exterior,
        long sourceVersion, long maximumWorkingBytes) {
        Objects.requireNonNull(exterior); CubeLightEnvelope.requireContained(bounds, interior);
        if (!bounds.equals(exterior.bounds())) { throw new IllegalArgumentException("Certified exterior differs from captured bounds"); }
        var frozen = prepare(definition, bounds, available, exterior.minimum(), sourceVersion, maximumWorkingBytes, CubeLightEnvelope.workingBytes(bounds));
        return new PreparedCertified(frozen, exterior, interior);
    }

    /** Owner copies only required resident palette references; expensive optics extraction is deferred to solve(). */
    public static Prepared prepare(CubeWorldDefinition definition, CubeLightEngine.Bounds bounds,
        Map<CubePosition, NativeCubeSnapshot> available, CubeLightEngine.Boundary boundary, long sourceVersion, long maximumWorkingBytes) {
        return prepare(definition, bounds, available, boundary, sourceVersion, maximumWorkingBytes, CubeLightEngine.workingBytes(bounds));
    }
    private static Prepared prepare(CubeWorldDefinition definition, CubeLightEngine.Bounds bounds,
        Map<CubePosition, NativeCubeSnapshot> available, CubeLightEngine.Boundary boundary, long sourceVersion, long maximumWorkingBytes, long numericBytes) {
        Objects.requireNonNull(definition); Objects.requireNonNull(bounds); Objects.requireNonNull(available); Objects.requireNonNull(boundary);
        if (sourceVersion < 1 || !bounds.equals(boundary.bounds())) { throw new IllegalArgumentException("Light source version/boundary mismatch"); }
        long bytes = Math.addExact(4096L, numericBytes);
        if (bytes > maximumWorkingBytes) { throw new IllegalArgumentException("Frozen cube light input exceeds working budget"); }
        var first = CubePosition.fromBlock(Math.subtractExact(bounds.x(), 1), Math.subtractExact(bounds.y(), 1), Math.subtractExact(bounds.z(), 1));
        var last = CubePosition.fromBlock(Math.addExact(bounds.x(), bounds.width()), Math.addExact(bounds.y(), bounds.height()), Math.addExact(bounds.z(), bounds.depth()));
        var frozen = new HashMap<CubePosition, NativeCubeSnapshot>();
        for (int y = first.y(); y <= last.y(); y++) {
            for (int z = first.z(); z <= last.z(); z++) {
                for (int x = first.x(); x <= last.x(); x++) {
                    var cube = new CubePosition(x, y, z);
                    if (!definition.contains(cube)) { continue; }
                    var snapshot = available.get(cube);
                    if (snapshot == null) { throw new CubePaletteView.CubeNotResidentException(cube); }
                    if (!snapshot.position().equals(cube)) { throw new IllegalArgumentException("Frozen light input cube identity mismatch"); }
                    bytes = Math.addExact(bytes, Math.addExact(128L, snapshot.estimatedResidentBytes()));
                    if (bytes > maximumWorkingBytes) { throw new IllegalArgumentException("Frozen cube light input exceeds working budget"); }
                    frozen.put(cube, snapshot);
                }
            }
        }
        return new Prepared(definition, bounds, boundary, Map.copyOf(frozen), sourceVersion, bytes);
    }

    public static CubeLightEngine.Input capture(BlockView blocks, CubeLightEngine.Bounds bounds,
        CubeLightEngine.Boundary boundary, long sourceVersion, long maximumWorkingBytes) {
        Objects.requireNonNull(blocks); Objects.requireNonNull(bounds); Objects.requireNonNull(boundary);
        if (CubeLightEngine.workingBytes(bounds) > maximumWorkingBytes) { throw new IllegalArgumentException("Native light capture exceeds working budget"); }
        Math.subtractExact(bounds.x(), 1); Math.subtractExact(bounds.y(), 1); Math.subtractExact(bounds.z(), 1);
        Math.addExact(bounds.x(), bounds.width()); Math.addExact(bounds.y(), bounds.height()); Math.addExact(bounds.z(), bounds.depth());
        var opacity = new byte[bounds.cells()]; var emission = new byte[bounds.cells()]; var blocked = new byte[bounds.cells()];
        var position = new BlockPos.Mutable(); var adjacent = new BlockPos.Mutable();
        for (int y = 0; y < bounds.height(); y++) {
            for (int z = 0; z < bounds.depth(); z++) {
                for (int x = 0; x < bounds.width(); x++) {
                    position.set(bounds.x() + x, bounds.y() + y, bounds.z() + z);
                    var state = blocks.getBlockState(position); int at = bounds.index(x, y, z);
                    opacity[at] = (byte) state.getOpacity(); emission[at] = (byte) state.getLuminance();
                    for (var face : FACES) {
                        var direction = switch (face) { case DOWN -> Direction.DOWN; case UP -> Direction.UP; case NORTH -> Direction.NORTH;
                            case SOUTH -> Direction.SOUTH; case WEST -> Direction.WEST; case EAST -> Direction.EAST; };
                        adjacent.set(position.getX() + face.dx, position.getY() + face.dy, position.getZ() + face.dz);
                        var neighbor = blocks.getBlockState(adjacent);
                        if (VoxelShapes.unionCoversFullCube(ChunkLightProvider.getOpaqueShape(state, direction),
                            ChunkLightProvider.getOpaqueShape(neighbor, direction.getOpposite()))) { blocked[at] |= (byte) (1 << face.ordinal()); }
                    }
                }
            }
        }
        return new CubeLightEngine.Input(bounds, opacity, emission, blocked, boundary, sourceVersion);
    }
}
