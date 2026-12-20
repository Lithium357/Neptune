package dev.neptune.world.cubic;

import dev.neptune.cubic.CubeFileStore;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.cubic.CubeColumnRevisions;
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
    public enum PayloadPolicy {
        PALETTE_ONLY(NativeCubeSnapshot.FORMAT), BLOCK_ENTITIES_V1(NativeCubeSnapshot.BLOCK_ENTITY_FORMAT);
        final int format;
        PayloadPolicy(int format) { this.format = format; }
    }
    public record BlockEntityEdit(int x, int y, int z, BlockState state, NativeCubeBlockEntityData data) {
        public BlockEntityEdit {
            CubePosition.localIndex(x, y, z);
            java.util.Objects.requireNonNull(state);
            if (state.hasBlockEntity() != (data != null)) { throw new IllegalArgumentException("Block entity and palette state must be replaced together"); }
        }
    }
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
    private final CubeColumnRevisions skyRevisions;
    private final boolean immutableGeographicBase;
    private final PayloadPolicy payloadPolicy;
    private final java.util.concurrent.atomic.AtomicReference<MutationTicket> mutation = new java.util.concurrent.atomic.AtomicReference<>();
    private final Object mutationAdmission = new Object();
    public final class MutationTicket implements AutoCloseable {
        final java.util.UUID id;
        final BlockPos position;
        final BlockState before, after;
        final java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();
        volatile CompletableFuture<NativeCubeSnapshot> writing;
        private MutationTicket(java.util.UUID id, BlockPos position, BlockState before, BlockState after) {
            this.id = java.util.Objects.requireNonNull(id); this.position = position.toImmutable(); this.before = before; this.after = after;
        }
        @Override public void close() {
            synchronized (mutationAdmission) {
                if (claimed.get() && (writing == null || !writing.isDone())) { throw new IllegalStateException("Physical mutation is still owned"); }
                if (!mutation.compareAndSet(this, null)) { throw new IllegalStateException("Mutation ticket lost its owner"); }
            }
        }
    }
    public MutationTicket reserveMutation(java.util.UUID id, BlockPos position, BlockState before, BlockState after) {
        synchronized (mutationAdmission) {
            if (residency.metrics().pendingWrites() != 0) { throw new CubeResidency.CapacityException("Earlier palette writes must drain before inventory reservation"); }
            if (!definition.containsBlock(position.getX(), position.getY(), position.getZ()) || before.equals(after)) { throw new IllegalArgumentException("Invalid reserved mutation"); }
            var ticket = new MutationTicket(id, position, before, after);
            if (!mutation.compareAndSet(null, ticket)) { throw new CubeResidency.CapacityException("Another inventory edit owns mutation admission"); }
            return ticket;
        }
    }
    public void validateMutation(MutationTicket ticket, CubePosition position, List<BlockEdit> changes) {
        if (ticket == null && mutation.get() == null) { return; }
        if (ticket == null || mutation.get() != ticket || !position.equals(CubePosition.fromBlock(ticket.position.getX(), ticket.position.getY(), ticket.position.getZ()))
            || changes.size() != 1 || !changes.getFirst().state().equals(ticket.after)
            || changes.getFirst().x() != Math.floorMod(ticket.position.getX(), 16) || changes.getFirst().y() != Math.floorMod(ticket.position.getY(), 16)
            || changes.getFirst().z() != Math.floorMod(ticket.position.getZ(), 16)) { throw new CubeResidency.CapacityException("Mutation is fenced by a pending inventory edit"); }
    }
    java.util.Optional<CubeColumnRevisions.Token> stableEpoch(int x, int z) { return skyRevisions.stable(new CubeColumnRevisions.Column(x, z)); }
    boolean current(CubeColumnRevisions.Token epoch) { return skyRevisions.current(epoch); }
    boolean current(java.util.Collection<CubeColumnRevisions.Token> epochs) { return skyRevisions.current(epochs); }
    public CubeColumnRevisions.Metrics skyRevisionMetrics() { return skyRevisions.metrics(); }
    private void write(CubePosition position, NativeCubeSnapshot snapshot, boolean baseSave) throws IOException {
        if (baseSave && immutableGeographicBase) { store.write(position, snapshot.encode(palettes)); return; }
        try (var revision = skyRevisions.beginWrite(new CubeColumnRevisions.Column(position.x(), position.z()))) { store.write(position, snapshot.encode(palettes)); }
    }
    /** Bounded background sky scan only; does not acquire residency or generate a missing record. */
    java.util.Optional<NativeCubeSnapshot> savedForSky(CubePosition position) throws IOException {
        var saved = store.read(position);
        if (saved.isEmpty()) { return java.util.Optional.empty(); }
        var snapshot = NativeCubeSnapshot.decode(saved.get(), palettes);
        requirePayloadPolicy(snapshot);
        if (!snapshot.position().equals(position)) { throw new IOException("Stored sky source cube identity mismatch"); }
        return java.util.Optional.of(snapshot);
    }

    public NativeCubeRepository(Path directory, CubeWorldDefinition definition, long diskBytes,
                                CubeResidency.Limits limits, PalettesFactory palettes, Generator generator) throws IOException {
        this(directory, definition, diskBytes, limits, palettes, generator, Math.max(128, limits.pendingRequests()));
    }
    public NativeCubeRepository(Path directory, CubeWorldDefinition definition, long diskBytes,
                                CubeResidency.Limits limits, PalettesFactory palettes, Generator generator, int maximumSkyColumns) throws IOException {
        this(directory, definition, diskBytes, limits, palettes, generator, maximumSkyColumns, PayloadPolicy.PALETTE_ONLY);
    }
    public NativeCubeRepository(Path directory, CubeWorldDefinition definition, long diskBytes,
                                CubeResidency.Limits limits, PalettesFactory palettes, Generator generator, int maximumSkyColumns, PayloadPolicy payloadPolicy) throws IOException {
        java.util.Objects.requireNonNull(palettes);
        java.util.Objects.requireNonNull(generator);
        this.definition = java.util.Objects.requireNonNull(definition);
        this.palettes = palettes;
        this.payloadPolicy = java.util.Objects.requireNonNull(payloadPolicy);
        immutableGeographicBase = generator instanceof NativeGeographicCubeGenerator geographic && definition.equals(geographic.definition());
        skyRevisions = new CubeColumnRevisions(maximumSkyColumns, limits.workers() + 1);
        if (limits.maximumCubeBytes() < 1048576 || limits.workingPerLoad() < 32L * 1048576) {
            throw new IllegalArgumentException("Native cube decoding requires a 1MiB maximum cache charge and 32MiB working reservation");
        }
        store = new CubeFileStore(directory, definition, diskBytes, NativeCubeSnapshot.MAXIMUM_PAYLOAD_BYTES,
            payloadPolicy == PayloadPolicy.PALETTE_ONLY ? null : "native-block-entities-v1");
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
                requirePayloadPolicy(snapshot);
                if (snapshot.estimatedResidentBytes() > limits.maximumCubeBytes()) { throw new IOException("Native palette exceeds maximum residency charge"); }
                if (saved.isEmpty()) {
                    write(position, snapshot, true);
                    generated.incrementAndGet();
                }
                return snapshot;
            }, NativeCubeSnapshot::estimatedResidentBytes);
            view = new CubePaletteView(definition, residency::peek);
        } catch (RuntimeException failure) { store.close(); throw failure; }
    }
    public CompletableFuture<CubeResidency.Lease<NativeCubeSnapshot>> acquire(CubePosition position) { return residency.acquire(position); }
    public CubeWorldDefinition definition() { return definition; }
    public PayloadPolicy payloadPolicy() { return payloadPolicy; }
    /** Scheduling hint only; replaceBlockEntities still validates under mutation admission. */
    public boolean componentMutationAvailable() { return payloadPolicy == PayloadPolicy.BLOCK_ENTITIES_V1 && mutation.get() == null; }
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
        return setBlocks(lease, changes, null);
    }
    public CompletableFuture<NativeCubeSnapshot> setBlocks(CubeResidency.Lease<NativeCubeSnapshot> lease, List<BlockEdit> changes, MutationTicket ticket) {
        synchronized (mutationAdmission) {
            var edits = List.copyOf(changes);
            if (edits.isEmpty() || edits.size() > CubePosition.VOLUME) { throw new IllegalArgumentException("Cube edit batch must contain1..4096 changes"); }
            var key = lease.position();
            validateMutation(ticket, key, edits);
            for (var edit : edits) {
                if (!definition.containsBlock(key.minBlockX() + edit.x(), key.minBlockY() + edit.y(), key.minBlockZ() + edit.z())) {
                    throw new IllegalArgumentException("Cube edge edit exceeds finite world bounds");
                }
            }
            if (ticket != null && !ticket.claimed.compareAndSet(false, true)) { throw new CubeResidency.CapacityException("Reserved mutation was already admitted"); }
            CompletableFuture<NativeCubeSnapshot> result;
            try {
                result = residency.update(lease, current -> {
                    var section = current.copySection();
                    if (ticket != null && !section.getBlockState(edits.getFirst().x(), edits.getFirst().y(), edits.getFirst().z()).equals(ticket.before)) {
                        throw new IllegalStateException("Reserved mutation no longer has its expected old state");
                    }
                    for (var edit : edits) {
                        if (section.getBlockState(edit.x(), edit.y(), edit.z()).hasBlockEntity()) {
                            throw new UnsupportedOperationException("Cube edit cannot discard unsupported block-entity contents");
                        }
                        section.setBlockState(edit.x(), edit.y(), edit.z(), edit.state());
                    }
                    return current.withSection(section);
                }, (position, replacement) -> {
                    if (!replacement.position().equals(position)) { throw new IOException("Edited native cube identity mismatch"); }
                    write(position, replacement, false);
                });
            } catch (RuntimeException failure) {
                if (ticket != null) { ticket.writing = CompletableFuture.failedFuture(failure); }
                throw failure;
            }
            if (ticket != null) { ticket.writing = result; }
            return result;
        }
    }
    /** Explicit component-capable datasets only; the expected immutable version prevents stale inventory writes. */
    public CompletableFuture<NativeCubeSnapshot> replaceBlockEntities(CubeResidency.Lease<NativeCubeSnapshot> lease,
        NativeCubeSnapshot expected, List<BlockEntityEdit> changes) {
        synchronized (mutationAdmission) {
            if (payloadPolicy != PayloadPolicy.BLOCK_ENTITIES_V1) { throw new UnsupportedOperationException("This dataset retains its palette-only component policy"); }
            if (mutation.get() != null) { throw new CubeResidency.CapacityException("A player inventory mutation owns admission"); }
            java.util.Objects.requireNonNull(expected);
            var edits = List.copyOf(changes);
            if (!lease.position().equals(expected.position()) || edits.isEmpty() || edits.size() > CubePosition.VOLUME) {
                throw new IllegalArgumentException("Component edit requires its exact cube and 1..4096 changes");
            }
            var indices = new java.util.HashSet<Integer>();
            for (var edit : edits) {
                var pos = new BlockPos(lease.position().minBlockX() + edit.x(), lease.position().minBlockY() + edit.y(), lease.position().minBlockZ() + edit.z());
                if (!definition.containsBlock(pos.getX(), pos.getY(), pos.getZ()) || !indices.add(CubePosition.localIndex(edit.x(), edit.y(), edit.z()))
                    || edit.data() != null && !edit.data().position().equals(pos)) {
                    throw new IllegalArgumentException("Component edit exceeds finite bounds, repeats a position or has different native coordinates");
                }
            }
            return residency.update(lease, current -> {
                if (current != expected) { throw new java.util.ConcurrentModificationException("Component edit is based on a retired snapshot"); }
                var section = current.copySection();
                var components = new java.util.TreeMap<>(current.blockEntities());
                for (var edit : edits) {
                    int index = CubePosition.localIndex(edit.x(), edit.y(), edit.z());
                    section.setBlockState(edit.x(), edit.y(), edit.z(), edit.state());
                    if (edit.data() == null) { components.remove(index); }
                    else { components.put(index, edit.data()); }
                }
                return new NativeCubeSnapshot(current.position(), section, components);
            }, (position, replacement) -> {
                if (!replacement.position().equals(position)) { throw new IOException("Component cube identity mismatch"); }
                requirePayloadPolicy(replacement);
                write(position, replacement, false);
            });
        }
    }
    private void requirePayloadPolicy(NativeCubeSnapshot snapshot) throws IOException {
        if (snapshot.format() != payloadPolicy.format) {
            throw new IOException("Native cube component format differs from the explicitly selected dataset policy; conversion is not automatic");
        }
        for (var data : snapshot.blockEntities().values()) {
            var position = data.position();
            if (!definition.containsBlock(position.getX(), position.getY(), position.getZ())) {
                throw new IOException("Native block-entity component lies outside the finite world");
            }
        }
    }
    public boolean evict(CubePosition position) { return residency.evict(position); }
    public CubePaletteView view() { return view; }
    public CubeResidency.Metrics residencyMetrics() { return residency.metrics(); }
    public CubeFileStore.Metrics storageMetrics() { return store.metrics(); }
    public long diskLoads() { return diskLoads.get(); }
    public long generatedCubes() { return generated.get(); }
    @Override public void close() throws IOException {
        residency.requireCloseOwner();
        skyRevisions.close();
        // Keep the file lock if workers cannot stop: they may still be writing an atomic record.
        residency.close();
        store.close();
    }
}
