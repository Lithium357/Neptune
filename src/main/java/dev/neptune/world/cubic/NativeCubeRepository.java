package dev.neptune.world.cubic;

import dev.neptune.cubic.CubeFileStore;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeWorldDefinition;
import net.minecraft.world.chunk.PalettesFactory;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

/** Async native palette storage and ordered durable data edits; not yet a Minecraft world controller. */
public final class NativeCubeRepository implements AutoCloseable {
    public record BlockEdit(int x, int y, int z, BlockState state) {
        public BlockEdit {
            CubePosition.localIndex(x, y, z);
            java.util.Objects.requireNonNull(state);
            if (state.hasBlockEntity()) { throw new UnsupportedOperationException("Cube palette format does not carry block-entity contents"); }
        }
    }
    @FunctionalInterface public interface Generator {
        /** Pure immutable inputs and locally owned palettes only; no world calls or recursive cube acquisition. */
        NativeCubeSnapshot generate(CubePosition position) throws Exception;
    }
    private final CubeFileStore store;
    private final CubeWorldDefinition definition;
    private final PalettesFactory palettes;
    private final CubeResidency<NativeCubeSnapshot> residency;
    private final CubePaletteView view;
    private final AtomicLong diskLoads = new AtomicLong();
    private final AtomicLong generated = new AtomicLong();
    private final Object mutationGate = new Object();
    private long mutationEpoch;
    private int activeMutations;
    private boolean skyClosed;
    /** Optimistic read token: no certificate may publish across a persisted palette replacement. */
    record StableEpoch(long value) { }
    java.util.Optional<StableEpoch> stableEpoch() {
        synchronized (mutationGate) { return !skyClosed && activeMutations == 0 ? java.util.Optional.of(new StableEpoch(mutationEpoch)) : java.util.Optional.empty(); }
    }
    boolean current(StableEpoch epoch) {
        synchronized (mutationGate) { return !skyClosed && activeMutations == 0 && mutationEpoch == epoch.value(); }
    }
    private void write(CubePosition position, NativeCubeSnapshot snapshot) throws IOException {
        synchronized (mutationGate) { mutationEpoch = Math.incrementExact(mutationEpoch); activeMutations++; }
        try { store.write(position, snapshot.encode(palettes)); }
        finally { synchronized (mutationGate) { activeMutations--; mutationEpoch = Math.incrementExact(mutationEpoch); } }
    }
    /** Bounded background sky scan only; does not acquire residency or generate a missing record. */
    java.util.Optional<NativeCubeSnapshot> savedForSky(CubePosition position) throws IOException {
        var saved = store.read(position);
        if (saved.isEmpty()) { return java.util.Optional.empty(); }
        var snapshot = NativeCubeSnapshot.decode(saved.get(), palettes);
        if (!snapshot.position().equals(position)) { throw new IOException("Stored sky source cube identity mismatch"); }
        return java.util.Optional.of(snapshot);
    }

    public NativeCubeRepository(Path directory, CubeWorldDefinition definition, long diskBytes,
                                CubeResidency.Limits limits, PalettesFactory palettes, Generator generator) throws IOException {
        java.util.Objects.requireNonNull(palettes);
        java.util.Objects.requireNonNull(generator);
        this.definition = java.util.Objects.requireNonNull(definition);
        this.palettes = palettes;
        if (limits.maximumCubeBytes() < 1048576 || limits.workingPerLoad() < 32L * 1048576) {
            throw new IllegalArgumentException("Native cube decoding requires a 1MiB maximum cache charge and 32MiB working reservation");
        }
        store = new CubeFileStore(directory, definition, diskBytes, NativeCubeSnapshot.MAXIMUM_PAYLOAD_BYTES);
        try {
            residency = new CubeResidency<>(definition, limits, position -> {
                var saved = store.read(position);
                NativeCubeSnapshot snapshot;
                if (saved.isPresent()) {
                    snapshot = NativeCubeSnapshot.decode(saved.get(), palettes);
                    diskLoads.incrementAndGet();
                } else {
                    snapshot = java.util.Objects.requireNonNull(generator.generate(position), "Generated native cube");
                }
                if (!snapshot.position().equals(position)) { throw new IOException("Native payload cube identity differs from requested record"); }
                if (snapshot.estimatedResidentBytes() > limits.maximumCubeBytes()) { throw new IOException("Native palette exceeds maximum residency charge"); }
                if (saved.isEmpty()) {
                    write(position, snapshot);
                    generated.incrementAndGet();
                }
                return snapshot;
            }, NativeCubeSnapshot::estimatedResidentBytes);
            view = new CubePaletteView(definition, residency::peek);
        } catch (RuntimeException failure) { store.close(); throw failure; }
    }
    public CompletableFuture<CubeResidency.Lease<NativeCubeSnapshot>> acquire(CubePosition position) { return residency.acquire(position); }
    public CubeWorldDefinition definition() { return definition; }
    public java.util.Optional<NativeCubeSnapshot> resident(CubePosition position) { return residency.peek(position); }
    public CompletableFuture<NativeCubeSnapshot> setBlock(CubeResidency.Lease<NativeCubeSnapshot> lease, BlockPos position, BlockState state) {
        if (!definition.containsBlock(position.getX(), position.getY(), position.getZ())
            || !lease.position().equals(CubePosition.fromBlock(position.getX(), position.getY(), position.getZ()))) {
            throw new IllegalArgumentException("Block edit lies outside its leased cube/world");
        }
        return setBlocks(lease, List.of(new BlockEdit(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16),
            Math.floorMod(position.getZ(), 16), state)));
    }
    /** One atomic palette transaction. No block events, neighbors, lighting or scheduled ticks are implied. */
    public CompletableFuture<NativeCubeSnapshot> setBlocks(CubeResidency.Lease<NativeCubeSnapshot> lease, List<BlockEdit> changes) {
        var edits = List.copyOf(changes);
        if (edits.isEmpty() || edits.size() > CubePosition.VOLUME) { throw new IllegalArgumentException("Cube edit batch must contain1..4096 changes"); }
        var key = lease.position();
        for (var edit : edits) {
            if (!definition.containsBlock(key.minBlockX() + edit.x(), key.minBlockY() + edit.y(), key.minBlockZ() + edit.z())) {
                throw new IllegalArgumentException("Cube edge edit exceeds finite world bounds");
            }
        }
        return residency.update(lease, current -> {
            var section = current.copySection();
            for (var edit : edits) {
                if (section.getBlockState(edit.x(), edit.y(), edit.z()).hasBlockEntity()) {
                    throw new UnsupportedOperationException("Cube edit cannot discard unsupported block-entity contents");
                }
                section.setBlockState(edit.x(), edit.y(), edit.z(), edit.state());
            }
            return new NativeCubeSnapshot(current.position(), section);
        }, (position, replacement) -> {
            if (!replacement.position().equals(position)) { throw new IOException("Edited native cube identity mismatch"); }
            write(position, replacement);
        });
    }
    public boolean evict(CubePosition position) { return residency.evict(position); }
    public CubePaletteView view() { return view; }
    public CubeResidency.Metrics residencyMetrics() { return residency.metrics(); }
    public CubeFileStore.Metrics storageMetrics() { return store.metrics(); }
    public long diskLoads() { return diskLoads.get(); }
    public long generatedCubes() { return generated.get(); }
    @Override public void close() throws IOException {
        synchronized (mutationGate) { skyClosed = true; }
        // Keep the file lock if workers cannot stop: they may still be writing an atomic record.
        residency.close();
        store.close();
    }
}
