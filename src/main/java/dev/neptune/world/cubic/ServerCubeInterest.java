package dev.neptune.world.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeInterestController;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeRole;
import dev.neptune.cubic.CubeRoleBudgets;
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
    private final CubeInterestController<NativeCubeSnapshot> physicsController;
    private final CubeInterestController<NativeCubeSkyColumns.Certificate> skyController;
    private final Sky sky;
    private final NativeCubeClientProjections projections;
    public record Sky(NativeCubeSkyCache cache, int maximumColumns) {
        public Sky {
            java.util.Objects.requireNonNull(cache);
            if (maximumColumns < 1 || maximumColumns > 65536) { throw new IllegalArgumentException("Invalid sky interest count budget"); }
        }
        public long clientBytes() { return Math.multiplyExact(maximumColumns, dev.neptune.cubic.CubeSkyColumn.RESIDENT_BYTES); }
    }
    private final NativeCubeRepository repository;
    private final CubeInterestSettings settings;
    private final CubeInterestSettings physicsSettings;
    private final CompletableFuture<Void> closed = new CompletableFuture<>();
    private CompletableFuture<Void> ended;
    private Throwable closingFailure;
    private boolean closing, terminated, following;
    private record RenderWindow(CubePosition center, int horizontal, int vertical, boolean following) { }
    private RenderWindow wantedRender, sentRender;
    private CompletableFuture<Void> renderReceipt;
    public record Edit(CompletableFuture<NativeCubeSnapshot> committed, CompletableFuture<Void> applied) { }
    private final class PendingEdit {
        final CubePosition position, skyPosition;
        final List<NativeCubeRepository.BlockEdit> changes;
        final NativeCubeRepository.MutationTicket ticket;
        final CompletableFuture<NativeCubeSnapshot> committed = new CompletableFuture<>();
        final CompletableFuture<Void> applied = new CompletableFuture<>();
        final long deadline = System.nanoTime() + NeptuneMod.configuration().cubeStreams().receiptTimeoutNanos();
        final CompletableFuture<Void> invalidated;
        CompletableFuture<dev.neptune.cubic.CubeResidency.Lease<NativeCubeSnapshot>> loading;
        dev.neptune.cubic.CubeResidency.Lease<NativeCubeSnapshot> lease;
        CompletableFuture<NativeCubeSnapshot> writing;
        CompletableFuture<Void> visual, physics;
        NativeCubeSnapshot replacement;
        boolean palettesApplied;
        PendingEdit(CubePosition position, List<NativeCubeRepository.BlockEdit> changes, NativeCubeRepository.MutationTicket ticket) {
            this.ticket = ticket;
            this.position = position; this.changes = changes; skyPosition = skyKey(position);
            invalidated = skyController.invalidate(skyPosition);
        }
    }
    private PendingEdit edit;
    private long completedEdits;

    /** One bounded durable palette operation. Commit may complete on the writer; native effects require owner dispatch. */
    public boolean editReady() {
        requireThread();
        if (closing || terminated || edit != null || skyController == null || physicsController == null || session.failure().isPresent() || !visualSettled()) { return false; }
        var state = physicsController.metrics();
        return state.pendingLoads() == 0 && state.pendingTransfers() == 0 && state.visibleDesiredCubes() == state.desiredCubes();
    }
    public Edit edit(CubePosition position, List<NativeCubeRepository.BlockEdit> changes) {
        return edit(position, changes, null);
    }
    public Edit edit(CubePosition position, List<NativeCubeRepository.BlockEdit> changes, NativeCubeRepository.MutationTicket ticket) {
        requireThread(); requirePhysics();
        if (!editReady()) { throw new dev.neptune.cubic.CubeResidency.CapacityException("Cube edit owner is unavailable, busy or still streaming"); }
        var frozen = List.copyOf(changes);
        repository.validateMutation(ticket, position, frozen);
        if (frozen.isEmpty() || frozen.size() > CubePosition.VOLUME) { throw new IllegalArgumentException("Cube edit batch must contain1..4096 changes"); }
        for (var change : frozen) {
            if (!repository.definition().containsBlock(position.minBlockX() + change.x(), position.minBlockY() + change.y(), position.minBlockZ() + change.z())) {
                throw new IllegalArgumentException("Edit outside finite source bounds");
            }
        }
        var visual = controller.appliedValue(position).orElseThrow(() -> new dev.neptune.cubic.CubeResidency.CapacityException("Edit visual palette is not applied"));
        var physics = physicsController.appliedValue(position).orElseThrow(() -> new dev.neptune.cubic.CubeResidency.CapacityException("Edit physics palette is not applied"));
        if (visual != physics || repository.resident(position).orElse(null) != visual) { throw new IllegalStateException("Edit must start from matching applied/durable palettes"); }
        edit = new PendingEdit(position, frozen, ticket);
        return new Edit(edit.committed.copy(), edit.applied.copy());
    }
    public boolean editing() { requireThread(); return edit != null; }
    public long completedEdits() { requireThread(); return completedEdits; }
    private void tickEdit() {
        var current = edit; if (current == null) { return; }
        try {
            if (System.nanoTime() >= current.deadline) {
                String stage = !current.invalidated.isDone() ? "old sky retirement" : current.loading == null ? "load admission"
                    : !current.loading.isDone() ? "cube acquisition" : current.writing == null ? "write admission"
                    : !current.writing.isDone() ? "durable write" : !current.palettesApplied ? "palette publication" : "fresh sky publication";
                throw new IllegalStateException("Durable cube edit timed out at " + stage + "; position=" + current.position
                    + "; sky=" + skyController.metrics() + "; visual=" + controller.metrics());
            }
            if (!current.invalidated.isDone()) { return; }
            current.invalidated.join();
            if (current.loading == null) { current.loading = repository.acquire(current.position); return; }
            if (!current.loading.isDone()) { return; }
            if (current.lease == null) { current.lease = current.loading.join(); }
            if (current.writing == null) {
                current.writing = repository.setBlocks(current.lease, current.changes, current.ticket);
                current.writing.whenComplete((value, failure) -> {
                    if (failure == null) { current.committed.complete(value); } else { current.committed.completeExceptionally(failure); }
                });
                return;
            }
            if (!current.writing.isDone()) { return; }
            if (current.replacement == null) { current.replacement = current.writing.join(); }
            if (current.visual == null) { controller.replace(current.position, current.replacement).ifPresent(result -> current.visual = result); }
            if (current.physics == null) { physicsController.replace(current.position, current.replacement).ifPresent(result -> current.physics = result); }
            if (current.visual == null || current.physics == null || !current.visual.isDone() || !current.physics.isDone()) { return; }
            current.visual.join(); current.physics.join(); current.palettesApplied = true;
            var proof = skyController.appliedValue(current.skyPosition);
            if (proof.isEmpty() || !sky.cache().source().current(proof.orElseThrow())) { return; }
            current.lease.close(); edit = null; completedEdits++; current.applied.complete(null);
        } catch (RuntimeException failure) {
            boolean changed = current.writing != null && !current.writing.isCompletedExceptionally();
            failEdit(failure);
            if (changed) { forceClose(failure, true); }
        }
    }
    private void failEdit(Throwable failure) {
        var current = edit; if (current == null) { return; }
        if (current.lease != null) { current.lease.close(); }
        else if (current.loading != null) { current.loading.thenAccept(dev.neptune.cubic.CubeResidency.Lease::close); }
        if (current.writing == null) { current.committed.completeExceptionally(failure); }
        edit = null; current.applied.completeExceptionally(failure);
    }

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
        this(server, player, repository, palettes, settings, null, null);
    }
    public ServerCubeInterest(MinecraftServer server, ServerPlayerEntity player, NativeCubeRepository repository,
                              PalettesFactory palettes, CubeInterestSettings settings, CubeInterestSettings physicsSettings,
                              CubeRoleBudgets budgets) {
        this(server, player, repository, palettes, settings, physicsSettings, budgets, null);
    }
    public ServerCubeInterest(MinecraftServer server, ServerPlayerEntity player, NativeCubeRepository repository,
                              PalettesFactory palettes, CubeInterestSettings settings, CubeInterestSettings physicsSettings,
                              CubeRoleBudgets budgets, Sky sky) {
        this(server, player, repository, palettes, settings, physicsSettings, budgets, sky, dev.neptune.config.CubeProjectionSettings.defaults());
    }
    public ServerCubeInterest(MinecraftServer server, ServerPlayerEntity player, NativeCubeRepository repository,
                              PalettesFactory palettes, CubeInterestSettings settings, CubeInterestSettings physicsSettings,
                              CubeRoleBudgets budgets, Sky sky, dev.neptune.config.CubeProjectionSettings projectionSettings) {
        if (!initialized || !server.isOnThread()) { throw new IllegalStateException("Create cube interest on the initialized owning server"); }
        this.server = server; this.settings = java.util.Objects.requireNonNull(settings);
        this.physicsSettings = physicsSettings;
        this.repository = java.util.Objects.requireNonNull(repository);
        this.sky = sky;
        projections = repository.payloadPolicy() == NativeCubeRepository.PayloadPolicy.BLOCK_ENTITIES_V1
            ? new NativeCubeClientProjections(server.getOverworld(), java.util.Objects.requireNonNull(projectionSettings)) : null;
        if (sky != null && !repository.definition().equals(sky.cache().source().definition())) { throw new IllegalArgumentException("Sky interest differs from cube world"); }
        if ((physicsSettings == null) != (budgets == null)) { throw new IllegalArgumentException("Physics settings require explicit combined role budgets"); }
        session = ServerCubeStreams.open(server, player, World.OVERWORLD.getValue(), repository.definition());
        try {
            var capabilities = session.clientCapabilities();
            if (budgets != null) { budgets.requireWithin(capabilities.maximumResidentCubes(), capabilities.maximumResidentBytes()); }
            long skyBytes = sky == null ? 0 : sky.clientBytes();
            long visualBytes = (budgets == null ? capabilities.maximumResidentBytes() : budgets.visualBytes()) - skyBytes;
            if (visualBytes < 1 || sky != null && sky.maximumColumns() > capabilities.maximumResidentCubes()) {
                throw new IllegalArgumentException("Sky reservation must fit negotiated count and leave visual bytes");
            }
            if (sky != null) {
                var definition = repository.definition();
                var middle = CubePosition.fromBlock(0, Math.toIntExact((long) definition.minimumY() + definition.height() / 2), 0);
                var support = dev.neptune.cubic.CubeInterestWindow.withMeshHalo(definition, middle, settings.horizontalDistance(), settings.verticalDistance(),
                    Math.min(settings.maximumTrackedCubes(), budgets == null ? capabilities.maximumResidentCubes() : budgets.visualCubes()));
                if (support.stream().map(this::skyKey).distinct().count() > sky.maximumColumns()) {
                    throw new IllegalArgumentException("Drawing support exceeds the configured sky column budget");
                }
            }
            controller = createController(repository, palettes, settings, CubeRole.VISUAL,
                budgets == null ? capabilities.maximumResidentCubes() : budgets.visualCubes(),
                visualBytes);
            physicsController = physicsSettings == null ? null : createController(repository, palettes, physicsSettings,
                CubeRole.PHYSICS, budgets.physicsCubes(), budgets.physicsBytes());
            skyController = sky == null ? null : createSkyController();
        } catch (RuntimeException failure) { if (projections != null) { projections.close(); } session.abort(failure); throw failure; }
        active.add(this);
    }
    private CubeInterestController<NativeCubeSnapshot> createController(NativeCubeRepository repository, PalettesFactory palettes,
        CubeInterestSettings settings, CubeRole role, int cubes, long bytes) {
        return new CubeInterestController<>(repository.definition(), settings.limits(cubes, bytes),
                position -> repository.acquire(position).thenApply(lease -> new CubeInterestController.Resource<NativeCubeSnapshot>() {
                    @Override public NativeCubeSnapshot value() { return lease.value(); }
                    @Override public void close() { lease.close(); }
                }), new CubeInterestController.Transport<>() {
                    @Override public Optional<CompletableFuture<Void>> put(CubePosition position, NativeCubeSnapshot value) {
                        if (!position.equals(value.position())) { throw new IllegalArgumentException("Interest value differs from requested cube"); }
                        boolean replacement = role == CubeRole.VISUAL && controller.appliedValue(position).isPresent();
                        var publicValue = projections == null ? Optional.of(value) : projections.request(value, role);
                        if (publicValue.isEmpty()) { return Optional.empty(); }
                        var accepted = admitted(session.send(publicValue.orElseThrow(), palettes, role));
                        if (accepted.isPresent() && projections != null) { projections.consumed(value); }
                        if (accepted.isPresent() && replacement && skyController != null) { skyController.invalidate(skyKey(position)); }
                        return accepted;
                    }
                    @Override public Optional<CompletableFuture<Void>> forget(CubePosition position) { return admitted(session.forget(position, role)); }
                }, value -> Math.addExact(value.estimatedResidentBytes(), value.format() == NativeCubeSnapshot.BLOCK_ENTITY_FORMAT && !value.blockEntities().isEmpty() ? NativeCubeBlockEntityData.MAXIMUM_CUBE_BYTES : 0));
    }
    private CubePosition skyKey(CubePosition position) { return new CubePosition(position.x(), Math.floorDiv(repository.definition().minimumY(), 16), position.z()); }
    private boolean visualSettled() {
        var metrics = controller.metrics();
        return metrics.pendingLoads() == 0 && metrics.pendingTransfers() == 0 && metrics.visibleDesiredCubes() == metrics.desiredCubes();
    }
    private CubeInterestController<NativeCubeSkyColumns.Certificate> createSkyController() {
        var limits = new CubeInterestController.Limits(sky.maximumColumns(), settings.pendingLoads(), settings.transfers(),
            settings.scansPerTick(), settings.actionsPerTick(), settings.completionsPerTick(), sky.maximumColumns(), sky.clientBytes());
        return new CubeInterestController<>(repository.definition(), limits,
            position -> sky.cache().acquire(position.x(), position.z()).thenApply(available -> {
                var lease = available.orElseThrow(() -> new dev.neptune.cubic.CubeResidency.CapacityException("Sky source is being edited"));
                return new CubeInterestController.Resource<NativeCubeSkyColumns.Certificate>() {
                    @Override public NativeCubeSkyColumns.Certificate value() { return lease.value(); }
                    @Override public void close() { lease.close(); }
                };
            }), new CubeInterestController.Transport<>() {
                @Override public Optional<CompletableFuture<Void>> put(CubePosition position, NativeCubeSkyColumns.Certificate certificate) {
                    if (edit != null && edit.skyPosition.equals(position) && !edit.palettesApplied) { return Optional.empty(); }
                    if (!sky.cache().source().current(certificate)) { skyController.invalidate(position); return Optional.empty(); }
                    return admitted(session.sendSky(sky.cache().source(), certificate));
                }
                @Override public Optional<CompletableFuture<Void>> forget(CubePosition position) { return admitted(session.forgetSky(position.x(), position.z())); }
            }, certificate -> dev.neptune.cubic.CubeSkyColumn.RESIDENT_BYTES);
    }
    private void tickSky() {
        if (skyController == null) { return; }
        if (closing) { skyController.drain(); }
        else {
            var positions = controller.desiredPositions().stream().filter(position -> controller.appliedValue(position).isPresent())
                .map(this::skyKey).distinct().sorted(java.util.Comparator.comparingInt(CubePosition::x).thenComparingInt(CubePosition::z)).toList();
            skyController.request(positions);
        }
        skyController.tick();
        skyController.failure().ifPresent(failure -> { throw new CompletionException(failure); });
    }
    public Optional<CubeInterestController.Metrics> skyMetrics() { requireThread(); return skyController == null ? Optional.empty() : Optional.of(skyController.metrics()); }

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
        if (edit != null) { throw new IllegalStateException("Wait for the admitted edit before changing interest"); }
        if (closing || terminated) { throw new IllegalStateException("Cube interest is closing"); }
        if (sky == null) { controller.move(center, horizontalDistance, verticalDistance); }
        else { controller.request(dev.neptune.cubic.CubeInterestWindow.withMeshHalo(repository.definition(), center,
            horizontalDistance, verticalDistance, settings.maximumTrackedCubes())); }
        if (sky != null) { wantedRender = new RenderWindow(center, horizontalDistance, verticalDistance, following); }
    }
    public void moveToPlayer() {
        requireThread();
        var position = session.player().getBlockPos();
        move(CubePosition.fromBlock(position.getX(), position.getY(), position.getZ()), settings.horizontalDistance(), settings.verticalDistance());
    }
    /** Enable only after a prepared actor handoff. Mandatory body support is additional to configurable distances. */
    public void followPlayer(boolean enabled) {
        requireThread(); requirePhysics();
        if (closing || terminated) { throw new IllegalStateException("Cube interest is closing"); }
        if (enabled) {
            var player = session.player(); var authority = CubeWorldAuthority.of(player.getEntityWorld());
            if (authority == null || !authority.participates(player) || !authority.ready(player.getBoundingBox(), net.minecraft.util.math.Vec3d.ZERO, player.getStepHeight())) {
                throw new IllegalStateException("Prepare current actor physics before enabling automatic following");
            }
        }
        following = enabled;
    }
    private void followCurrentActor() {
        var player = session.player(); var block = player.getBlockPos();
        var center = CubePosition.fromBlock(block.getX(), block.getY(), block.getZ());
        if (!repository.definition().contains(center)) { return; }
        var demand = new java.util.LinkedHashSet<>(dev.neptune.cubic.CubeInterestWindow.around(repository.definition(), center,
            physicsSettings.horizontalDistance(), physicsSettings.verticalDistance(), physicsSettings.maximumTrackedCubes()));
        var box = player.getBoundingBox();
        var body = dev.neptune.cubic.CubeReadinessWindow.required(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ,
            0, 0, 0, player.getStepHeight(), 512).orElseThrow(() -> new IllegalStateException("Actor body exceeds bounded support demand"));
        for (var position : body) { if (repository.definition().contains(position)) { demand.add(position); } }
        protectCurrentSupport(demand);
        physicsController.request(java.util.List.copyOf(demand));
        move(center, settings.horizontalDistance(), settings.verticalDistance());
    }
    public CubeInterestController.Metrics metrics() { requireThread(); return controller.metrics(); }
    public long sessionId() { requireThread(); return session.id(); }
    public ServerPlayerEntity player() { requireThread(); return session.player(); }
    public Optional<NativeCubeSnapshot> physicsValue(CubePosition position) { requireThread(); return requirePhysics().appliedValue(position); }
    /** Configured simulation demand, excluding temporary remote actor support during a handoff. */
    public java.util.Set<CubePosition> physicsSimulationPositions() {
        requireThread(); var desired = requirePhysics().desiredPositions();
        var block = session.player().getBlockPos();
        var center = CubePosition.fromBlock(block.getX(), block.getY(), block.getZ());
        if (!repository.definition().contains(center)) { return java.util.Set.of(); }
        var window = new LinkedHashSet<>(dev.neptune.cubic.CubeInterestWindow.around(repository.definition(), center,
            physicsSettings.horizontalDistance(), physicsSettings.verticalDistance(), physicsSettings.maximumTrackedCubes()));
        window.retainAll(desired); return java.util.Set.copyOf(window);
    }
    public CompletableFuture<Void> actorControl(dev.neptune.network.cubic.CubeStreamPayload.ActorControl.Action action, long transition, double x, double y, double z) {
        requireThread(); return session.control(action, transition, x, y, z);
    }
    public void requestPhysics(java.util.List<CubePosition> positions) {
        requireThread(); requirePhysics();
        if (edit != null) { throw new IllegalStateException("Wait for the admitted edit before changing physics"); }
        if (closing || terminated) { throw new IllegalStateException("Cube interest is closing"); }
        protectCurrentSupport(java.util.Set.copyOf(positions)); requirePhysics().request(positions);
    }
    public java.util.List<CubePosition> validatePhysicsDemand(java.util.List<CubePosition> positions) {
        requireThread(); requirePhysics();
        if (closing || terminated || session.failure().isPresent()) { throw new IllegalStateException("Cube interest is closing or failed"); }
        controller.validateRequest(java.util.List.of());
        protectCurrentSupport(java.util.Set.copyOf(positions));
        return physicsController.validateRequest(positions);
    }
    public void requestVisual(java.util.List<CubePosition> positions) {
        requireThread();
        if (edit != null) { throw new IllegalStateException("Wait for the admitted edit before changing visuals"); }
        if (closing || terminated) { throw new IllegalStateException("Cube interest is closing"); }
        controller.request(positions);
    }
    public CubeInterestController.Metrics physicsMetrics() { requireThread(); return requirePhysics().metrics(); }
    public java.util.Set<CubePosition> physicsPositions() { requireThread(); return requirePhysics().positions(); }
    public void movePhysics(CubePosition center, int horizontalDistance, int verticalDistance) {
        requireThread();
        if (edit != null) { throw new IllegalStateException("Wait for the admitted edit before changing physics"); }
        if (closing || terminated) { throw new IllegalStateException("Cube interest is closing"); }
        requirePhysics();
        protectCurrentSupport(java.util.Set.copyOf(dev.neptune.cubic.CubeInterestWindow.around(repository.definition(), center,
            horizontalDistance, verticalDistance, physicsSettings.maximumTrackedCubes())));
        requirePhysics().move(center, horizontalDistance, verticalDistance);
    }
    private void protectCurrentSupport(java.util.Set<CubePosition> future) {
        var player = session.player(); var authority = CubeWorldAuthority.of(player.getEntityWorld());
        if (authority == null || !authority.participates(player) || !authority.touches(player.getBoundingBox(), net.minecraft.util.math.Vec3d.ZERO)) { return; }
        var box = player.getBoundingBox();
        var required = dev.neptune.cubic.CubeReadinessWindow.required(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ,
            0, 0, 0, player.getStepHeight(), 512).orElseThrow(() -> new IllegalStateException("Current actor support exceeds the bounded physics window"));
        if (required.stream().anyMatch(position -> repository.definition().contains(position) && !future.contains(position))) {
            throw new IllegalStateException("Prepare and move the actor before withdrawing its current cube support");
        }
    }
    /** Borrowed physics view. Closing the view does not withdraw the manager's shared support leases. */
    public CubeWorldAuthority.Source physicsSource() {
        requireThread(); requirePhysics();
        return new CubeWorldAuthority.Source() {
            private boolean released;
            @Override public Optional<NativeCubeSnapshot> get(CubePosition position) {
                requireThread();
                return released ? Optional.empty() : physicsController.appliedValue(position);
            }
            @Override public java.util.Set<CubePosition> positions() { requireThread(); return released ? java.util.Set.of() : physicsController.positions(); }
            @Override public void close() { requireThread(); released = true; }
        };
    }
    private CubeInterestController<NativeCubeSnapshot> requirePhysics() {
        if (physicsController == null) { throw new IllegalStateException("No physics role configured for this scene"); }
        return physicsController;
    }
    public Optional<NativeCubeClientProjections.Metrics> projectionMetrics() { requireThread(); return projections == null ? Optional.empty() : Optional.of(projections.metrics()); }
    public CompletableFuture<Void> closed() { return closed.copy(); }
    public CompletableFuture<Void> opened() { requireThread(); return session.opened().copy(); }
    public void closeGracefully() {
        requireThread();
        if (edit != null) { throw new IllegalStateException("Wait for the admitted edit before graceful close"); }
        if (!terminated) {
            if (physicsController != null) { protectCurrentSupport(java.util.Set.of()); }
            closing = true; controller.drain(); if (physicsController != null) { physicsController.drain(); }
        }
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
            if (following && !closing && edit == null) { followCurrentActor(); }
            if (projections != null) {
                var desired = new java.util.HashSet<>(controller.desiredPositions());
                if (physicsController != null) { desired.addAll(physicsController.desiredPositions()); }
                try { projections.tick(desired); } catch (java.io.IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
            }
            if (physicsController != null) { physicsController.tick(); }
            controller.tick();
            tickEdit();
            if (terminated) { return; }
            tickSky();
            if (sky != null && !closing && wantedRender != null) {
                if (renderReceipt != null && renderReceipt.isDone()) { renderReceipt.join(); renderReceipt = null; }
                if (renderReceipt == null && !wantedRender.equals(sentRender)) {
                    var window = wantedRender;
                    admitted(session.render(window.center(), window.horizontal(), window.vertical(), window.following())).ifPresent(result -> {
                        sentRender = window; renderReceipt = result;
                    });
                }
            }
            CubeWorldAuthority.refresh(server.getOverworld());
            if (physicsController != null && physicsController.failure().isPresent() && closingFailure == null) {
                var player = session.player(); var authority = CubeWorldAuthority.of(player.getEntityWorld());
                if (authority != null && authority.participates(player)) {
                    forceClose(physicsController.failure().orElseThrow(), true); return;
                }
                closingFailure = physicsController.failure().orElseThrow(); closing = true; controller.drain();
                NeptuneMod.LOGGER.error("Independent physics interest failed; draining both roles", closingFailure);
            }
            if (controller.failure().isPresent() && closingFailure == null) {
                closingFailure = controller.failure().orElseThrow(); closing = true;
                if (physicsController != null) { physicsController.drain(); }
                NeptuneMod.LOGGER.error("Independent cube interest failed; draining the client scene", closingFailure);
            }
            var metrics = controller.metrics();
            if (closing && (metrics.status() == CubeInterestController.Status.CLOSED || metrics.status() == CubeInterestController.Status.FAILED)
                && metrics.pendingLoads() == 0 && metrics.pendingTransfers() == 0 && physicsDrained() && skyDrained()) {
                if (ended == null) { admitted(session.end()).ifPresent(result -> ended = result); }
                if (ended != null && ended.isDone()) {
                    ended.join(); terminated = true; active.remove(this);
                    if (projections != null) { projections.close(); }
                    if (closingFailure == null) { closed.complete(null); }
                    else { closed.completeExceptionally(closingFailure); }
                }
            }
        } catch (RuntimeException | Error failure) {
            forceClose(failure, true);
            if (failure instanceof Error fatal) { throw fatal; }
        }
    }
    private boolean physicsDrained() {
        if (physicsController == null) { return true; }
        var metrics = physicsController.metrics();
        return (metrics.status() == CubeInterestController.Status.CLOSED || metrics.status() == CubeInterestController.Status.FAILED)
            && metrics.pendingLoads() == 0 && metrics.pendingTransfers() == 0;
    }
    private boolean skyDrained() {
        if (skyController == null) { return true; }
        var metrics = skyController.metrics();
        return metrics.status() == CubeInterestController.Status.CLOSED && metrics.pendingLoads() == 0 && metrics.pendingTransfers() == 0;
    }
    private void forceClose(Throwable reason, boolean disconnect) {
        requireThread();
        if (terminated) { return; }
        terminated = true; active.remove(this); controller.abort(reason);
        if (projections != null) { projections.close(); }
        failEdit(reason);
        if (physicsController != null) { physicsController.abort(reason); }
        if (skyController != null) { skyController.abort(reason); }
        CubeWorldAuthority.refresh(server.getOverworld());
        session.abort(reason); closed.completeExceptionally(reason);
        if (disconnect) {
            NeptuneMod.LOGGER.error("Independent cube connection stopped after an unrecoverable stream failure", reason);
            var player = session.player(); var authority = CubeWorldAuthority.of(player.getEntityWorld());
            if (authority != null && authority.participates(player)) {
                var affected = player.getEntityWorld().getPlayers().stream().filter(authority::participates).toList();
                authority.close();
                for (var actor : affected) { actor.networkHandler.disconnect(Text.literal("Neptune could not continue physics terrain safely. See the game log.")); }
            }
            player.networkHandler.disconnect(Text.literal("Neptune could not continue the cube stream safely. See the game log."));
        }
    }
    void abortForActorDisconnect(Throwable reason) { forceClose(java.util.Objects.requireNonNull(reason), true); }
    @Override public void close() { forceClose(new CancellationException("Cube interest force-closed"), true); }
    private void requireThread() {
        if (!server.isOnThread()) { throw new IllegalStateException("Cube interest lifecycle belongs to the server thread"); }
    }
}
