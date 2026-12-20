package dev.neptune.world.cubic;

import dev.neptune.config.CubeBlockEntitySettings;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Server-owned native instances over independently leased records, with one bounded asynchronous save. */
public final class NativeCubeBlockEntities implements CubeWorldAuthority.Source {
    public record Metrics(int cubes, int entities, long instanceBytes, long peakInstanceBytes, int dirtyEntities,
        boolean writing, long restores, long captures, long commits, long dirtyNotifications, long admissionDeferrals,
        long maximumRestoreNanos, long maximumCaptureNanos, boolean draining, boolean drained, String failure) { }
    private static final Comparator<CubePosition> ORDER = Comparator.comparingInt(CubePosition::x).thenComparingInt(CubePosition::y).thenComparingInt(CubePosition::z);
    private static final class Instance {
        final BlockEntity entity;
        long charge, changed, saved;
        Instance(BlockEntity entity, long charge) { this.entity = entity; this.charge = charge; }
        boolean dirty() { return changed != saved; }
    }
    private static final class Cube {
        final CubePosition position;
        final CompletableFuture<CubeResidency.Lease<NativeCubeSnapshot>> acquiring;
        CubeResidency.Lease<NativeCubeSnapshot> lease;
        NativeCubeSnapshot snapshot, baseVersion;
        final TreeMap<Integer, Instance> entities = new TreeMap<>();
        Iterator<NativeCubeBlockEntityData> restoring;
        long charge;
        int reservedEntities;
        boolean ready, retiring;
        Cube(CubePosition position, CompletableFuture<CubeResidency.Lease<NativeCubeSnapshot>> acquiring) { this.position = position; this.acquiring = acquiring; }
    }
    private record Captured(Instance instance, long version) { }
    private record Write(Cube cube, Map<Integer, Captured> versions, CompletableFuture<NativeCubeSnapshot> saving) { }
    private final ServerWorld world;
    private final Thread owner = Thread.currentThread();
    private final NativeCubeRepository repository;
    private final CubeWorldAuthority.Source base;
    private final CubeBlockEntitySettings limits;
    private final Consumer<BlockPos> comparatorInvalidation;
    private final TreeMap<CubePosition, Cube> cubes = new TreeMap<>(ORDER);
    private int entities;
    private long bytes, peakBytes, ticks, nextSave, restores, captures, commits, notifications;
    private long admissionDeferrals, maximumRestoreNanos, maximumCaptureNanos;
    private Write writing;
    private Throwable failure;
    private boolean draining, closed;

    public NativeCubeBlockEntities(ServerWorld world, NativeCubeRepository repository, CubeWorldAuthority.Source base,
        CubeBlockEntitySettings limits, Consumer<BlockPos> comparatorInvalidation) {
        if (!world.getServer().isOnThread() || repository.payloadPolicy() != NativeCubeRepository.PayloadPolicy.BLOCK_ENTITIES_V1) {
            throw new IllegalStateException("Native block entities require their server owner and explicit component dataset");
        }
        this.world = world; this.repository = repository; this.base = Objects.requireNonNull(base);
        this.limits = Objects.requireNonNull(limits); this.comparatorInvalidation = Objects.requireNonNull(comparatorInvalidation);
        nextSave = limits.saveTicks();
    }
    private void owner() { if (Thread.currentThread() != owner) { throw new IllegalStateException("Native block-entity instances belong to their server owner"); } }
    @Override public Set<CubePosition> positions() { owner(); return closed ? Set.of() : base.positions(); }
    @Override public Optional<NativeCubeSnapshot> get(CubePosition position) {
        owner();
        if (closed || failure != null || base.get(position).isEmpty()) { return Optional.empty(); }
        var cube = cubes.get(position);
        return cube == null || !cube.ready ? Optional.empty() : Optional.of(cube.snapshot);
    }
    @Override public BlockEntity blockEntity(BlockPos position) {
        owner();
        var key = CubePosition.fromBlock(position.getX(), position.getY(), position.getZ());
        get(key).orElseThrow(() -> new CubePaletteView.CubeNotResidentException(key));
        var instance = cubes.get(key).entities.get(index(position));
        return instance == null ? null : instance.entity;
    }
    @Override public boolean blockEntityDirty(BlockEntity entity) {
        owner();
        if (closed || entity.getWorld() != world) { return false; }
        var key = CubePosition.fromBlock(entity.getPos().getX(), entity.getPos().getY(), entity.getPos().getZ());
        var cube = cubes.get(key);
        var instance = cube == null ? null : cube.entities.get(index(entity.getPos()));
        if (instance == null || instance.entity != entity) { return false; }
        if (draining || failure != null || entity.isRemoved()) { throw new IllegalStateException("Native component owner is not admitting mutations", failure); }
        instance.changed = Math.incrementExact(instance.changed);
        try { comparatorInvalidation.accept(entity.getPos()); notifications++; }
        catch (RuntimeException problem) { failure = problem; throw problem; }
        return true;
    }
    @Override public void updated(NativeCubeSnapshot snapshot) { owner(); base.updated(snapshot); }

    @Override public void tick() {
        owner();
        if (closed) { return; }
        ticks++;
        try {
            base.tick();
            settleWrite();
            var desired = base.positions();
            if (desired.size() > limits.maximumCubes()) { throw new IOException("Applied cube demand exceeds the native component owner budget"); }
            for (var cube : List.copyOf(cubes.values())) {
                cube.retiring = draining || !desired.contains(cube.position) || base.get(cube.position).isEmpty();
                if (cube.lease == null && cube.acquiring.isDone()) {
                    try { cube.lease = cube.acquiring.join(); }
                    catch (RuntimeException problem) {
                        cubes.remove(cube.position);
                        if (!(problem.getCause() instanceof CubeResidency.CapacityException)) { throw problem; }
                        admissionDeferrals++;
                        continue;
                    }
                }
                if (cube.retiring && cube.lease != null && (writing == null || writing.cube() != cube) && !dirty(cube)) {
                    release(cube); cubes.remove(cube.position); continue;
                }
            }
            if (failure != null) { return; }
            if (writing == null && (ticks >= nextSave || draining || cubes.values().stream().anyMatch(cube -> cube.retiring && dirty(cube)))) {
                for (var cube : cubes.values()) {
                    if (cube.ready && dirty(cube)) { capture(cube); break; }
                }
                if (writing == null && cubes.values().stream().noneMatch(NativeCubeBlockEntities::dirty)) { nextSave = ticks + limits.saveTicks(); }
            }
            if (!draining) {
                int admissions = limits.restoreEntriesPerTick();
                for (var key : desired.stream().sorted(ORDER).toList()) {
                    if (cubes.size() >= limits.maximumCubes() || admissions == 0) { break; }
                    if (!cubes.containsKey(key) && base.get(key).isPresent()) { cubes.put(key, new Cube(key, repository.acquire(key))); admissions--; }
                }
            }
            int restoreBudget = limits.restoreEntriesPerTick();
            for (var cube : cubes.values()) {
                if (cube.lease == null || cube.retiring) { continue; }
                if (cube.ready && (writing == null || writing.cube() != cube)) { synchronize(cube); }
                if (cube.ready) { continue; }
                if (cube.snapshot != null && base.get(cube.position).orElseThrow() != cube.baseVersion) { clearInstances(cube); }
                if (cube.snapshot == null) { initialize(cube, base.get(cube.position).orElseThrow()); }
                while (restoreBudget > 0 && cube.restoring.hasNext()) {
                    var data = cube.restoring.next();
                    var state = state(cube.snapshot, data.position());
                    long started = System.nanoTime();
                    var entity = data.instantiate(state, world.getRegistryManager());
                    maximumRestoreNanos = Math.max(maximumRestoreNanos, System.nanoTime() - started);
                    entity.setWorld(world);
                    cube.entities.put(data.localIndex(), new Instance(entity, CubeBlockEntitySettings.entityBytes(data.encodedBytes())));
                    restores++; restoreBudget--;
                }
                if (!cube.restoring.hasNext()) { cube.ready = true; }
            }
        } catch (CubeResidency.CapacityException pressure) {
            admissionDeferrals++;
            // Admission pressure keeps leases/dirty generations; it does not become a successful save.
        } catch (Exception problem) { failure = problem; }
    }
    private void initialize(Cube cube, NativeCubeSnapshot snapshot) throws IOException {
        if (snapshot != cube.lease.value()) { throw new CubeResidency.CapacityException("Wait for the applied component version before restoration"); }
        if (snapshot.format() != NativeCubeSnapshot.BLOCK_ENTITY_FORMAT) { throw new IOException("Component owner received a palette-only snapshot"); }
        long charge = 0;
        for (var data : snapshot.blockEntities().values()) { charge = Math.addExact(charge, CubeBlockEntitySettings.entityBytes(data.encodedBytes())); }
        if (snapshot.blockEntities().size() > limits.maximumEntities() - entities || charge > limits.instanceBytes() - bytes) {
            throw new CubeResidency.CapacityException("Native block-entity instances exceed the admitted owner budget");
        }
        cube.snapshot = snapshot; cube.baseVersion = snapshot; cube.charge = charge; cube.reservedEntities = snapshot.blockEntities().size();
        entities += cube.reservedEntities; bytes += charge; peakBytes = Math.max(peakBytes, bytes);
        cube.restoring = snapshot.blockEntities().values().iterator();
    }
    private void synchronize(Cube cube) throws IOException {
        var applied = base.get(cube.position).orElseThrow();
        if (applied == cube.baseVersion) { return; }
        if (applied == cube.snapshot) { cube.baseVersion = applied; return; }
        boolean sameComponents = applied.blockEntities().equals(cube.snapshot.blockEntities());
        boolean sameStates = cube.entities.values().stream().allMatch(instance -> instance.entity.getCachedState().equals(state(applied, instance.entity.getPos())));
        if (sameComponents && sameStates) { cube.snapshot = applied; cube.baseVersion = applied; return; }
        if (dirty(cube)) { throw new IOException("Applied component replacement conflicts with unsaved native instances; refusing to discard them"); }
        clearInstances(cube);
        initialize(cube, applied);
    }
    private void capture(Cube cube) throws IOException {
        if (!repository.componentMutationAvailable() || cube.lease.value() != cube.snapshot) { admissionDeferrals++; return; }
        var edits = new ArrayList<NativeCubeRepository.BlockEntityEdit>();
        var versions = new TreeMap<Integer, Captured>();
        var charges = new HashMap<Integer, Long>(); long growth = 0;
        for (var entry : cube.entities.entrySet()) {
            var instance = entry.getValue();
            if (!instance.dirty()) { continue; }
            var position = instance.entity.getPos();
            if (!state(cube.snapshot, position).equals(instance.entity.getCachedState())) { throw new IOException("Native block state changed outside component ownership"); }
            long started = System.nanoTime();
            var data = NativeCubeBlockEntityData.capture(instance.entity, world.getRegistryManager());
            maximumCaptureNanos = Math.max(maximumCaptureNanos, System.nanoTime() - started);
            long charge = CubeBlockEntitySettings.entityBytes(data.encodedBytes());
            growth = Math.addExact(growth, charge - instance.charge); charges.put(entry.getKey(), charge);
            edits.add(new NativeCubeRepository.BlockEntityEdit(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16), instance.entity.getCachedState(), data));
            versions.put(entry.getKey(), new Captured(instance, instance.changed)); captures++;
            if (edits.size() >= limits.captureEntriesPerTick()) { break; }
        }
        if (growth > limits.instanceBytes() - bytes) { throw new CubeResidency.CapacityException("Updated native instances exceed owner memory admission"); }
        var future = repository.replaceBlockEntities(cube.lease, cube.snapshot, edits);
        for (var entry : charges.entrySet()) { cube.entities.get(entry.getKey()).charge = entry.getValue(); }
        cube.charge += growth; bytes += growth; peakBytes = Math.max(peakBytes, bytes);
        writing = new Write(cube, Map.copyOf(versions), future);
    }
    private void settleWrite() {
        if (writing == null || !writing.saving().isDone()) { return; }
        var completed = writing; writing = null;
        var snapshot = completed.saving().join();
        completed.cube().snapshot = snapshot;
        for (var captured : completed.versions().values()) { captured.instance().saved = captured.version(); }
        commits++;
    }
    private static boolean dirty(Cube cube) { return cube.entities.values().stream().anyMatch(Instance::dirty); }
    private static net.minecraft.block.BlockState state(NativeCubeSnapshot snapshot, BlockPos position) {
        return snapshot.blockState(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16));
    }
    private static int index(BlockPos position) { return CubePosition.localIndex(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16)); }
    private void clearInstances(Cube cube) {
        for (var instance : cube.entities.values()) { instance.entity.markRemoved(); instance.entity.setWorld(null); }
        cube.entities.clear(); entities -= cube.reservedEntities; bytes -= cube.charge;
        cube.reservedEntities = 0; cube.charge = 0; cube.snapshot = null; cube.ready = false; cube.restoring = null;
    }
    private void release(Cube cube) { clearInstances(cube); cube.lease.close(); }
    public void flush() { owner(); nextSave = ticks; }
    public void drain() { owner(); draining = true; flush(); }
    public void retry() {
        owner();
        if (writing != null) { throw new IllegalStateException("A physical component save is still owned"); }
        for (var cube : cubes.values()) { if (!cube.ready) { clearInstances(cube); } }
        failure = null; flush();
    }
    public Optional<Throwable> failure() { owner(); return Optional.ofNullable(failure); }
    public Metrics metrics() {
        owner(); int dirty = cubes.values().stream().mapToInt(cube -> (int) cube.entities.values().stream().filter(Instance::dirty).count()).sum();
        return new Metrics(cubes.size(), entities, bytes, peakBytes, dirty, writing != null, restores, captures, commits, notifications, admissionDeferrals,
            maximumRestoreNanos, maximumCaptureNanos, draining, draining && cubes.isEmpty(), failure == null ? "" : failure.toString());
    }
    @Override public void close() {
        owner();
        if (closed) { return; }
        drain(); tick();
        if (!cubes.isEmpty() || writing != null) { throw new IllegalStateException("Drain native block-entity IO/dirty state before closing its source", failure); }
        base.close(); closed = true;
    }
}
