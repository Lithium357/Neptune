package dev.neptune.world.cubic;

import dev.neptune.cubic.CubeBootstrapSelection;
import dev.neptune.cubic.CubeInterestController;
import dev.neptune.cubic.CubeInterestWindow;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeReadinessWindow;
import net.minecraft.entity.EntityType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

/** Owner-pumped independent palette prefetch plus the existing, separately pinned native entity IO contract. */
public final class CubeSpawnPreparation implements AutoCloseable {
    public record Metrics(int requestedCubes, int preparedCubes, int entityColumns, int loadedEntityColumns,
        boolean ready, boolean closed, long initialTicketBypasses, long refreshTicketBypasses, long preservedEntityWaits) { }
    private final Thread owner = Thread.currentThread();
    private final CubeInterestController<NativeCubeSnapshot> controller;
    private final CubeEntityStoragePins.Lease entities;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final long deadline;
    private final int count;
    private int prepared, loadedEntities;
    private boolean closed;
    private long initialBypasses, refreshBypasses, entityWaits;

    public CubeSpawnPreparation(ServerWorld world, NativeCubeRepository repository, CubeBootstrapSelection selection, Vec3d position, long deadline) {
        if (!world.getServer().isOnThread() || !Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)) {
            throw new IllegalStateException("Configuration cube preparation requires its owner and finite saved coordinates");
        }
        var block = BlockPos.ofFloored(position);
        if (!selection.definition().containsBlock(block.getX(), block.getY(), block.getZ())) { throw new IllegalArgumentException("Saved position is outside its selected cube dataset"); }
        var settings = selection.physics();
        var positions = new LinkedHashSet<>(CubeInterestWindow.around(selection.definition(), CubePosition.fromBlock(block.getX(), block.getY(), block.getZ()),
            settings.horizontalDistance(), settings.verticalDistance(), settings.maximumTrackedCubes()));
        var dimensions = EntityType.PLAYER.getDimensions(); double half = dimensions.width() / 2.0;
        positions.addAll(CubeReadinessWindow.required(position.x - half, position.y, position.z - half, position.x + half,
            position.y + dimensions.height(), position.z + half, 0, 0, 0, 0.6, 512)
            .orElseThrow(() -> new IllegalArgumentException("Saved default-player support exceeds the bounded cube window"))
            .stream().filter(selection.definition()::contains).toList());
        if (positions.size() > settings.maximumTrackedCubes() || positions.size() > selection.roles().physicsCubes()) { throw new IllegalArgumentException("Saved support exceeds configuration residency capacity"); }
        this.deadline = deadline; count = positions.size();
        controller = new CubeInterestController<>(selection.definition(), settings.limits(selection.roles().physicsCubes(), selection.roles().physicsBytes()),
            key -> repository.acquire(key).thenApply(lease -> new CubeInterestController.Resource<NativeCubeSnapshot>() {
                @Override public NativeCubeSnapshot value() { return lease.value(); }
                @Override public void close() { lease.close(); }
            }), new CubeInterestController.Transport<>() {
                @Override public Optional<CompletableFuture<Void>> put(CubePosition key, NativeCubeSnapshot snapshot) { return Optional.of(CompletableFuture.completedFuture(null)); }
                @Override public Optional<CompletableFuture<Void>> forget(CubePosition key) { return Optional.of(CompletableFuture.completedFuture(null)); }
            }, NativeCubeSnapshot::estimatedResidentBytes);
        try {
            controller.request(List.copyOf(positions));
            entities = CubeEntityStoragePins.acquire(world, new ChunkPos(block), 3);
        } catch (RuntimeException | Error failure) { controller.abort(failure); throw failure; }
    }
    public CompletableFuture<Void> readiness() { checkOwner(); return ready.copy(); }
    public void poll() {
        checkOwner(); if (closed || ready.isCompletedExceptionally()) { return; }
        try {
            if (!ready.isDone() && System.nanoTime() >= deadline) { throw new IllegalStateException("Configuration cube/entity preparation timed out"); }
            controller.tick();
            if (controller.failure().isPresent()) { throw new java.util.concurrent.CompletionException(controller.failure().orElseThrow()); }
            entities.poll(); loadedEntities = entities.loaded(); prepared = controller.metrics().visibleDesiredCubes();
            if (prepared == count && entities.ready()) { ready.complete(null); }
        } catch (RuntimeException failure) {
            ready.completeExceptionally(failure);
            terminate(failure);
            throw failure;
        }
    }
    public void requireReady() {
        checkOwner(); poll();
        if (!ready.isDone()) { throw new IllegalStateException("Native player admission preceded prepared cube/entity ownership"); }
        ready.join();
        if (closed) { throw new IllegalStateException("Configuration preparation ownership was already released"); }
        if (!entities.ready()) { throw new IllegalStateException("Pinned native entity readiness changed before player admission"); }
    }
    public void bypassInitialTicket() { checkOwner(); initialBypasses++; }
    public void bypassRefreshTicket() { checkOwner(); refreshBypasses++; }
    public void preserveEntityWait() { requireReady(); entityWaits++; }
    public Metrics metrics() { checkOwner(); return new Metrics(count, prepared, entities.total(), loadedEntities,
        ready.isDone() && !ready.isCompletedExceptionally(), closed, initialBypasses, refreshBypasses, entityWaits); }
    @Override public void close() {
        checkOwner(); if (closed) { return; }
        var reason = new CancellationException("Configuration support ownership released");
        if (!ready.isDone()) { ready.completeExceptionally(reason); }
        terminate(reason);
    }
    private void terminate(Throwable reason) {
        if (closed) { return; }
        closed = true;
        try { controller.abort(reason); } finally { entities.close(); }
    }
    private void checkOwner() { if (Thread.currentThread() != owner) { throw new IllegalStateException("Configuration support belongs to its server owner"); } }
}
