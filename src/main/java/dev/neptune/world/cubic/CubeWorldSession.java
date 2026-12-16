package dev.neptune.world.cubic;

import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeActorTransition;
import dev.neptune.cubic.CubeInterestWindow;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeReadinessWindow;
import dev.neptune.cubic.CubeRoleBudgets;
import dev.neptune.mixin.CubeTeleportStateAccess;
import dev.neptune.network.cubic.CubeStreamPayload.ActorControl.Action;
import dev.neptune.network.cubic.ServerCubeStreams;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.chunk.PalettesFactory;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;

/** Explicit runtime coordinator. Saved/configuration-stage activation is a separate integration gate. */
public final class CubeWorldSession implements AutoCloseable {
    public record Target(double x, double y, double z, float yaw, float pitch) {
        public Target {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw) || !Float.isFinite(pitch)) { throw new IllegalArgumentException("Nonfinite actor target"); }
        }
    }
    private static final Set<CubeWorldSession> active = new LinkedHashSet<>();
    private static final AtomicLong tokens = new AtomicLong();
    private final MinecraftServer server;
    private final NativeCubeRepository repository;
    private final CubeInterestSettings physicsSettings;
    private final ServerCubeInterest interest;
    private final long timeout;
    private final int physicsCapacity;
    private CubeWorldAuthority authority;
    private CubeActorTransition transition;
    private CubeActorHolds.Hold hold;
    private Target target;
    private List<CubePosition> required;
    private CompletableFuture<Void> control;
    private CompletableFuture<Target> completion;
    private ServerPlayerEntity transitioningPlayer;
    private int requestedTeleport;
    private int initialTeleport;
    private boolean stopped, closing;
    private Vec3d bootstrapVelocity;
    private ServerPlayerEntity replacement;
    private long replacementToken, replacementDeadline;
    private boolean replacementReady;
    private CompletableFuture<Target> respawn = CompletableFuture.failedFuture(new IllegalStateException("No cubic respawn requested"));
    private net.minecraft.server.network.ServerPlayNetworkHandler deferredHandler;
    private net.minecraft.network.packet.c2s.play.ClientStatusC2SPacket deferredPacket;
    private ServerPlayerEntity deferredActor;
    private long deferredDeadline, deferredRequests;
    private final CompletableFuture<Void> closed = new CompletableFuture<>();

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> { for (var session : List.copyOf(active)) { if (session.server == server) { session.tick(); } } });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> { for (var session : List.copyOf(active)) { if (session.server == server) { session.stop(new IllegalStateException("World session server stopped"), false); } } });
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            for (var session : List.copyOf(active)) {
                if (session.server == server && session.interest.player().getUuid().equals(handler.player.getUuid())) { session.stop(new IllegalStateException("World session actor disconnected"), false); }
            }
        });
        net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> {
            for (var session : List.copyOf(active)) {
                if (session.server == destination.getServer() && session.interest.player().getUuid().equals(player.getUuid())) {
                    session.stop(new ServerCubeStreams.LifecycleException("Actor left the cubic Overworld"), false);
                    CubeActorHolds.clearServerActor(session.server, player.getUuid());
                }
            }
        });
        net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.COPY_FROM.register((oldPlayer, newPlayer, alive) -> {
            for (var session : List.copyOf(active)) {
                if (session.server == newPlayer.getEntityWorld().getServer() && session.interest.player().getUuid().equals(newPlayer.getUuid())) {
                    session.beforeReplacement(oldPlayer, newPlayer);
                }
            }
        });
        net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            for (var session : List.copyOf(active)) {
                if (session.server == newPlayer.getEntityWorld().getServer() && session.interest.player().getUuid().equals(newPlayer.getUuid())) {
                    if (session.replacement == newPlayer) { session.replacementReady = true; CubeSavedBootstrap.replaced(oldPlayer, newPlayer, session); }
                    else if (!newPlayer.getEntityWorld().getRegistryKey().equals(World.OVERWORLD)) {
                        CubeSavedBootstrap.replaced(oldPlayer, newPlayer, null);
                        session.stop(new ServerCubeStreams.LifecycleException("Cubic actor respawned in a native dimension"), false);
                        CubeActorHolds.clearServerActor(session.server, oldPlayer.getUuid());
                    }
                }
            }
        });
    }
    public CubeWorldSession(MinecraftServer server, ServerPlayerEntity player, NativeCubeRepository repository,
        PalettesFactory palettes, CubeInterestSettings visual, CubeInterestSettings physics, CubeRoleBudgets budgets, long timeoutNanos) {
        this(server, player, repository, palettes, visual, physics, budgets, timeoutNanos, null);
    }
    public CubeWorldSession(MinecraftServer server, ServerPlayerEntity player, NativeCubeRepository repository,
        PalettesFactory palettes, CubeInterestSettings visual, CubeInterestSettings physics, CubeRoleBudgets budgets, long timeoutNanos,
        ServerCubeInterest.Sky sky) {
        if (!server.isOnThread() || !player.getEntityWorld().getRegistryKey().equals(World.OVERWORLD) || timeoutNanos < 1000000000L
            || active.stream().anyMatch(session -> session.server == server) || CubeWorldAuthority.of(player.getEntityWorld()) != null) {
            throw new IllegalStateException("Create one explicit actor coordinator on its unbound Overworld owner");
        }
        this.server = server; this.repository = repository; this.physicsSettings = physics; timeout = timeoutNanos;
        physicsCapacity = budgets.physicsCubes();
        interest = new ServerCubeInterest(server, player, repository, palettes, visual, physics, budgets, sky);
        active.add(this);
    }
    public CompletableFuture<Target> teleport(Target destination) {
        if (replacement != null) { throw new IllegalStateException("A native replacement is pending"); }
        return prepare(destination, 0, 0, null, 0);
    }
    public CompletableFuture<Target> prepareBootstrap(Target destination, long bootstrapToken, Vec3d velocity) {
        if (bootstrapToken < 1 || velocity == null || !Double.isFinite(velocity.x) || !Double.isFinite(velocity.y) || !Double.isFinite(velocity.z)) { throw new IllegalArgumentException("Invalid saved actor motion/identity"); }
        return prepare(destination, bootstrapToken, bootstrapToken, velocity, 0);
    }
    private CompletableFuture<Target> prepare(Target destination, long previousSession, long previousToken, Vec3d velocity, long reservedToken) {
        requireOwner();
        if (interest.editing()) { throw new IllegalStateException("Wait for the admitted edit before actor transition"); }
        if (stopped || closing || transition != null && transition.phase() != CubeActorTransition.Phase.LIVE) { throw new IllegalStateException("Another actor transition is pending"); }
        var player = interest.player();
        if (previousSession == 0 ? CubeActorHolds.held(player) : !CubeActorHolds.matches(player, previousSession, previousToken)) { throw new IllegalStateException("Actor hold differs from this transition admission"); }
        if (player.hasVehicle() || player.isSleeping() || !player.getEntityWorld().getRegistryKey().equals(World.OVERWORLD)) { throw new IllegalStateException("Current runtime handoff requires an awake unmounted Overworld actor"); }
        var block = net.minecraft.util.math.BlockPos.ofFloored(destination.x(), destination.y(), destination.z());
        if (!repository.definition().containsBlock(block.getX(), block.getY(), block.getZ())) { throw new IllegalArgumentException("Actor target is outside the dataset"); }
        var box = player.getBoundingBox().offset(destination.x() - player.getX(), destination.y() - player.getY(), destination.z() - player.getZ());
        var support = support(box, player.getStepHeight());
        var center = CubePosition.fromBlock(block.getX(), block.getY(), block.getZ());
        var demand = new LinkedHashSet<>(CubeInterestWindow.around(repository.definition(), center, physicsSettings.horizontalDistance(), physicsSettings.verticalDistance(), physicsSettings.maximumTrackedCubes()));
        demand.addAll(support);
        if (authority != null && authority.touches(player.getBoundingBox(), Vec3d.ZERO)) { demand.addAll(support(player.getBoundingBox(), player.getStepHeight())); }
        if (demand.size() > Math.min(physicsSettings.maximumTrackedCubes(), physicsCapacity)) { throw new IllegalArgumentException("Target plus current support exceed the physics transition budget"); }
        var admitted = interest.validatePhysicsDemand(List.copyOf(demand));
        long token = reservedToken == 0 ? tokens.incrementAndGet() : reservedToken;
        transition = new CubeActorTransition(interest.sessionId(), token, player.getUuid(), System.nanoTime(), timeout);
        transitioningPlayer = player; target = destination; required = support; completion = new CompletableFuture<>(); control = null;
        initialTeleport = ((CubeTeleportStateAccess) player.networkHandler).neptune$teleportId();
        bootstrapVelocity = velocity;
        hold = previousSession == 0 ? CubeActorHolds.begin(player, interest.sessionId(), token)
            : CubeActorHolds.adopt(player, previousSession, previousToken, interest.sessionId(), token);
        interest.followPlayer(false); interest.requestVisual(List.of()); interest.requestPhysics(admitted);
        return completion.copy();
    }
    private void beforeReplacement(ServerPlayerEntity oldPlayer, ServerPlayerEntity newPlayer) {
        requireOwner();
        interest.followPlayer(false);
        if (oldPlayer.getEntityWorld() != newPlayer.getEntityWorld() || !newPlayer.getEntityWorld().getRegistryKey().equals(World.OVERWORLD)) { return; }
        if (closing || !net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(oldPlayer, dev.neptune.network.cubic.CubeRespawnPayload.ID)) {
            stop(new IllegalStateException("Cubic replacement fence is unavailable"), true); return;
        }
        var reason = new java.util.concurrent.CancellationException("Native player replacement superseded actor preparation");
        if (transition != null) { transition.cancel(reason.getMessage()); }
        if (completion != null && !completion.isDone()) { completion.completeExceptionally(reason); }
        if (!respawn.isDone()) { respawn.completeExceptionally(reason); }
        replacementToken = tokens.incrementAndGet(); replacementDeadline = Math.addExact(System.nanoTime(), timeout);
        replacement = newPlayer; replacementReady = false; respawn = new CompletableFuture<>(); transition = null; control = null;
        hold = CubeActorHolds.replaceSameWorldActor(oldPlayer, newPlayer, interest.sessionId(), replacementToken);
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(oldPlayer,
            new dev.neptune.network.cubic.CubeRespawnPayload(interest.sessionId(), replacementToken, newPlayer.getUuid()));
    }
    public static boolean deferRespawn(net.minecraft.server.network.ServerPlayNetworkHandler handler, net.minecraft.network.packet.c2s.play.ClientStatusC2SPacket packet) {
        var server = handler.player.getEntityWorld().getServer();
        for (var scene : List.copyOf(active)) {
            if (scene.server != server || scene.interest.player() != handler.player) { continue; }
            scene.requireOwner();
            if (scene.closing) { return false; }
            var opened = scene.interest.opened();
            if (opened.isCompletedExceptionally()) {
                try { opened.join(); } catch (RuntimeException failure) { scene.stop(failure, true); }
                return true;
            }
            if (opened.isDone()) { return false; }
            if (scene.deferredPacket == null) {
                scene.deferredHandler = handler; scene.deferredActor = handler.player; scene.deferredPacket = packet;
                scene.deferredDeadline = Math.addExact(System.nanoTime(), scene.timeout); scene.deferredRequests++;
            }
            return true;
        }
        return false;
    }
    private List<CubePosition> support(Box box, double step) {
        return CubeReadinessWindow.required(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, 0, 0, 0, step, 512)
            .orElseThrow(() -> new IllegalArgumentException("Actor support exceeds bounded coordinates/count")).stream().filter(repository.definition()::contains).toList();
    }
    private void tick() {
        requireOwner();
        if (stopped) { return; }
        try {
            if (deferredPacket != null) {
                if (deferredHandler.player != deferredActor || interest.player() != deferredActor) { deferredPacket = null; deferredHandler = null; deferredActor = null; }
                else {
                    if (System.nanoTime() >= deferredDeadline) { throw new IllegalStateException("Respawn scene admission timed out"); }
                    if (!interest.opened().isDone()) { return; }
                    interest.opened().join();
                    var handler = deferredHandler; var packet = deferredPacket;
                    deferredPacket = null; deferredHandler = null; deferredActor = null; handler.onClientStatus(packet);
                    if (stopped) { return; }
                }
            }
            if (replacement != null) {
                if (System.nanoTime() >= replacementDeadline) { throw new IllegalStateException("Native replacement preparation timed out"); }
                if (!replacementReady || replacement.networkHandler.player != replacement) { return; }
                var player = replacement;
                var prepared = prepare(new Target(player.getX(), player.getY(), player.getZ(), player.getYaw(), player.getPitch()),
                    interest.sessionId(), replacementToken, player.getVelocity(), replacementToken);
                var delivered = respawn;
                prepared.whenComplete((position, failure) -> { if (failure == null) { delivered.complete(position); } else { delivered.completeExceptionally(failure); } });
                replacement = null;
            }
            if (transition == null) {
                if (closing && interest.closed().isDone()) { interest.closed().join(); stopped = true; active.remove(this); closed.complete(null); }
                return;
            }
            if (closing) {
                if (control(Action.DETACH)) {
                    if (authority != null) { authority.close(); authority = null; }
                    interest.closeGracefully();
                    if (interest.closed().isDone()) { interest.closed().join(); stopped = true; active.remove(this); closed.complete(null); }
                }
                return;
            }
            if (interest.closed().isDone()) { interest.closed().join(); throw new IllegalStateException("Terrain interest closed during actor session"); }
            if (transition.phase() == CubeActorTransition.Phase.LIVE) { return; }
            if (interest.player() != transitioningPlayer || !interest.player().getEntityWorld().getRegistryKey().equals(World.OVERWORLD)) { throw new IllegalStateException("Pending actor was replaced or changed world"); }
            if (transition.checkTimeout(System.nanoTime())) { throw new IllegalStateException("Cubic actor preparation timed out"); }
            if ((transition.phase() == CubeActorTransition.Phase.HOLDING || transition.phase() == CubeActorTransition.Phase.LOADING || transition.phase() == CubeActorTransition.Phase.BINDING)
                && ((CubeTeleportStateAccess) interest.player().networkHandler).neptune$teleportId() != initialTeleport) { throw new IllegalStateException("Another teleport superseded pending actor preparation"); }
            switch (transition.phase()) {
                case HOLDING -> {
                    if (control(Action.HOLD)) { transition.advance(System.nanoTime(), CubeActorTransition.Event.HOLD_ACK); control = null; }
                }
                case LOADING -> {
                    if (required.stream().allMatch(position -> interest.physicsValue(position).isPresent())) {
                        if (authority == null) {
                            authority = new CubeWorldAuthority(server.getOverworld(), repository.definition(), Set.of(interest.player().getUuid()), interest.physicsSource());
                            CubeWorldAuthority.attach(server.getOverworld(), authority);
                        }
                        transition.advance(System.nanoTime(), CubeActorTransition.Event.PHYSICS_READY);
                    }
                }
                case BINDING -> {
                    if (control(Action.BIND)) {
                        transition.advance(System.nanoTime(), CubeActorTransition.Event.BIND_ACK); control = null;
                        if (bootstrapVelocity == null) { interest.player().networkHandler.requestTeleport(target.x(), target.y(), target.z(), target.yaw(), target.pitch()); }
                        else { interest.player().networkHandler.requestTeleport(new net.minecraft.entity.EntityPosition(new Vec3d(target.x(), target.y(), target.z()), bootstrapVelocity, target.yaw(), target.pitch()), Set.of()); }
                        requestedTeleport = ((CubeTeleportStateAccess) interest.player().networkHandler).neptune$teleportId();
                    }
                }
                case TELEPORTING -> {
                    var nativeState = (CubeTeleportStateAccess) interest.player().networkHandler;
                    if (nativeState.neptune$teleportId() != requestedTeleport) { throw new IllegalStateException("Another teleport superseded the prepared actor target"); }
                    if (nativeState.neptune$pendingTeleport() == null) { transition.advance(System.nanoTime(), CubeActorTransition.Event.TELEPORT_CONFIRMED); }
                }
                case RELEASING -> {
                    var nativeState = (CubeTeleportStateAccess) interest.player().networkHandler;
                    if (nativeState.neptune$teleportId() != requestedTeleport || nativeState.neptune$pendingTeleport() != null) { throw new IllegalStateException("Native teleport changed before actor release"); }
                    if (control(Action.RELEASE)) {
                        CubeActorHolds.release(interest.player(), transition.session(), transition.token());
                        transition.advance(System.nanoTime(), CubeActorTransition.Event.RELEASE_ACK); control = null;
                        interest.followPlayer(true); completion.complete(target);
                    }
                }
                default -> throw new IllegalStateException("Actor transition terminated before release");
            }
        } catch (RuntimeException failure) { stop(failure, true); }
    }
    private boolean control(Action action) {
        if (control == null) {
            var attempt = interest.actorControl(action, transition.token(), target.x(), target.y(), target.z());
            if (attempt.isCompletedExceptionally()) {
                try { attempt.join(); } catch (CompletionException failure) { if (failure.getCause() instanceof ServerCubeStreams.CapacityException) { return false; } throw failure; }
            }
            control = attempt;
        }
        if (!control.isDone()) { return false; }
        control.join(); return true;
    }
    public CubeActorTransition.Phase phase() { requireOwner(); return transition == null ? null : transition.phase(); }
    public long transitionToken() { requireOwner(); return transition == null ? 0 : transition.token(); }
    public CubeActorHolds.Metrics holdMetrics() { requireOwner(); return hold == null ? new CubeActorHolds.Metrics(0, 0, 0, 0) : hold.metrics(); }
    public ServerCubeInterest interest() { requireOwner(); return interest; }
    public CompletableFuture<Target> respawnCompletion() { requireOwner(); return respawn.copy(); }
    public long deferredRespawnRequests() { requireOwner(); return deferredRequests; }
    public CompletableFuture<Void> closed() { return closed.copy(); }
    private void stop(Throwable reason, boolean disconnect) {
        requireOwner(); if (stopped) { return; }
        stopped = true; active.remove(this);
        deferredPacket = null; deferredHandler = null; deferredActor = null;
        if (transition != null) { transition.cancel(java.util.Objects.toString(reason.getMessage(), reason.getClass().getSimpleName())); }
        dev.neptune.NeptuneMod.LOGGER.warn("Cubic actor session stopped: {}", reason.toString());
        if (completion != null && !completion.isDone()) { completion.completeExceptionally(reason); }
        if (!respawn.isDone()) { respawn.completeExceptionally(reason); }
        closed.completeExceptionally(reason);
        if (authority != null) { authority.close(); }
        if (disconnect) { interest.abortForActorDisconnect(reason); }
    }
    @Override public void close() {
        requireOwner();
        if (interest.editing()) { throw new IllegalStateException("Wait for the admitted edit before actor detach"); }
        if (stopped || closing) { return; }
        if (deferredPacket != null) { throw new IllegalStateException("Wait for the admitted native respawn before closing its cube session"); }
        if (replacement != null) { stop(new IllegalStateException("Native replacement closed before preparation"), true); return; }
        if (transition != null && transition.phase() != CubeActorTransition.Phase.LIVE) { stop(new IllegalStateException("Pending actor preparation closed"), true); return; }
        if (authority != null && authority.touches(interest.player().getBoundingBox(), Vec3d.ZERO)) { throw new IllegalStateException("Move actor to safe native support before session close"); }
        interest.followPlayer(false); closing = true; control = null;
        if (transition == null) { interest.closeGracefully(); }
    }
    private void requireOwner() { if (!server.isOnThread()) { throw new IllegalStateException("World session belongs to its server owner"); } }
}
