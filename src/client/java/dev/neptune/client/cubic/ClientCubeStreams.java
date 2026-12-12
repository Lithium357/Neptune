package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.network.cubic.CubeReadyPayload;
import dev.neptune.network.cubic.CubeReceiptPayload;
import dev.neptune.network.cubic.CubeStreamLimits;
import dev.neptune.network.cubic.CubeStreamPayload;
import dev.neptune.network.cubic.CubeStreamState;
import dev.neptune.network.cubic.CubeTransferCodec;
import dev.neptune.world.cubic.CubePaletteView;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientWorldEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.world.World;
import net.minecraft.world.chunk.PalettesFactory;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;

/** Owning-client-thread receiver for a separate palette scene; never installs Minecraft world chunks. */
public final class ClientCubeStreams {
    private record Queued(CubeStreamPayload payload, long bytes) { }
    private static final ArrayDeque<Queued> queue = new ArrayDeque<>();
    private static CubeStreamLimits limits;
    private static CubeStreamState<NativeCubeSnapshot> state;
    private static long queuedBytes, lifecycle;
    private static boolean ready, failed;

    private ClientCubeStreams() { }

    public static void initialize(CubeStreamLimits configuration) {
        if (state != null) { throw new IllegalStateException("Client cube streaming already initialized"); }
        limits = Objects.requireNonNull(configuration, "Client cube stream limits");
        state = new CubeStreamState<>(limits.maximumResidentCubes(), limits.maximumResidentBytes(), NativeCubeSnapshot::estimatedResidentBytes);
        if (!ClientPlayNetworking.registerGlobalReceiver(CubeStreamPayload.ID, (payload, context) -> enqueue(payload))) {
            throw new IllegalStateException("Client cube stream receiver already registered");
        }
        ClientTickEvents.END_CLIENT_TICK.register(ClientCubeStreams::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> { dev.neptune.world.cubic.CubeWorldAuthority.detachClientWorldsExcept(null); reset(); });
        ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register((client, world) -> { dev.neptune.world.cubic.CubeWorldAuthority.detachClientWorldsExcept(world); reset(); });
    }

    /** Called only from owning-client-thread lifecycle hooks or its controller. */
    public static void reset() {
        CubeMeshScheduler.reset();
        CubeSceneRenderer.clear();
        queue.clear(); queuedBytes = 0; ready = false; failed = false;
        lifecycle++;
        if (state != null) { state.reset(); }
    }

    public static CubeStreamState<NativeCubeSnapshot> state() {
        if (state == null) { throw new IllegalStateException("Client cube streaming is not initialized"); }
        return state;
    }

    public static Optional<CubePaletteView> view() {
        var current = state();
        if (!current.active()) { return Optional.empty(); }
        long sceneLifecycle = lifecycle, sceneSession = current.session();
        return Optional.of(new CubePaletteView(current.definition(), position ->
            lifecycle == sceneLifecycle && current.active() && current.session() == sceneSession
                ? current.get(position) : Optional.empty()));
    }

    private static void enqueue(CubeStreamPayload payload) {
        if (failed) { receipt(payload, false, "Cube scene is closed after an earlier stream failure"); return; }
        long bytes = payload instanceof CubeStreamPayload.Data data ? 128L + data.wireBytes() : 1024L;
        if (payload instanceof CubeStreamPayload.Begin begin) {
            bytes += 2L * begin.dimension().toString().length() + 2L * begin.definition().generatorFingerprint().length();
        }
        if (queue.size() >= limits.maximumPendingMessages() || bytes > limits.maximumPendingBytes() - queuedBytes) {
            failClosed(payload, "Client cube pending message budget is full");
            return;
        }
        queue.addLast(new Queued(payload, bytes)); queuedBytes += bytes;
    }

    private static void tick(MinecraftClient client) {
        if (client.getNetworkHandler() == null || client.world == null || failed) { return; }
        if (!ready && client.world.getRegistryKey().equals(World.OVERWORLD)
            && ClientPlayNetworking.canSend(CubeReadyPayload.ID)) {
            ClientPlayNetworking.send(new CubeReadyPayload(CubeStreamPayload.PROTOCOL, limits.maximumPendingMessages(),
                limits.maximumResidentCubes(), limits.maximumResidentBytes()));
            ready = true;
        }
        long started = System.nanoTime();
        for (int processed = 0; processed < limits.messagesPerTick() && !queue.isEmpty(); processed++) {
            if (processed > 0 && System.nanoTime() - started >= limits.decodeBudgetNanos()) { break; }
            var next = queue.removeFirst(); queuedBytes -= next.bytes();
            try { apply(client, next.payload()); }
            catch (Exception malformed) {
                failClosed(next.payload(), "Cannot apply cube stream: " + malformed.getMessage());
                break;
            }
        }
    }

    private static void apply(MinecraftClient client, CubeStreamPayload payload) throws Exception {
        if (payload instanceof CubeStreamPayload.Begin begin) {
            if (begin.session() < state.session()) { receipt(payload, false, "Stale cube session"); return; }
            if (begin.sequence() != 0 || !begin.dimension().equals(World.OVERWORLD.getValue())
                || !begin.dimension().equals(client.world.getRegistryKey().getValue())) {
                throw new IllegalArgumentException("Cube session must begin at sequence zero in the current Overworld");
            }
            boolean applied = state.begin(begin.dimension().toString(), begin.session(), begin.definition());
            if (applied) { CubeMeshScheduler.reset(); CubeSceneRenderer.clear(); }
            receipt(payload, applied || duplicate(payload), applied ? "Session opened" : "Stale or duplicate session");
        } else {
            if (payload.session() != state.session()) { receipt(payload, false, "Stale cube session"); return; }
            if (payload.sequence() <= state.lastSequence()) { receipt(payload, true, "Duplicate already applied"); return; }
            if (!state.active()) { receipt(payload, false, "Cube scene is not active"); return; }
            if (payload.sequence() != state.lastSequence() + 1) { throw new IllegalStateException("Gap in cube stream sequence"); }
            if (!state.dimension().equals(client.world.getRegistryKey().getValue().toString())) {
                throw new IllegalStateException("Cube stream dimension differs from current client world");
            }
            boolean applied;
            if (payload instanceof CubeStreamPayload.Data data) {
                if (!state.definition().contains(data.position())) { throw new IllegalArgumentException("Cube is outside stream bounds"); }
                var palettes = PalettesFactory.fromRegistryManager(client.getNetworkHandler().getRegistryManager());
                var snapshot = CubeTransferCodec.decode(data, palettes);
                applied = state.put(data.session(), data.sequence(), data.position(), snapshot);
                if (applied) {
                    var authority = dev.neptune.world.cubic.CubeWorldAuthority.of(client.world);
                    if (authority != null) { authority.updated(snapshot, state.definition()); }
                    CubeMeshScheduler.changed(data.position());
                }
            } else if (payload instanceof CubeStreamPayload.Forget forget) {
                applied = state.forget(forget.session(), forget.sequence(), forget.position());
                if (applied) { CubeMeshScheduler.changed(forget.position()); }
            } else if (payload instanceof CubeStreamPayload.End end) {
                applied = state.end(end.session(), end.sequence());
                if (applied) { CubeMeshScheduler.reset(); CubeSceneRenderer.clear(); }
            } else { throw new IllegalArgumentException("Unknown cube stream operation"); }
            receipt(payload, applied, applied ? "Applied" : "Stale cube operation");
        }
    }

    private static boolean duplicate(CubeStreamPayload payload) {
        return payload.session() == state.session() && payload.sequence() <= state.lastSequence();
    }

    private static void failClosed(CubeStreamPayload rejected, String reason) {
        failed = true;
        CubeMeshScheduler.reset();
        CubeSceneRenderer.clear();
        state.reset();
        receipt(rejected, false, reason);
        while (!queue.isEmpty()) { receipt(queue.removeFirst().payload(), false, "Cube scene closed after stream failure"); }
        queuedBytes = 0;
        NeptuneMod.LOGGER.warn("Independent client cube scene rejected a stream: {}", reason);
    }

    private static void receipt(CubeStreamPayload payload, boolean accepted, String reason) {
        if (!ClientPlayNetworking.canSend(CubeReceiptPayload.ID)) {
            NeptuneMod.LOGGER.warn("Cannot acknowledge independent cube stream session={} sequence={}: {}", payload.session(), payload.sequence(), reason);
            return;
        }
        String bounded = reason == null ? "Rejected" : reason.substring(0, Math.min(256, reason.length()));
        ClientPlayNetworking.send(new CubeReceiptPayload(payload.session(), payload.sequence(), accepted, bounded));
    }
}
