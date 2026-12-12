package dev.neptune.world.cubic;

import dev.neptune.cubic.CubeInterestController;
import dev.neptune.cubic.CubePosition;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Server physics leases have a lifetime independent of network/render interest. Owner must move actors before draining. */
public final class CubePhysicsRegion implements CubeWorldAuthority.Source {
    private final NativeCubeRepository repository;
    private final Set<CubePosition> pinned = ConcurrentHashMap.newKeySet();
    private final CubeInterestController<NativeCubeSnapshot> controller;
    public CubePhysicsRegion(NativeCubeRepository repository, CubeInterestController.Limits limits) {
        this.repository = repository;
        controller = new CubeInterestController<>(repository.definition(), limits, position -> repository.acquire(position).thenApply(lease -> new CubeInterestController.Resource<>() {
            @Override public NativeCubeSnapshot value() { return lease.value(); }
            @Override public void close() { lease.close(); }
        }), new CubeInterestController.Transport<>() {
            @Override public Optional<CompletableFuture<Void>> put(CubePosition position, NativeCubeSnapshot value) { pinned.add(position); return Optional.of(CompletableFuture.completedFuture(null)); }
            @Override public Optional<CompletableFuture<Void>> forget(CubePosition position) { pinned.remove(position); return Optional.of(CompletableFuture.completedFuture(null)); }
        }, NativeCubeSnapshot::estimatedResidentBytes);
    }
    public void move(CubePosition center, int horizontal, int vertical) { controller.move(center, horizontal, vertical); }
    public void tick() { controller.tick(); }
    public CubeInterestController.Metrics metrics() { return controller.metrics(); }
    @Override public Optional<NativeCubeSnapshot> get(CubePosition position) { return pinned.contains(position) ? repository.resident(position) : Optional.empty(); }
    public void drain() { controller.drain(); }
    public CompletableFuture<Void> drained() { return controller.drained(); }
    @Override public void close() { pinned.clear(); controller.close(); }
}
