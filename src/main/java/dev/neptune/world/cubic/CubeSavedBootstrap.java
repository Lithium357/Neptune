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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerConfigurationNetworkHandler;
import net.minecraft.server.network.ServerPlayerConfigurationTask;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Explicit persisted-dataset bootstrap. This does not remove native configuration-stage column tickets. */
public final class CubeSavedBootstrap {
    private static final ServerPlayerConfigurationTask.Key KEY = new ServerPlayerConfigurationTask.Key("neptune:cubic-bootstrap-v1");
    private static final AtomicLong identifiers = new AtomicLong();
    private static final ConcurrentHashMap<MinecraftServer, Active> worlds = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ServerConfigurationNetworkHandler, Ticket> configuring = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ClientConnection, Ticket> accepted = new ConcurrentHashMap<>();
    private static final Object admissionGate = new Object();
    public record Admission(UUID actor, long token, CubeWorldSession.Target target, Vec3d velocity, double fallDistance, int age, CubeActorHolds.Hold hold) { }
    private static final class Active {
        final CubeBootstrapSelection selection;
        NativeCubeRepository repository;
        Admission admission;
        ServerPlayerEntity player;
        ClientConnection connection;
        CubeWorldSession session;
        boolean failed;
        long deadline;
        Active(CubeBootstrapSelection selection) { this.selection = selection; }
    }
    private static final class Ticket {
        final Active active;
        final long token = identifiers.incrementAndGet(), deadline;
        final UUID actor;
        final ClientConnection connection;
        volatile boolean acknowledged;
        Ticket(Active active, ServerConfigurationNetworkHandler handler) {
            this.active = active; actor = handler.getDebugProfile().id();
            connection = ((CubeBootstrapConnectionAccess) handler).neptune$bootstrapConnection();
            deadline = Math.addExact(System.nanoTime(), active.selection.timeoutNanos());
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
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            var active = worlds.get(server);
            if (active == null) { return; }
            var selection = active.selection;
            if (selection.definition().seed() != server.getOverworld().getSeed()) { throw new IllegalStateException("Cubic selection seed differs from its world"); }
            long budget = NeptuneMod.configuration().generation().systemBudgetMiB() * 1048576L;
            long charges = Math.addExact(Math.addExact(selection.residency().residentBytes(), selection.residency().workingBytes()),
                Math.addExact(selection.roles().visualBytes(), selection.roles().physicsBytes()));
            if (charges > budget) { throw new IllegalArgumentException("Selected cubic bootstrap budgets exceed configured system memory"); }
            try {
                active.repository = new NativeCubeRepository(CubeBootstrapSelection.directory(server.getSavePath(WorldSavePath.ROOT)), selection.definition(),
                    selection.diskBytes(), selection.residency(), PalettesFactory.fromRegistryManager(server.getRegistryManager()),
                    position -> { throw new IOException("Explicit existing-palette dataset has no saved cube at " + position + "; geographic cube generation is not selected"); });
            } catch (IOException failure) { throw new IllegalStateException("Cannot open selected cube dataset", failure); }
        });
        ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.register((handler, server) -> {
            var active = worlds.get(server);
            if (active == null) { return; }
            if (ServerConfigurationNetworking.isReconfiguring(handler) || !ServerConfigurationNetworking.canSend(handler, CubeBootstrapPayload.ID)) {
                handler.disconnect(Text.literal("This selected Neptune cube dataset requires its configuration protocol.")); return;
            }
            Ticket ticket;
            synchronized (admissionGate) {
                if (configuring.size() >= 16 || configuring.containsKey(handler)) { handler.disconnect(Text.literal("Neptune cube bootstrap admission is full.")); return; }
                ticket = new Ticket(active, handler); configuring.put(handler, ticket);
            }
            handler.addTask(new ServerPlayerConfigurationTask() {
                @Override public Key getKey() { return KEY; }
                @Override public void sendPacket(java.util.function.Consumer<net.minecraft.network.packet.Packet<?>> sender) {
                    sender.accept(ServerConfigurationNetworking.createS2CPacket(new CubeBootstrapPayload(ticket.token, ticket.actor, active.selection.definition())));
                }
            });
        });
        ServerConfigurationNetworking.registerGlobalReceiver(CubeBootstrapPayload.Receipt.ID, (payload, context) -> {
            var ticket = configuring.get(context.networkHandler());
            if (ticket == null || ticket.token != payload.token() || System.nanoTime() >= ticket.deadline) {
                context.networkHandler().disconnect(Text.literal("Neptune cube configuration receipt is stale or invalid.")); return;
            }
            if (ticket.acknowledged) { return; }
            ticket.acknowledged = true; accepted.put(ticket.connection, ticket);
            context.networkHandler().completeTask(KEY);
        });
        ServerConfigurationConnectionEvents.DISCONNECT.register((handler, server) -> removeTicket(handler));
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            var active = worlds.get(server);
            if (active != null && active.player != null && active.player.getUuid().equals(handler.player.getUuid())
                && active.connection == ((CubeBootstrapConnectionAccess) handler).neptune$bootstrapConnection()) {
                active.player = null; active.connection = null; active.admission = null; active.session = null; active.failed = false;
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(CubeSavedBootstrap::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var active = worlds.remove(server);
            configuring.entrySet().removeIf(entry -> {
                if (entry.getValue().active != active) { return false; }
                accepted.remove(entry.getValue().connection, entry.getValue()); return true;
            });
            if (active != null && active.repository != null) {
                try { active.repository.close(); } catch (IOException failure) { throw new IllegalStateException("Selected cube repository did not close safely", failure); }
            }
        });
    }
    private static void removeTicket(ServerConfigurationNetworkHandler handler) {
        var ticket = configuring.remove(handler);
        if (ticket != null) { accepted.remove(ticket.connection, ticket); }
    }
    public static void tickConfiguration(ServerConfigurationNetworkHandler handler) {
        var ticket = configuring.get(handler);
        if (ticket != null && System.nanoTime() >= ticket.deadline) {
            removeTicket(handler); handler.disconnect(Text.literal("Neptune cube configuration timed out."));
        }
    }
    public static void admit(ClientConnection connection, ServerPlayerEntity player) {
        var server = player.getEntityWorld().getServer();
        if (!server.isOnThread()) { throw new IllegalStateException("Saved actor admission belongs to the server owner"); }
        var active = worlds.get(server);
        if (active == null) { return; }
        var ticket = accepted.remove(connection);
        if (ticket == null || ticket.active != active || !ticket.actor.equals(player.getUuid())) { throw new IllegalStateException("Saved cubic actor has no acknowledged configuration admission"); }
        configuring.entrySet().removeIf(entry -> entry.getValue() == ticket);
        if (!player.getEntityWorld().getRegistryKey().equals(World.OVERWORLD)) { return; }
        if (active.player != null || player.isSleeping() || player.hasVehicle()
            || !active.selection.definition().containsBlock(player.getBlockX(), player.getBlockY(), player.getBlockZ())) {
            throw new IllegalStateException("Selected cubic bootstrap currently requires one awake unmounted in-bounds actor");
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
        if (active == null || active.player == null || active.session != null || active.failed || !active.player.getEntityWorld().getRegistryKey().equals(World.OVERWORLD)) { return; }
        if (System.nanoTime() >= active.deadline) {
            active.failed = true; active.player.networkHandler.disconnect(Text.literal("Neptune saved-player terrain admission timed out.")); return;
        }
        if (!ServerCubeStreams.ready(active.player)) { return; }
        try {
            var s = active.selection;
            active.session = new CubeWorldSession(server, active.player, active.repository, PalettesFactory.fromRegistryManager(server.getRegistryManager()),
                s.visual(), s.physics(), s.roles(), s.timeoutNanos());
            active.session.prepareBootstrap(active.admission.target(), active.admission.token(), active.admission.velocity());
        } catch (RuntimeException failure) {
            active.failed = true;
            NeptuneMod.LOGGER.error("Saved cubic actor preparation failed", failure);
            active.player.networkHandler.disconnect(Text.literal("Neptune could not prepare the saved cubic actor safely."));
        }
    }
    public static Optional<Admission> admission(MinecraftServer server) { requireOwner(server); return Optional.ofNullable(worlds.get(server)).map(active -> active.admission); }
    public static Optional<CubeWorldSession> session(MinecraftServer server) { requireOwner(server); return Optional.ofNullable(worlds.get(server)).map(active -> active.session); }
    public static Optional<NativeCubeRepository> repository(MinecraftServer server) { requireOwner(server); return Optional.ofNullable(worlds.get(server)).map(active -> active.repository); }
    private static void requireOwner(MinecraftServer server) { if (!server.isOnThread()) { throw new IllegalStateException("Saved cube lifecycle belongs to its server owner"); } }
}
