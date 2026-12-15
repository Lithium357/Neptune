package dev.neptune.world.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeColumnRevisions;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.lighting.CubeLightEngine;
import dev.neptune.lighting.CubeLightEnvelope;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.chunk.light.ChunkLightProvider;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.List;
import java.util.HashMap;

/** Background, bounded vertical-ray proof over actual durable overrides and version-bound base terrain. */
public final class NativeCubeSkyColumns {
    public static final long WORKING_BYTES = 32L * 1048576;
    public record Metrics(int recordProbes, int decodedRecords, int generatedBaseCubes, long sampledVoxels, long elapsedNanos, long workingBytes) { }
    public static final class Certificate {
        private final NativeCubeSkyColumns owner;
        private final CubeColumnRevisions.Token epoch;
        private final int x, z;
        private final int[] blockers;
        private final Metrics metrics;
        private Certificate(NativeCubeSkyColumns owner, CubeColumnRevisions.Token epoch, int x, int z, int[] blockers, Metrics metrics) {
            this.owner = owner; this.epoch = epoch; this.x = x; this.z = z; this.blockers = blockers; this.metrics = metrics;
        }
        public int cubeX() { return x; }
        public int cubeZ() { return z; }
        public int highestBlockingY(int localX, int localZ) {
            if (localX < 0 || localX > 15 || localZ < 0 || localZ > 15) { throw new IllegalArgumentException("Sky ray outside certified footprint"); }
            return blockers[localZ * 16 + localX];
        }
        public Metrics metrics() { return metrics; }
        public long residentBytes() { return 4096L + 4L * blockers.length; }
    }
    private final NativeCubeRepository repository;
    private final NativeGeographicCubeGenerator base;
    public NativeCubeSkyColumns(NativeCubeRepository repository, NativeGeographicCubeGenerator base) {
        this.repository = Objects.requireNonNull(repository); this.base = Objects.requireNonNull(base);
        if (!repository.definition().equals(base.definition())) { throw new IllegalArgumentException("Sky source differs from durable world definition"); }
    }
    public boolean current(Certificate certificate) {
        return certificate != null && certificate.owner == this && repository.current(certificate.epoch);
    }
    public CubeWorldDefinition definition() { return repository.definition(); }
    public static final class BoundarySnapshot {
        private final NativeCubeSkyColumns owner;
        private final List<CubeColumnRevisions.Token> epochs;
        private final CubeLightEnvelope.Exterior exterior;
        private BoundarySnapshot(NativeCubeSkyColumns owner, List<CubeColumnRevisions.Token> epochs, CubeLightEnvelope.Exterior exterior) {
            this.owner = owner; this.epochs = epochs; this.exterior = exterior;
        }
        public CubeLightEnvelope.Exterior exterior() { return exterior; }
        public boolean current() { return owner.repository.current(epochs); }
    }
    /** Required horizontal rays must be simultaneously current; unrelated footprints may have independent revisions. */
    public Optional<BoundarySnapshot> capture(CubeLightEngine.Bounds bounds, List<Certificate> columns) {
        if (columns.isEmpty() || columns.size() > 100) { throw new IllegalArgumentException("Sky exterior requires1..100 certified footprints"); }
        var footprints = new HashMap<Long, Certificate>(); var epochs = new java.util.ArrayList<CubeColumnRevisions.Token>();
        for (var column : columns) {
            if (column.owner != this) { return Optional.empty(); }
            epochs.add(column.epoch);
            if (footprints.put(footprint(column.x, column.z), column) != null) { throw new IllegalArgumentException("Duplicate sky footprint"); }
        }
        if (!repository.current(epochs)) { return Optional.empty(); }
        CubeLightEngine.Samples directSky = (x, y, z) -> {
            if (!repository.definition().containsBlock(x, repository.definition().minimumY(), z)) { return 15; }
            var column = footprints.get(footprint(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
            if (column == null) { throw new IllegalArgumentException("Missing sky footprint for exterior sample"); }
            return y > column.highestBlockingY(Math.floorMod(x, 16), Math.floorMod(z, 16)) ? 15 : 0;
        };
        var minimum = CubeLightEngine.Boundary.capture(bounds, directSky, (x, y, z) -> 0);
        var maximum = CubeLightEngine.Boundary.capture(bounds, (x, y, z) -> directSky.at(x, y, z) == 15 ? 15 : 14, (x, y, z) -> 15);
        if (!repository.current(epochs)) { return Optional.empty(); }
        return Optional.of(new BoundarySnapshot(this, List.copyOf(epochs), new CubeLightEnvelope.Exterior(minimum, maximum)));
    }
    private static long footprint(int x, int z) { return (long) x << 32 | Integer.toUnsignedLong(z); }
    /** Caller owns a bounded background worker and this working reservation. Concurrent writes return no proof. */
    public Optional<Certificate> scan(int cubeX, int cubeZ, long maximumWorkingBytes) throws Exception {
        if (maximumWorkingBytes < WORKING_BYTES) { throw new IllegalArgumentException("Sky ray decoding requires its working reservation before scanning"); }
        var definition = repository.definition();
        int bottom = Math.floorDiv(definition.minimumY(), 16), top = Math.floorDiv(definition.maxYInclusive(), 16);
        if (!definition.contains(new CubePosition(cubeX, bottom, cubeZ))) { throw new IllegalArgumentException("Sky footprint outside finite dataset"); }
        var stable = repository.stableEpoch(cubeX, cubeZ); if (stable.isEmpty()) { return Optional.empty(); }
        long started = System.nanoTime(), sampled = 0; int probes = 0, records = 0, generated = 0, remaining = 256;
        int[] potential = base.highestPotentialBlocks(cubeX, cubeZ), blockers = new int[256];
        Arrays.fill(blockers, Integer.MIN_VALUE); var above = new BlockState[256]; Arrays.fill(above, Blocks.VOID_AIR.getDefaultState());
        for (int cy = top; cy >= bottom && remaining > 0; cy--) {
            if (!repository.current(stable.get())) { return Optional.empty(); }
            var position = new CubePosition(cubeX, cy, cubeZ); probes++;
            var saved = repository.savedForSky(position); NativeCubeSnapshot snapshot = saved.orElse(null);
            if (snapshot != null) { records++; }
            if (snapshot == null) {
                boolean material = false;
                for (int cell = 0; cell < 256; cell++) { if (blockers[cell] == Integer.MIN_VALUE && potential[cell] >= position.minBlockY()) { material = true; break; } }
                if (material) { snapshot = base.generate(position); generated++; }
            }
            for (int localY = 15; localY >= (snapshot == null ? 15 : 0); localY--) {
                for (int cell = 0; cell < 256; cell++) {
                    if (blockers[cell] != Integer.MIN_VALUE) { continue; }
                    int wx = position.minBlockX() + cell % 16, wz = position.minBlockZ() + cell / 16;
                    if (!definition.containsBlock(wx, definition.minimumY(), wz)) { blockers[cell] = definition.minimumY() - 1; remaining--; continue; }
                    var state = snapshot == null ? Blocks.AIR.getDefaultState() : snapshot.blockState(cell % 16, localY, cell / 16); sampled++;
                    if (state.getOpacity() != 0 || VoxelShapes.unionCoversFullCube(ChunkLightProvider.getOpaqueShape(state, Direction.UP),
                        ChunkLightProvider.getOpaqueShape(above[cell], Direction.DOWN))) {
                        blockers[cell] = position.minBlockY() + localY; remaining--;
                    }
                    above[cell] = snapshot == null ? Blocks.AIR.getDefaultState() : state;
                }
            }
        }
        for (int cell = 0; cell < 256; cell++) { if (blockers[cell] == Integer.MIN_VALUE) { blockers[cell] = definition.minimumY() - 1; } }
        if (!repository.current(stable.get())) { return Optional.empty(); }
        return Optional.of(new Certificate(this, stable.get(), cubeX, cubeZ, blockers,
            new Metrics(probes, records, generated, sampled, System.nanoTime() - started, WORKING_BYTES)));
    }
}
