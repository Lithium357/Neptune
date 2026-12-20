package dev.neptune.network.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import dev.neptune.mixin.CubeBootstrapConnectionAccess;
import dev.neptune.mixin.CubeConnectionChannelAccess;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.Packet;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.world.World;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongFunction;

/** Owning-server-thread control with bounded background encoding and application receipts. */
public final class ServerCubeStreams {
    public static final class CapacityException extends IOException {
        public CapacityException(String message) { super(message); }
    }
    public static final class LifecycleException extends IOException {
        public LifecycleException(String message) { super(message); }
    }
    private record Connection(CubeReadyPayload ready) { }
    private static final class Charge {
        private final long bytes;
        private final AtomicInteger owners = new AtomicInteger(2);
        private final AtomicBoolean deliveryReleased = new AtomicBoolean(), workReleased = new AtomicBoolean();
        Charge(long bytes) { this.bytes = bytes; }
        void releaseDelivery() { release(deliveryReleased); }
        void releaseWork() { release(workReleased); }
        private void release(AtomicBoolean released) {
            if (released.compareAndSet(false, true) && owners.decrementAndGet() == 0) {
                if (pendingBytes.addAndGet(-bytes) == 0) { synchronized (chargeGate) { chargeGate.notifyAll(); } }
            }
        }
    }
    private static final class Pending {
        final CompletableFuture<Void> future;
        final Charge charge;
        final long deadline;
        final boolean end;
        EncodeTask task;
        volatile boolean sent;
        Pending(CompletableFuture<Void> future, Charge charge, long deadline, boolean end) {
            this.future = future; this.charge = charge; this.deadline = deadline; this.end = end;
        }
    }
    public record Metrics(int readyConnections, int outstandingMessages, long chargedPendingBytes, long sentWireBytes, long acknowledgedMessages) { }
    private static final Map<ServerPlayerEntity, Connection> connections = new IdentityHashMap<>();
    private static final Map<ServerPlayerEntity, Session> sessions = new IdentityHashMap<>();
    private static final AtomicLong identifiers = new AtomicLong();
    private static ThreadPoolExecutor encoder;
    private static CubeStreamLimits limits;
    private static final AtomicLong pendingBytes = new AtomicLong();
    private static final Object chargeGate = new Object();
    private static final AtomicLong sentWireBytes = new AtomicLong();
    private static long acknowledgments;
    private static boolean initialized;

    private ServerCubeStreams() { }
    public static void initialize(CubeStreamLimits configuration) {
        if (initialized) { throw new IllegalStateException("Server cube streaming already initialized"); }
        initialized = true; limits = configuration;
        PayloadTypeRegistry.playS2C().register(CubeStreamPayload.ID, CubeStreamPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(CubeRespawnPayload.ID, CubeRespawnPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(CubeReadyPayload.ID, CubeReadyPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(CubeReceiptPayload.ID, CubeReceiptPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(CubeReadyPayload.ID, (payload, context) -> {
            if (payload.protocol() == CubeStreamPayload.PROTOCOL) {
                var previous = connections.get(context.player());
                var current = sessions.get(context.player());
                if (current != null && previous != null && !previous.ready().equals(payload)) {
                    current.fail(new IOException("Client changed cube capabilities during an active session"));
                }
                connections.put(context.player(), new Connection(payload));
            }
            else {
                drop(context.player(), new IOException("Cube stream protocol mismatch"));
                NeptuneMod.LOGGER.warn("Cube stream protocol mismatch: client={}, server={}", payload.protocol(), CubeStreamPayload.PROTOCOL);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(CubeReceiptPayload.ID, (payload, context) -> {
            var session = sessions.get(context.player());
            if (session != null && session.id == payload.session()) { session.receipt(payload); }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> drop(handler.player, "Cube stream connection disconnected"));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            var connection = connections.remove(oldPlayer);
            if (connection != null) { connections.put(newPlayer, connection); }
            var session = sessions.remove(oldPlayer);
            if (session != null) {
                session.player = newPlayer;
                sessions.put(newPlayer, session);
            }
            if (!oldPlayer.getEntityWorld().getRegistryKey().equals(newPlayer.getEntityWorld().getRegistryKey())) {
                drop(newPlayer, "Cube stream respawn changed world");
            }
        });
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> drop(player, "Cube stream world changed"));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            long now = System.nanoTime();
            for (var session : java.util.List.copyOf(sessions.values())) {
                if (session.pending.values().stream().anyMatch(delivery -> now >= delivery.deadline)) {
                    session.fail(new IOException("Cube application receipt timed out"));
                }
            }
        });
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            if (encoder != null && !encoder.isTerminated()) { throw new IllegalStateException("Previous cube encoder has not stopped"); }
            if (pendingBytes.get() != 0) { throw new IllegalStateException("Previous cube encoding reservations have not been released"); }
            connections.clear(); sessions.clear(); sentWireBytes.set(0); acknowledgments = 0;
            encoder = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(limits.maximumPendingMessages()),
                task -> { var thread = new Thread(task, "neptune-cube-encode"); thread.setDaemon(true); return thread; }, new ThreadPoolExecutor.AbortPolicy());
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (var session : java.util.List.copyOf(sessions.values())) { session.fail(new LifecycleException("Cube stream server stopped")); }
            connections.clear();
            if (encoder != null) {
                for (var task : encoder.shutdownNow()) { ((EncodeTask) task).cancel(); }
                try {
                    if (!encoder.awaitTermination(5, TimeUnit.SECONDS)) { NeptuneMod.LOGGER.error("Cube encoder did not stop within shutdown budget"); }
                } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            synchronized (chargeGate) {
                while (pendingBytes.get() != 0) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) { NeptuneMod.LOGGER.error("Cube packet ownership did not drain within shutdown budget: {} bytes", pendingBytes.get()); break; }
                    try { TimeUnit.NANOSECONDS.timedWait(chargeGate, remaining); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
                }
            }
        });
    }
    private static void drop(ServerPlayerEntity player, String reason) {
        drop(player, new LifecycleException(reason));
    }
    private static void drop(ServerPlayerEntity player, Throwable reason) {
        connections.remove(player);
        var session = sessions.get(player);
        if (session != null) { session.fail(reason); }
    }
    public static boolean ready(ServerPlayerEntity player) {
        return connections.containsKey(player) && ServerPlayNetworking.canSend(player, CubeStreamPayload.ID);
    }
    public static Session open(MinecraftServer server, ServerPlayerEntity player, Identifier dimension, CubeWorldDefinition definition) {
        requireThread(server);
        if (!dimension.equals(World.OVERWORLD.getValue())) { throw new IllegalArgumentException("Neptune cube streaming only targets the Overworld"); }
        if (player.getEntityWorld().getServer() != server || !player.getEntityWorld().getRegistryKey().getValue().equals(dimension)) {
            throw new IllegalArgumentException("Cube stream player must belong to the current server and requested world");
        }
        if (!ready(player) || encoder == null || encoder.isShutdown()) { throw new IllegalStateException("Client has not negotiated cube stream support"); }
        var old = sessions.get(player);
        if (old != null && old.physicsUsed) { requireSafeActorHandoff(player); }
        if (old != null) { old.fail(new LifecycleException("Cube stream replaced by a new session")); }
        long id = identifiers.incrementAndGet();
        if (id <= 0) { throw new IllegalStateException("Cube stream session IDs exhausted"); }
        var session = new Session(server, player, dimension, definition, id);
        sessions.put(player, session);
        session.opened = session.enqueue(sequence -> new CubeStreamPayload.Begin(id, sequence, dimension, definition), 1024, false, 0);
        if (session.opened.isCompletedExceptionally()) { session.fail(new IOException("Cube stream begin could not be admitted")); }
        return session;
    }
    private static void requireSafeActorHandoff(ServerPlayerEntity player) {
        var authority = dev.neptune.world.cubic.CubeWorldAuthority.of(player.getEntityWorld());
        if (authority != null && authority.participates(player) && authority.touches(player.getBoundingBox(), net.minecraft.util.math.Vec3d.ZERO)) {
            throw new IllegalStateException("Move the actor to prepared support before replacing or ending its cube session");
        }
    }
    private static void requireThread(MinecraftServer server) {
        if (!server.isOnThread()) { throw new IllegalStateException("Cube stream control belongs to the server thread"); }
    }
    public static Metrics metrics() {
        return new Metrics(connections.size(), sessions.values().stream().mapToInt(session -> session.pending.size()).sum(), pendingBytes.get(), sentWireBytes.get(), acknowledgments);
    }

    /** Owns captured inputs through encoding, then the encoded payload through owning-thread send/discard. */
    private static final class EncodeTask implements Runnable {
        private final Session owner;
        private final long sequence;
        private final Pending delivery;
        private LongFunction<CubeStreamPayload> build;
        private CubeStreamPayload payload;
        private boolean cancelled, encoding, delivering, networkOwned;

        EncodeTask(Session owner, long sequence, Pending delivery, LongFunction<CubeStreamPayload> build) {
            this.owner = owner; this.sequence = sequence; this.delivery = delivery; this.build = build;
        }
        void cancel() {
            synchronized (this) {
                cancelled = true; build = null; payload = null;
                // A running encoder/send may still hold its local inputs; that owner releases them itself.
                if (!encoding && !delivering && !networkOwned) { delivery.charge.releaseWork(); }
            }
        }
        @Override public void run() {
            LongFunction<CubeStreamPayload> input;
            synchronized (this) {
                if (cancelled) { return; }
                input = build; build = null; encoding = true;
            }
            CubeStreamPayload encoded = null;
            Throwable failure = null;
            try { encoded = input.apply(sequence); }
            catch (Throwable caught) { failure = caught; }
            finally { input = null; }
            synchronized (this) {
                encoding = false;
                if (failure != null || cancelled || owner.closed) {
                    encoded = null; cancelled = true; delivery.charge.releaseWork();
                } else { payload = encoded; encoded = null; }
            }
            if (failure != null) {
                reportFailure(failure);
                if (failure instanceof Error error) { throw error; }
                return;
            }
            synchronized (this) { if (cancelled) { return; } }
            try { owner.server.execute(this::deliver); }
            catch (RuntimeException rejected) { cancel(); reportFailure(rejected); }
        }
        private void deliver() {
            requireThread(owner.server);
            CubeStreamPayload sending;
            synchronized (this) {
                if (cancelled) { return; }
                if (owner.closed) { cancel(); return; }
                delivering = true; networkOwned = true; sending = payload; payload = null;
            }
            boolean submitted = false;
            try {
                var sender = ServerPlayNetworking.getSender(owner.player);
                var connection = ((CubeBootstrapConnectionAccess) owner.player.networkHandler).neptune$bootstrapConnection();
                var channel = ((CubeConnectionChannelAccess) connection).neptune$cubeChannel();
                if (channel == null) { throw new IllegalStateException("Cube packet has no established network channel"); }
                var packet = ServerPlayNetworking.createS2CPacket(sending);
                long wireBytes = sending instanceof CubeStreamPayload.Data data ? data.wireBytes() : sending instanceof CubeStreamPayload.Sky ? 1032 : 0;
                channel.eventLoop().execute(() -> writeOnNetworkThread(sender, connection, packet, wireBytes));
                submitted = true;
            } catch (RuntimeException failure) { owner.fail(failure); }
            finally {
                sending = null;
                synchronized (this) {
                    delivering = false;
                    if (!submitted) { networkOwned = false; }
                    if (!networkOwned) { delivery.charge.releaseWork(); }
                }
            }
        }
        private void writeOnNetworkThread(PacketSender sender, ClientConnection connection, Packet<?> packet, long wireBytes) {
            synchronized (this) {
                if (cancelled || owner.closed || !connection.isOpen()) {
                    packet = null; networkOwned = false;
                    if (!delivering) { delivery.charge.releaseWork(); }
                    if (!cancelled && !owner.closed) { reportFailure(new LifecycleException("Cube packet connection closed before network submission")); }
                    return;
                }
                // The channel's event loop serializes this check with close. Native send must not queue onto a closed connection.
                delivery.sent = true;
            }
            try {
                sentWireBytes.addAndGet(wireBytes);
                sender.sendPacket(packet, future -> {
                    synchronized (this) {
                        networkOwned = false;
                        if (!delivering) { delivery.charge.releaseWork(); }
                    }
                    if (!future.isSuccess()) { reportFailure(new IOException("Cube packet write failed", future.cause())); }
                });
            } catch (RuntimeException | Error failure) {
                synchronized (this) {
                    networkOwned = false;
                    if (!delivering) { delivery.charge.releaseWork(); }
                }
                reportFailure(failure);
                if (failure instanceof Error error) { throw error; }
            }
        }
        private void reportFailure(Throwable failure) {
            if (owner.closed) { return; }
            try { owner.server.execute(() -> owner.fail(failure)); }
            catch (RuntimeException stopped) {
                // The owning server cannot run cleanup now; stopping lifecycle also fails delivery ownership.
                delivery.future.completeExceptionally(failure);
                NeptuneMod.LOGGER.error("Cube encoder could not report failure to its owning server", stopped);
            }
        }
    }

    public static final class Session {
        private final MinecraftServer server;
        private ServerPlayerEntity player;
        private final Identifier dimension;
        private final CubeWorldDefinition definition;
        private final long id;
        private final LinkedHashMap<Long, Pending> pending = new LinkedHashMap<>();
        private CompletableFuture<Void> opened;
        private long nextSequence;
        private volatile boolean closed;
        private boolean ending, physicsUsed;
        private Throwable failure;
        private Session(MinecraftServer server, ServerPlayerEntity player, Identifier dimension, CubeWorldDefinition definition, long id) {
            this.server = server; this.player = player; this.dimension = dimension; this.definition = definition; this.id = id;
        }
        public long id() { return id; }
        public CompletableFuture<Void> render(CubePosition center, int horizontal, int vertical, boolean following) {
            requireThread(server);
            if (!definition.contains(center)) { throw new IllegalArgumentException("Render center outside session"); }
            return enqueue(sequence -> new CubeStreamPayload.Render(id, sequence, center, horizontal, vertical, following), 1024, false, -1);
        }
        /** Caller must order invalidation before admitting a mutable footprint edit, then send fresh proofs after palettes. */
        public CompletableFuture<Void> forgetSky(int x, int z) {
            requireThread(server);
            if (!definition.contains(new CubePosition(x, Math.floorDiv(definition.minimumY(), 16), z))) {
                throw new IllegalArgumentException("Sky footprint outside session bounds");
            }
            return enqueue(sequence -> new CubeStreamPayload.ForgetSky(id, sequence, x, z), 1024, false, -1);
        }
        public CompletableFuture<Void> sendSky(dev.neptune.world.cubic.NativeCubeSkyColumns source,
                                                dev.neptune.world.cubic.NativeCubeSkyColumns.Certificate certificate) {
            requireThread(server);
            if (!definition.equals(source.definition()) || !source.current(certificate)) {
                return CompletableFuture.failedFuture(new IOException("Sky proof no longer belongs to current session geometry"));
            }
            // The captured source/proof remain charged until encoder and delivery ownership both finish.
            return enqueue(sequence -> {
                if (!source.current(certificate)) { throw new IllegalStateException("Sky proof retired before encoding"); }
                int[] heights = new int[256];
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) { heights[z * 16 + x] = certificate.highestBlockingY(x, z); }
                }
                var column = new dev.neptune.cubic.CubeSkyColumn(certificate.cubeX(), certificate.cubeZ(), heights);
                column.validate(definition);
                return new CubeStreamPayload.Sky(id, sequence, column);
            }, Math.addExact(certificate.residentBytes(), 8192), false, -1);
        }
        public CompletableFuture<Void> opened() { return opened; }
        public CompletableFuture<Void> control(CubeStreamPayload.ActorControl.Action action, long transition, double x, double y, double z) {
            requireThread(server);
            java.util.Objects.requireNonNull(action);
            var actor = player.getUuid();
            return enqueue(sequence -> new CubeStreamPayload.ActorControl(id, sequence, actor, transition, action, x, y, z), 1024, false, -1);
        }
        public ServerPlayerEntity player() { requireThread(server); return player; }
        public CubeReadyPayload clientCapabilities() {
            requireThread(server);
            var connection = connections.get(player);
            if (connection == null) { throw new IllegalStateException("Cube stream connection is no longer ready"); }
            return connection.ready();
        }
        public java.util.Optional<Throwable> failure() { requireThread(server); return java.util.Optional.ofNullable(failure); }
        public void abort(Throwable reason) { fail(java.util.Objects.requireNonNull(reason)); }
        public CompletableFuture<Void> send(NativeCubeSnapshot snapshot, PalettesFactory palettes) {
            return send(snapshot, palettes, dev.neptune.cubic.CubeRole.VISUAL);
        }
        public CompletableFuture<Void> send(NativeCubeSnapshot snapshot, PalettesFactory palettes, dev.neptune.cubic.CubeRole role) {
            requireThread(server);
            java.util.Objects.requireNonNull(role, "Cube stream role");
            if (snapshot.format() == NativeCubeSnapshot.BLOCK_ENTITY_FORMAT) { throw new IllegalArgumentException("Project private component data on the owner before stream admission"); }
            if (!definition.contains(snapshot.position())) { throw new IllegalArgumentException("Streamed cube is outside session bounds"); }
            long charge = Math.addExact(snapshot.estimatedResidentBytes(), CubeTransferCodec.MAXIMUM_WIRE_BYTES + 1024L);
            var result = enqueue(sequence -> {
                try { return CubeTransferCodec.encode(id, sequence, snapshot, palettes, role); }
                catch (IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
            }, charge, false, -1);
            if (role == dev.neptune.cubic.CubeRole.PHYSICS && !result.isCompletedExceptionally()) { physicsUsed = true; }
            return result;
        }
        public CompletableFuture<Void> forget(CubePosition position) {
            return forget(position, dev.neptune.cubic.CubeRole.VISUAL);
        }
        public CompletableFuture<Void> forget(CubePosition position, dev.neptune.cubic.CubeRole role) {
            requireThread(server);
            java.util.Objects.requireNonNull(role, "Cube stream role");
            if (!definition.contains(position)) { throw new IllegalArgumentException("Forgotten cube is outside session bounds"); }
            if (role == dev.neptune.cubic.CubeRole.PHYSICS) {
                var authority = dev.neptune.world.cubic.CubeWorldAuthority.of(player.getEntityWorld());
                if (authority != null && authority.participates(player) && authority.touches(player.getBoundingBox(), net.minecraft.util.math.Vec3d.ZERO)) {
                    var box = player.getBoundingBox();
                    var required = dev.neptune.cubic.CubeReadinessWindow.required(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ,
                        0, 0, 0, player.getStepHeight(), 512);
                    if (required.isEmpty() || required.get().contains(position)) {
                        return CompletableFuture.failedFuture(new CapacityException("Current actor support cannot be forgotten before handoff"));
                    }
                }
            }
            return enqueue(sequence -> new CubeStreamPayload.Forget(id, sequence, position, role), 1024, false, -1);
        }
        public CompletableFuture<Void> end() {
            requireThread(server);
            if (physicsUsed) { requireSafeActorHandoff(player); }
            var result = enqueue(sequence -> new CubeStreamPayload.End(id, sequence), 1024, true, -1);
            if (!result.isCompletedExceptionally()) { ending = true; }
            return result;
        }
        private CompletableFuture<Void> enqueue(LongFunction<CubeStreamPayload> build, long charge, boolean end, long initialSequence) {
            requireThread(server);
            if (closed || ending) { return CompletableFuture.failedFuture(new IOException("Cube stream is closed")); }
            var connection = connections.get(player);
            if (connection == null) { return CompletableFuture.failedFuture(new IOException("Cube stream connection is not ready")); }
            if (pending.size() >= Math.min(limits.maximumInFlight(), connection.ready().maximumPendingMessages())
                || charge > limits.maximumPendingBytes() - pendingBytes.get()) {
                return CompletableFuture.failedFuture(new CapacityException("Cube stream outstanding delivery budget is full"));
            }
            long sequence = initialSequence == 0 ? 0 : nextSequence;
            if (sequence == Long.MAX_VALUE) { return CompletableFuture.failedFuture(new IOException("Cube stream sequence exhausted")); }
            var result = new CompletableFuture<Void>();
            var delivery = new Pending(result, new Charge(charge), System.nanoTime() + limits.receiptTimeoutNanos(), end);
            var task = new EncodeTask(this, sequence, delivery, build);
            delivery.task = task;
            pending.put(sequence, delivery);
            pendingBytes.addAndGet(charge);
            try {
                encoder.execute(task);
            } catch (RuntimeException rejected) {
                pending.remove(sequence); task.cancel(); delivery.charge.releaseDelivery();
                if (rejected instanceof java.util.concurrent.RejectedExecutionException && !encoder.isShutdown()) {
                    var capacity = new CapacityException("Cube encoder queue is full"); capacity.initCause(rejected);
                    return CompletableFuture.failedFuture(capacity);
                }
                return CompletableFuture.failedFuture(rejected);
            }
            nextSequence = sequence + 1;
            return result;
        }
        private void receipt(CubeReceiptPayload receipt) {
            requireThread(server);
            var delivery = pending.get(receipt.sequence());
            if (delivery == null) { return; }
            if (pending.keySet().iterator().next() != receipt.sequence()) {
                fail(new IOException("Client acknowledged cube deliveries out of order"));
                return;
            }
            if (!delivery.sent) { fail(new IOException("Client acknowledged an unsent cube delivery")); return; }
            if (!receipt.accepted()) { fail(new IOException("Client rejected cube delivery: " + receipt.reason())); return; }
            pending.remove(receipt.sequence()); delivery.charge.releaseDelivery(); acknowledgments++;
            if (delivery.end) { closed = true; sessions.remove(player, this); }
            delivery.future.complete(null);
        }
        private void fail(Throwable reason) {
            requireThread(server);
            if (closed) { return; }
            failure = reason;
            closed = true;
            sessions.remove(player, this);
            var abandoned = java.util.List.copyOf(pending.values()); pending.clear();
            for (var delivery : abandoned) {
                delivery.task.cancel();
                if (encoder != null) { encoder.remove(delivery.task); }
                delivery.charge.releaseDelivery();
            }
            for (var delivery : abandoned) { delivery.future.completeExceptionally(reason); }
        }
    }
}
