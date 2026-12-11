package dev.neptune.world.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeInterestController;
import dev.neptune.cubic.CubePosition;
import dev.neptune.network.cubic.ServerCubeStreams;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.world.World;
import net.minecraft.world.chunk.PalettesFactory;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Repository-to-client interest ownership; activated explicitly by its world controller, not Normal worlds. */
public final class ServerCubeInterest implements AutoCloseable {
    private static final LinkedHashSet<ServerCubeInterest> active = new LinkedHashSet<>();
    private static boolean initialized;
    private final MinecraftServer server;
    private final ServerCubeStreams.Session session;
    private final CubeInterestController<NativeCubeSnapshot> controller;
    private final CubeInterestSettings settings;
    private final CompletableFuture<Void> closed = new CompletableFuture<>();
    private CompletableFuture<Void> ended;
    private Throwable closingFailure;
    private boolean closing, terminated;

    public static void initialize() {
        if (initialized) { throw new IllegalStateException("Cube interest lifecycle already initialized"); }
        initialized = true;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var interest : List.copyOf(active)) { if (interest.server == server) { interest.tick(); } }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (var interest : List.copyOf(active)) {
                if (interest.server == server) { interest.forceClose(new CancellationException("Cube interest server stopped"), false); }
            }
        });
    }

    public ServerCubeInterest(MinecraftServer server, ServerPlayerEntity player, NativeCubeRepository repository,
                              PalettesFactory palettes, CubeInterestSettings settings) {
        if (!initialized || !server.isOnThread()) { throw new IllegalStateException("Create cube interest on the initialized owning server"); }
        this.server = server; this.settings = java.util.Objects.requireNonNull(settings);
        session = ServerCubeStreams.open(server, player, World.OVERWORLD.getValue(), repository.definition());
        try {
            var capabilities = session.clientCapabilities();
            controller = new CubeInterestController<>(repository.definition(), settings.limits(capabilities.maximumResidentCubes(), capabilities.maximumResidentBytes()),
                position -> repository.acquire(position).thenApply(lease -> new CubeInterestController.Resource<NativeCubeSnapshot>() {
                    @Override public NativeCubeSnapshot value() { return lease.value(); }
                    @Override public void close() { lease.close(); }
                }), new CubeInterestController.Transport<>() {
                    @Override public Optional<CompletableFuture<Void>> put(CubePosition position, NativeCubeSnapshot value) {
                        if (!position.equals(value.position())) { throw new IllegalArgumentException("Interest value differs from requested cube"); }
                        return admitted(session.send(value, palettes));
                    }
                    @Override public Optional<CompletableFuture<Void>> forget(CubePosition position) { return admitted(session.forget(position)); }
                }, NativeCubeSnapshot::estimatedResidentBytes);
        } catch (RuntimeException failure) { session.abort(failure); throw failure; }
        active.add(this);
    }

    private static Optional<CompletableFuture<Void>> admitted(CompletableFuture<Void> result) {
        if (result.isCompletedExceptionally()) {
            try { result.join(); }
            catch (CompletionException failure) {
                if (failure.getCause() instanceof ServerCubeStreams.CapacityException) { return Optional.empty(); }
            }
        }
        return Optional.of(result);
    }
    /** The eventual cubic world controller supplies camera/player centers; this method never moves native players. */
    public void move(CubePosition center, int horizontalDistance, int verticalDistance) {
        requireThread();
        if (closing || terminated) { throw new IllegalStateException("Cube interest is closing"); }
        controller.move(center, horizontalDistance, verticalDistance);
    }
    public void moveToPlayer() {
        requireThread();
        var position = session.player().getBlockPos();
        move(CubePosition.fromBlock(position.getX(), position.getY(), position.getZ()), settings.horizontalDistance(), settings.verticalDistance());
    }
    public CubeInterestController.Metrics metrics() { requireThread(); return controller.metrics(); }
    public CompletableFuture<Void> closed() { return closed.copy(); }
    public void closeGracefully() {
        requireThread();
        if (!terminated) { closing = true; controller.drain(); }
    }
    private void tick() {
        requireThread();
        if (terminated) { return; }
        try {
            if (session.failure().isPresent()) {
                var reason = session.failure().orElseThrow();
                forceClose(reason, !(reason instanceof ServerCubeStreams.LifecycleException));
                return;
            }
            if (!session.opened().isDone()) { return; }
            session.opened().join();
            controller.tick();
            if (controller.failure().isPresent() && closingFailure == null) {
                closingFailure = controller.failure().orElseThrow(); closing = true;
                NeptuneMod.LOGGER.error("Independent cube interest failed; draining the client scene", closingFailure);
            }
            var metrics = controller.metrics();
            if (closing && (metrics.status() == CubeInterestController.Status.CLOSED || metrics.status() == CubeInterestController.Status.FAILED)
                && metrics.pendingLoads() == 0 && metrics.pendingTransfers() == 0) {
                if (ended == null) { admitted(session.end()).ifPresent(result -> ended = result); }
                if (ended != null && ended.isDone()) {
                    ended.join(); terminated = true; active.remove(this);
                    if (closingFailure == null) { closed.complete(null); }
                    else { closed.completeExceptionally(closingFailure); }
                }
            }
        } catch (RuntimeException | Error failure) {
            forceClose(failure, true);
            if (failure instanceof Error fatal) { throw fatal; }
        }
    }
    private void forceClose(Throwable reason, boolean disconnect) {
        requireThread();
        if (terminated) { return; }
        terminated = true; active.remove(this); controller.abort(reason); session.abort(reason); closed.completeExceptionally(reason);
        if (disconnect) {
            NeptuneMod.LOGGER.error("Independent cube connection stopped after an unrecoverable stream failure", reason);
            session.player().networkHandler.disconnect(Text.literal("Neptune could not continue the cube stream safely. See the game log."));
        }
    }
    @Override public void close() { forceClose(new CancellationException("Cube interest force-closed"), true); }
    private void requireThread() {
        if (!server.isOnThread()) { throw new IllegalStateException("Cube interest lifecycle belongs to the server thread"); }
    }
}
