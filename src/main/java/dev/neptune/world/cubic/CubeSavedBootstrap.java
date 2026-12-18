package dev.neptune.world.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubeBootstrapSelection;
import dev.neptune.mixin.CubeBootstrapConnectionAccess;
import dev.neptune.network.cubic.CubeBootstrapPayload;
import dev.neptune.network.cubic.ServerCubeStreams;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.minecraft.network.ClientConnection;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.PrepareSpawnTask;
import net.minecraft.server.PlayerConfigEntry;
import net.minecraft.server.network.ServerConfigurationNetworkHandler;
import net.minecraft.server.network.ServerPlayerConfigurationTask;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Explicit persisted-dataset bootstrap; only exact acknowledged saved Overworld tasks use cube preparation. */
public final class CubeSavedBootstrap {
    private static final ServerPlayerConfigurationTask.Key KEY = new ServerPlayerConfigurationTask.Key("neptune:cubic-bootstrap-v1");
    private static final AtomicLong identifiers = new AtomicLong();
    private static final ConcurrentHashMap<MinecraftServer, Active> worlds = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ServerConfigurationNetworkHandler, Ticket> configuring = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ClientConnection, Ticket> accepted = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<PrepareSpawnTask, Ticket> spawnTasks = new ConcurrentHashMap<>();
    private static final Object admissionGate = new Object();
    public record Admission(UUID actor, long token, CubeWorldSession.Target target, Vec3d velocity, double fallDistance, int age, CubeActorHolds.Hold hold) { }
    public record ConfigurationMetrics(int configuringConnections, int acceptedConnections, int spawnTasks, int ownedPreparations) { }
    private static final class Active {
        final CubeBootstrapSelection selection;
        NativeCubeRepository repository;
        CubeGeographicModel model;
        NativeGeographicCubeGenerator generator;
        NativeCubeSkyCache sky;
        java.util.concurrent.ThreadPoolExecutor initializer;
        java.util.concurrent.CompletableFuture<CubeGeographicModel> initializing;
        volatile boolean sourceReady;
        volatile Throwable sourceFailure;
        boolean newborn;
        final java.util.concurrent.atomic.AtomicReference<dev.neptune.cubic.RefreshingCubeCache.Lease<NativeCubeSkyColumns.Certificate>> birthLease = new java.util.concurrent.atomic.AtomicReference<>();
        Admission admission;
        ServerPlayerEntity player;
        ClientConnection connection;
        CubeWorldSession session;
        final LinkedHashSet<CubeSpawnPreparation> preparations = new LinkedHashSet<>();
        CubeSpawnPreparation lastPreparation;
        CubeSpawnPreparation admittedPreparation;
        boolean failed;
        boolean inventoryReady;
        long deadline;
        Active(CubeBootstrapSelection selection) { this.selection = selection; }
    }
    private static final class Ticket {
        final Active active;
        final long token = identifiers.incrementAndGet();
        volatile long deadline;
        final UUID actor;
        final ClientConnection connection;
        final MinecraftServer server;
        volatile boolean acknowledged;
        boolean newPlayer;
        boolean configurationCompleted;
        volatile boolean canceled;
        volatile PrepareSpawnTask task;
        volatile Vec3d savedPosition;
        volatile CubeSpawnPreparation preparation;
        Ticket(Active active, ServerConfigurationNetworkHandler handler, MinecraftServer server) {
            this.active = active; actor = handler.getDebugProfile().id();
            this.server = server;
            connection = ((CubeBootstrapConnectionAccess) handler).neptune$bootstrapConnection();
            deadline = Math.addExact(System.nanoTime(), active.selection.geography() == null ? active.selection.timeoutNanos()
                : Math.max(active.selection.timeoutNanos(), active.selection.geography().initializationTimeoutNanos()));
        }
    }
    private CubeSavedBootstrap() { }
    public static void initialize() {
        PayloadTypeRegistry.configurationS2C().register(CubeBootstrapPayload.ID, CubeBootstrapPayload.CODEC);
        PayloadTypeRegistry.configurationC2S().register(CubeBootstrapPayload.Receipt.ID, CubeBootstrapPayload.Receipt.CODEC);
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            try {
                CubeBootstrapSelection.read(server.getSavePath(WorldSavePath.ROOT)).ifPresent(selection -> worlds.put(server, new Active(selection)));
            } catch (IOException failure) { throw new IllegalStateException("Cannot read explicitly selected cubic dataset", failure); }
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents.LOAD.register((server, world) -> {
            if (world.getRegistryKey().equals(World.OVERWORLD) && !worlds.containsKey(server)
                && world.getChunkManager().getChunkGenerator() instanceof CubeHostChunkGenerator) {
                var selected = new Active(CubeBirthSettings.create(NeptuneMod.configuration(), world.getSeed(), server.getRegistryManager()));
                selected.newborn = true; worlds.put(server, selected);
            }
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            final Active active = worlds.get(server);
            if (active == null) { return; }
            var selection = active.selection;
            if (selection.definition().seed() != server.getOverworld().getSeed()) { throw new IllegalStateException("Cubic selection seed differs from its world"); }
            long budget = NeptuneMod.configuration().generation().systemBudgetMiB() * 1048576L;
            long charges = Math.addExact(Math.addExact(selection.residency().residentBytes(), selection.residency().workingBytes()),
                Math.addExact(selection.roles().visualBytes(), selection.roles().physicsBytes()));
            if (selection.geography() != null) {
                var geographic = selection.geography();
                charges = Math.addExact(charges, Math.addExact(geographic.logicalModelBytes(),
                    Math.addExact(geographic.sky().residentBytes(), Math.addExact(geographic.sky().workingBytes(), geographic.retainedSkyBytes()))));
            }
            if (selection.playerEdits() != null) { charges = Math.addExact(charges, selection.playerEdits().workingBytes()); }
            if (selection.items() != null) { charges = Math.addExact(charges, selection.items().workingBytes()); }
            if (charges > budget) { throw new IllegalArgumentException("Selected cubic bootstrap budgets exceed configured system memory"); }
            if (selection.geography() != null) {
                var directory = server.getSavePath(WorldSavePath.ROOT).resolve("neptune").resolve("cube-geography");
                active.initializer = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0, java.util.concurrent.TimeUnit.MILLISECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<>(1), job -> {
                        var thread = new Thread(job, "neptune-saved-cube-geography"); thread.setDaemon(true); return thread;
                    }, new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
                active.initializing = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    try { return CubeGeographicModel.open(directory, selection.geography(), NeptuneMod.configuration().compute(), active.newborn); }
                    catch (IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
                }, active.initializer);
                active.initializing.whenComplete((model, failure) -> server.execute(() -> {
                    if (worlds.get(server) == active) { advanceSource(server, active); }
                }));
                return;
            }
            try {
                active.repository = new NativeCubeRepository(CubeBootstrapSelection.directory(server.getSavePath(WorldSavePath.ROOT)), selection.definition(),
                    selection.diskBytes(), selection.residency(), PalettesFactory.fromRegistryManager(server.getRegistryManager()),
                    position -> { throw new IOException("Explicit existing-palette dataset has no saved cube at " + position + "; geographic cube generation is not selected"); });
                active.sourceReady = true;
            } catch (IOException failure) { throw new IllegalStateException("Cannot open selected cube dataset", failure); }
        });
        ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.register((handler, server) -> {
            var active = worlds.get(server);
            if (active == null) { return; }
            if (active.sourceFailure != null) { handler.disconnect(Text.literal("Neptune geographic source could not be opened. See the game log.")); return; }
            if (ServerConfigurationNetworking.isReconfiguring(handler) || !ServerConfigurationNetworking.canSend(handler, CubeBootstrapPayload.ID)) {
                handler.disconnect(Text.literal("This selected Neptune cube dataset requires its configuration protocol.")); return;
            }
            Ticket ticket;
            synchronized (admissionGate) {
                if (worlds.get(server) != active) { handler.disconnect(Text.literal("Neptune cube world is stopping.")); return; }
                if (configuring.size() >= 16 || configuring.containsKey(handler)) { handler.disconnect(Text.literal("Neptune cube bootstrap admission is full.")); return; }
                ticket = new Ticket(active, handler, server); configuring.put(handler, ticket);
            }
            handler.addTask(new ServerPlayerConfigurationTask() {
                @Override public Key getKey() { return KEY; }
                @Override public void sendPacket(java.util.function.Consumer<net.minecraft.network.packet.Packet<?>> sender) {
                    sender.accept(ServerConfigurationNetworking.createS2CPacket(new CubeBootstrapPayload(ticket.token, ticket.actor, active.selection.definition())));
                }
            });
        });
        ServerConfigurationNetworking.registerGlobalReceiver(CubeBootstrapPayload.Receipt.ID, (payload, context) -> {
            synchronized (admissionGate) {
                var ticket = configuring.get(context.networkHandler());
                if (ticket == null || ticket.canceled || worlds.get(ticket.server) != ticket.active
                    || ticket.token != payload.token() || System.nanoTime() >= ticket.deadline) {
                    context.networkHandler().disconnect(Text.literal("Neptune cube configuration receipt is stale or invalid.")); return;
                }
                if (ticket.acknowledged) { return; }
                ticket.acknowledged = true; accepted.put(ticket.connection, ticket);
            }
            var handler = context.networkHandler();
            var ticket = configuring.get(handler);
            if (ticket != null) { ticket.server.execute(() -> completeConfiguration(handler, ticket)); }
        });
        ServerConfigurationConnectionEvents.DISCONNECT.register((handler, server) -> removeTicket(handler));
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            var connection = ((CubeBootstrapConnectionAccess) handler).neptune$bootstrapConnection();
            Ticket unfinished;
            synchronized (admissionGate) {
                unfinished = accepted.remove(connection);
                if (unfinished != null) {
                    unfinished.canceled = true;
                    configuring.entrySet().removeIf(entry -> entry.getValue() == unfinished);
                    if (unfinished.task != null) { spawnTasks.remove(unfinished.task, unfinished); }
                }
            }
            if (unfinished != null) { releasePreparation(unfinished.active, unfinished.preparation); }
            var active = worlds.get(server);
            if (active != null && active.player != null && active.player.getUuid().equals(handler.player.getUuid())
                && active.connection == connection) {
                releasePreparation(active, active.admittedPreparation);
                active.player = null; active.connection = null; active.admission = null; active.session = null; active.failed = false;
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(CubeSavedBootstrap::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            Active active;
            synchronized (admissionGate) {
                active = worlds.remove(server);
                configuring.entrySet().removeIf(entry -> {
                    if (entry.getValue().server != server) { return false; }
                    entry.getValue().canceled = true; return true;
                });
                accepted.entrySet().removeIf(entry -> {
                    if (entry.getValue().server != server) { return false; }
                    entry.getValue().canceled = true; return true;
                });
                spawnTasks.entrySet().removeIf(entry -> entry.getValue().server == server);
            }
            if (active != null && active.repository != null) {
                for (var preparation : List.copyOf(active.preparations)) { releasePreparation(active, preparation); }
                try {
                    var birthLease = active.birthLease.getAndSet(null); if (birthLease != null) { birthLease.close(); }
                    if (active.sky != null) { active.sky.close(); }
                    active.repository.close();
                } catch (IOException failure) { throw new IllegalStateException("Selected cube repository did not close safely", failure); }
            }
            if (active != null) { closeModel(active); }
        });
    }
    private static void completeConfiguration(ServerConfigurationNetworkHandler handler, Ticket ticket) {
        requireOwner(ticket.server);
        synchronized (admissionGate) {
            if (configuring.get(handler) != ticket || ticket.canceled || ticket.configurationCompleted || !ticket.acknowledged
                || worlds.get(ticket.server) != ticket.active || !ticket.active.sourceReady || System.nanoTime() >= ticket.deadline) { return; }
            ticket.configurationCompleted = true;
            if (ticket.active.selection.geography() != null) {
                ticket.deadline = Math.addExact(System.nanoTime(), ticket.active.selection.timeoutNanos());
            }
        }
        handler.completeTask(KEY);
    }
    private static void pollSource(MinecraftServer server, Active active) {
        if (active.sourceReady || active.sourceFailure != null || active.model != null || active.initializing == null || !active.initializing.isDone()) { return; }
        try {
            active.model = active.initializing.join();
            var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
            var generator = new NativeGeographicCubeGenerator(active.model.terrain(), palettes, server.getRegistryManager(), active.selection.geography().trees());
            active.generator = generator;
            var selection = active.selection; var settings = selection.geography();
            if (!generator.definition().equals(selection.definition())) { throw new IllegalStateException("Saved geographic generator identity differs; no automatic conversion"); }
            active.repository = new NativeCubeRepository(CubeBootstrapSelection.directory(server.getSavePath(WorldSavePath.ROOT)), selection.definition(),
                selection.diskBytes() - (selection.playerEdits() == null ? 0 : selection.playerEdits().diskBytes()) - (selection.items() == null ? 0 : selection.items().diskBytes()), selection.residency(), palettes, generator, settings.maximumSkyColumns());
            CubeSurvivalEdits.open(server, active.repository, selection);
            CubeItemRuntime.open(server, selection);
            active.sky = new NativeCubeSkyCache(new NativeCubeSkyColumns(active.repository, generator), settings.sky(), settings.retainedSkyBytes());
            if (active.newborn) {
                var candidate = active.model.spawn();
                active.sky.acquire(Math.floorDiv(candidate.x(), 16), Math.floorDiv(candidate.z(), 16)).whenComplete((available, error) -> {
                    synchronized (admissionGate) {
                        if (worlds.get(server) != active) { if (available != null) { available.ifPresent(dev.neptune.cubic.RefreshingCubeCache.Lease::close); } return; }
                        if (available != null) { available.ifPresent(lease -> active.birthLease.set(lease)); }
                    }
                    server.execute(() -> finishBirth(server, active, error));
                });
                return;
            }
            active.sourceReady = CubeSurvivalEdits.ready(server);
            NeptuneMod.LOGGER.info("Saved geographic cube source ready: initializationNanos={} identity={}", active.model.initializationNanos(), selection.definition().generatorFingerprint());
        } catch (IOException | RuntimeException failure) {
            active.sourceFailure = failure;
            NeptuneMod.LOGGER.error("Saved geographic cube source failed; refusing native fallback", failure);
        }
    }
    private static void finishBirth(MinecraftServer server, Active active, Throwable error) {
        var lease = active.birthLease.getAndSet(null);
        try {
            if (worlds.get(server) != active) { return; }
            if (error != null) { throw new java.util.concurrent.CompletionException(error); }
            if (lease == null || !lease.current()) { throw new IllegalStateException("Initial geographic spawn proof is unavailable"); }
            var candidate = active.model.spawn();
            int y = Math.addExact(lease.value().highestBlockingY(Math.floorMod(candidate.x(), 16), Math.floorMod(candidate.z(), 16)), 2);
            var position = new net.minecraft.util.math.BlockPos(candidate.x(), y, candidate.z());
            if (!active.selection.definition().containsBlock(position.getX(), y + 2, position.getZ())) { throw new IllegalStateException("Initial geographic spawn lacks build headroom"); }
            server.setSpawnPoint(net.minecraft.world.WorldProperties.SpawnPoint.create(World.OVERWORLD, position, 0, 0));
            server.getOverworld().getWorldBorder().setSize(Math.max(active.selection.definition().width(), active.selection.definition().length()));
            if (!server.saveAll(false, true, false)) { throw new IOException("Initial geographic world metadata did not save"); }
            active.selection.writeNew(server.getSavePath(WorldSavePath.ROOT));
            active.sourceReady = true;
            NeptuneMod.LOGGER.info("New geographic cube world ready: spawn={} boundsY={}..{} initializationNanos={}", position,
                active.selection.definition().minimumY(), active.selection.definition().maxYInclusive(), active.model.initializationNanos());
        } catch (IOException | RuntimeException failure) {
            active.sourceFailure = failure; NeptuneMod.LOGGER.error("Initial geographic world failed; refusing native spawn fallback", failure);
        } finally { if (lease != null) { lease.close(); } }
        if (worlds.get(server) == active) { advanceSource(server, active); }
    }
    /** Startup pumps owner tasks before normal server ticks; model completion must advance configuration there too. */
    private static void advanceSource(MinecraftServer server, Active active) {
        requireOwner(server); pollSource(server, active);
        if (active.repository != null && active.sky != null && !active.newborn && !active.sourceReady && active.sourceFailure == null) {
            try { active.sourceReady = CubeSurvivalEdits.ready(server); }
            catch (RuntimeException failure) { active.sourceFailure = failure; NeptuneMod.LOGGER.error("Inventory recovery source could not be initialized", failure); }
        }
        for (var entry : List.copyOf(configuring.entrySet())) {
            if (entry.getValue().server != server) { continue; }
            if (active.sourceFailure != null) {
                removeTicket(entry.getKey()); entry.getKey().disconnect(Text.literal("Neptune could not initialize this geographic cube dataset safely."));
            } else { completeConfiguration(entry.getKey(), entry.getValue()); }
        }
    }
    static boolean playerEditsSelected(MinecraftServer server) {
        var active = worlds.get(server);
        return active != null && active.selection.playerEdits() != null;
    }
    static void resumeSource(MinecraftServer server) {
        var active = worlds.get(server);
        if (active != null) { advanceSource(server, active); }
    }
    private static void closeModel(Active active) {
        java.util.concurrent.CompletableFuture<Void> cleanup = null;
        if (active.initializing != null && active.model == null) {
            cleanup = active.initializing.handle((model, failure) -> {
                if (model != null) { try { model.close(); } catch (IOException error) { throw new java.util.concurrent.CompletionException(error); } }
                return null;
            });
        }
        if (active.initializer != null) {
            active.initializer.shutdown();
            try {
                if (!active.initializer.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Geographic initializer still owns work; its accepted completion retains model cleanup");
                }
            } catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException("Interrupted while draining geographic initialization", failure); }
        }
        if (cleanup != null) { cleanup.join(); }
        if (active.model != null) { try { active.model.close(); } catch (IOException failure) { throw new IllegalStateException("Saved geographic model failed to close", failure); } }
    }
    private static void removeTicket(ServerConfigurationNetworkHandler handler) {
        Ticket ticket;
        synchronized (admissionGate) {
            ticket = configuring.remove(handler);
            if (ticket != null) {
                ticket.canceled = true;
                accepted.remove(ticket.connection, ticket);
                if (ticket.task != null) { spawnTasks.remove(ticket.task, ticket); }
            }
        }
        if (ticket != null) {
            ticket.server.execute(() -> {
                releasePreparation(ticket.active, ticket.preparation);
                var active = ticket.active;
                if (active.connection == ticket.connection) {
                    CubeActorHolds.clearServerActor(ticket.server, ticket.actor);
                    active.player = null; active.connection = null; active.admission = null; active.session = null; active.failed = false;
                }
            });
        }
    }
    public static boolean tickConfiguration(ServerConfigurationNetworkHandler handler) {
        var ticket = configuring.get(handler);
        if (ticket != null && System.nanoTime() >= ticket.deadline) {
            removeTicket(handler); handler.disconnect(Text.literal("Neptune cube configuration timed out."));
            return true;
        }
        return false;
    }
    /** Called on configuration networking threads; bind identity only, without world access. */
    public static void bindSpawnTask(PrepareSpawnTask task, MinecraftServer server, PlayerConfigEntry player, ClientConnection connection) {
        synchronized (admissionGate) {
            var ticket = accepted.get(connection);
            if (ticket == null) {
                if (worlds.containsKey(server)) { throw new IllegalStateException("Selected cube world has no acknowledged spawn identity"); }
                return;
            }
            if (ticket.canceled || !ticket.acknowledged || ticket.server != server || !ticket.actor.equals(player.id())
                || worlds.get(server) != ticket.active || ticket.task != null) {
                throw new IllegalStateException("Configuration spawn task differs from its acknowledged cube identity");
            }
            ticket.task = task; spawnTasks.put(task, ticket);
        }
    }
    /** Only parses immutable saved metadata; native player parsing/restoration still runs unchanged. */
    public static void inspectSavedData(PrepareSpawnTask task, Optional<NbtCompound> data) {
        var ticket = spawnTasks.get(task);
        if (ticket == null) { return; }
        if (data.isEmpty()) { ticket.newPlayer = true; return; }
        var position = CubeSavedSpawnMetadata.position(data.orElseThrow(), ticket.active.selection.definition());
        if (position.isEmpty()) { return; }
        synchronized (admissionGate) {
            if (ticket.canceled || spawnTasks.get(task) != ticket || worlds.get(ticket.server) != ticket.active) {
                throw new IllegalStateException("Saved cubic spawn was canceled during metadata inspection");
            }
            ((CubeSavedSpawnTask) task).neptune$selectIndependentSpawn();
            ticket.savedPosition = position.orElseThrow();
        }
    }
    /** Native no-save-position fallback only; existing saved and other-dimension positions keep their original path. */
    public static Optional<Vec3d> initialSpawn(PrepareSpawnTask task) {
        var ticket = spawnTasks.get(task);
        if (ticket == null || !ticket.newPlayer || ticket.active.selection.geography() == null) { return Optional.empty(); }
        requireOwner(ticket.server);
        var point = ticket.server.getSpawnPoint();
        if (!point.getDimension().equals(World.OVERWORLD)) { return Optional.empty(); }
        var block = point.getPos(); var position = new Vec3d(block.getX() + 0.5, block.getY(), block.getZ() + 0.5);
        synchronized (admissionGate) {
            if (ticket.canceled || !ticket.active.sourceReady || worlds.get(ticket.server) != ticket.active) { throw new IllegalStateException("New geographic spawn admission was canceled"); }
            ((CubeSavedSpawnTask) task).neptune$selectIndependentSpawn(); ticket.savedPosition = position;
        }
        return Optional.of(position);
    }
    public static boolean selectedSpawn(PrepareSpawnTask task, ServerWorld world, Vec3d position) {
        requireOwner(world.getServer());
        var ticket = spawnTasks.get(task);
        if (ticket == null) {
            if (((CubeSavedSpawnTask) task).neptune$independentSpawn()) { throw new IllegalStateException("Independent spawn was canceled before native stage completion"); }
            return false;
        }
        if (ticket.savedPosition == null) { return false; }
        if (ticket.canceled || !ticket.acknowledged || worlds.get(world.getServer()) != ticket.active
            || !world.getRegistryKey().equals(World.OVERWORLD) || !ticket.savedPosition.equals(position)
            || accepted.get(ticket.connection) != ticket) {
            throw new IllegalStateException("Saved cube spawn identity changed before preparation");
        }
        return true;
    }
    public static CubeSpawnPreparation prepareSpawn(PrepareSpawnTask task, ServerWorld world, Vec3d position) {
        if (!selectedSpawn(task, world, position)) { throw new IllegalStateException("Spawn task has no saved cube preparation selection"); }
        var ticket = spawnTasks.get(task);
        if (ticket.preparation == null) {
            var preparation = new CubeSpawnPreparation(world, ticket.active.repository, ticket.active.selection, position, ticket.deadline);
            ticket.preparation = preparation; ticket.active.preparations.add(preparation); ticket.active.lastPreparation = preparation;
        }
        return ticket.preparation;
    }
    private static void releasePreparation(Active active, CubeSpawnPreparation preparation) {
        if (preparation == null) { return; }
        preparation.close(); active.preparations.remove(preparation);
        if (active.admittedPreparation == preparation) { active.admittedPreparation = null; }
    }
    public static void admit(ClientConnection connection, ServerPlayerEntity player) {
        var server = player.getEntityWorld().getServer();
        if (!server.isOnThread()) { throw new IllegalStateException("Saved actor admission belongs to the server owner"); }
        var active = worlds.get(server);
        if (active == null) { return; }
        var ticket = accepted.get(connection);
        if (ticket == null || ticket.canceled || ticket.active != active || !ticket.actor.equals(player.getUuid())) { throw new IllegalStateException("Saved cubic actor has no acknowledged configuration admission"); }
        if (!player.getEntityWorld().getRegistryKey().equals(World.OVERWORLD)) { return; }
        if (active.player != null || player.isSleeping() || player.hasVehicle()
            || !active.selection.definition().containsBlock(player.getBlockX(), player.getBlockY(), player.getBlockZ())) {
            throw new IllegalStateException("Selected cubic bootstrap currently requires one awake unmounted in-bounds actor");
        }
        if (ticket.savedPosition != null) {
            if (ticket.preparation == null || !ticket.savedPosition.equals(player.getEntityPos())) {
                throw new IllegalStateException("Saved cubic actor differs from prepared startup support");
            }
            ticket.preparation.requireReady(); active.admittedPreparation = ticket.preparation;
        }
        var hold = CubeActorHolds.begin(player, ticket.token, ticket.token);
        active.player = player; active.connection = connection; active.deadline = Math.addExact(System.nanoTime(), active.selection.timeoutNanos());
        active.admission = new Admission(player.getUuid(), ticket.token,
            new CubeWorldSession.Target(player.getX(), player.getY(), player.getZ(), player.getYaw(), player.getPitch()), player.getVelocity(), player.fallDistance, player.age, hold);
    }
    public static void restoreMotion(ServerPlayerEntity player) {
        var active = worlds.get(player.getEntityWorld().getServer());
        if (active != null && active.player == player && active.admission != null) {
            player.setVelocity(active.admission.velocity()); player.fallDistance = active.admission.fallDistance();
        }
        var connection = ((CubeBootstrapConnectionAccess) player.networkHandler).neptune$bootstrapConnection();
        synchronized (admissionGate) {
            var ticket = accepted.get(connection);
            if (ticket == null) { return; }
            if (ticket.canceled || ticket.active != active || !ticket.actor.equals(player.getUuid())) {
                throw new IllegalStateException("Saved cube admission was canceled before native connection completed");
            }
            accepted.remove(connection, ticket);
            configuring.entrySet().removeIf(entry -> entry.getValue() == ticket);
            if (ticket.task != null) { spawnTasks.remove(ticket.task, ticket); }
        }
        if (active != null && active.selection.playerEdits() != null) {
            try {
                var items = CubeItemRuntime.of(player.getEntityWorld().getServer());
                if (items.isPresent()) { items.orElseThrow().admit(player); }
                CubeSurvivalEdits.of(player.getEntityWorld().getServer()).orElseThrow().admit(player);
                if (active.player == player) { active.inventoryReady = true; }
            }
            catch (IOException failure) {
                active.failed = true; NeptuneMod.LOGGER.error("Cannot recover saved cubic inventory safely; retaining its journal", failure);
                player.networkHandler.disconnect(Text.literal("Neptune could not recover the saved inventory safely. Its recovery record is retained; see the game log."));
            }
        }
    }
    static void replaced(ServerPlayerEntity oldPlayer, ServerPlayerEntity newPlayer, CubeWorldSession session) {
        var server = newPlayer.getEntityWorld().getServer(); requireOwner(server);
        var active = worlds.get(server);
        if (active == null || active.player == null || !active.player.getUuid().equals(oldPlayer.getUuid())
            || active.connection != ((CubeBootstrapConnectionAccess) newPlayer.networkHandler).neptune$bootstrapConnection()) { return; }
        active.player = newPlayer; active.session = session; active.failed = false;
        active.admission = null;
    }
    private static void tick(MinecraftServer server) {
        var active = worlds.get(server);
        if (active != null) { advanceSource(server, active); }
        if (active == null || active.player == null || active.session != null || active.failed || !active.player.getEntityWorld().getRegistryKey().equals(World.OVERWORLD)) { return; }
        if (active.selection.playerEdits() != null && !active.inventoryReady) { return; }
        if (System.nanoTime() >= active.deadline) {
            active.failed = true; active.player.networkHandler.disconnect(Text.literal("Neptune saved-player terrain admission timed out.")); return;
        }
        if (!ServerCubeStreams.ready(active.player)) { return; }
        try {
            var s = active.selection;
            active.session = new CubeWorldSession(server, active.player, active.repository, PalettesFactory.fromRegistryManager(server.getRegistryManager()),
                s.visual(), s.physics(), s.roles(), s.timeoutNanos(), active.sky == null ? null : new ServerCubeInterest.Sky(active.sky, s.geography().maximumSkyColumns()));
            var preparation = active.admittedPreparation;
            active.session.prepareBootstrap(active.admission.target(), active.admission.token(), active.admission.velocity())
                .whenComplete((position, failure) -> releasePreparation(active, preparation));
        } catch (RuntimeException failure) {
            active.failed = true;
            NeptuneMod.LOGGER.error("Saved cubic actor preparation failed", failure);
            active.player.networkHandler.disconnect(Text.literal("Neptune could not prepare the saved cubic actor safely."));
        }
    }
    public static Optional<Admission> admission(MinecraftServer server) { requireOwner(server); return Optional.ofNullable(worlds.get(server)).map(active -> active.admission); }
    public static Optional<CubeWorldSession> session(MinecraftServer server) { requireOwner(server); return Optional.ofNullable(worlds.get(server)).map(active -> active.session); }
    public static Optional<NativeCubeRepository> repository(MinecraftServer server) { requireOwner(server); return Optional.ofNullable(worlds.get(server)).map(active -> active.repository); }
    /** Borrow only while the world is open; expensive reference generation belongs on a bounded background worker. */
    public static Optional<NativeGeographicCubeGenerator> generator(MinecraftServer server) { requireOwner(server); return Optional.ofNullable(worlds.get(server)).map(active -> active.generator); }
    /** Borrowed world-owned cache; consumers release leases, never close the cache itself. */
    public static Optional<NativeCubeSkyCache> sky(MinecraftServer server) { requireOwner(server); return Optional.ofNullable(worlds.get(server)).map(active -> active.sky); }
    public static Optional<CubeSpawnPreparation.Metrics> spawnPreparation(MinecraftServer server) {
        requireOwner(server); var active = worlds.get(server);
        return active == null || active.lastPreparation == null ? Optional.empty() : Optional.of(active.lastPreparation.metrics());
    }
    public static ConfigurationMetrics configurationMetrics(MinecraftServer server) {
        requireOwner(server);
        synchronized (admissionGate) {
            var active = worlds.get(server);
            return new ConfigurationMetrics((int) configuring.values().stream().filter(ticket -> ticket.server == server).count(),
                (int) accepted.values().stream().filter(ticket -> ticket.server == server).count(),
                (int) spawnTasks.values().stream().filter(ticket -> ticket.server == server).count(), active == null ? 0 : active.preparations.size());
        }
    }
    private static void requireOwner(MinecraftServer server) { if (!server.isOnThread()) { throw new IllegalStateException("Saved cube lifecycle belongs to its server owner"); } }
}
