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
    private static CubeMeshScheduler streamedMeshes;
    public static java.util.Optional<CubeMeshScheduler.Metrics> meshMetrics() {
        com.mojang.blaze3d.systems.RenderSystem.assertOnRenderThread();
        return streamedMeshes == null ? java.util.Optional.empty() : java.util.Optional.of(streamedMeshes.metrics());
    }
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
        if (!ClientPlayNetworking.registerGlobalReceiver(dev.neptune.network.cubic.CubeRespawnPayload.ID, (payload, context) -> {
            try { ClientCubeActorControl.fenceReplacement(context.client(), payload); }
            catch (RuntimeException failure) {
                NeptuneMod.LOGGER.error("Client rejected a cubic player replacement fence", failure);
                context.responseSender().disconnect(net.minecraft.text.Text.literal("Neptune could not prepare the replacement player safely."));
            }
        })) { throw new IllegalStateException("Client replacement receiver already registered"); }
        ClientTickEvents.END_CLIENT_TICK.register(ClientCubeStreams::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> { dev.neptune.world.cubic.CubeActorHolds.clearClientWorldsExcept(null); dev.neptune.world.cubic.CubeWorldAuthority.detachClientWorldsExcept(null); reset(); });
        ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register((client, world) -> { dev.neptune.world.cubic.CubeActorHolds.clearClientWorldsExcept(world); dev.neptune.world.cubic.CubeWorldAuthority.detachClientWorldsExcept(world); reset(); });
    }

    /** Called only from owning-client-thread lifecycle hooks or its controller. */
    public static void reset() {
        streamedMeshes = null;
        ClientCubeActorControl.reset();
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
        return view(dev.neptune.cubic.CubeRole.VISUAL);
    }
    public static Optional<CubePaletteView> view(dev.neptune.cubic.CubeRole role) {
        Objects.requireNonNull(role);
        var current = state();
        if (!current.active()) { return Optional.empty(); }
        long sceneLifecycle = lifecycle, sceneSession = current.session();
        return Optional.of(new CubePaletteView(current.definition(), position ->
            lifecycle == sceneLifecycle && current.active() && current.session() == sceneSession
                ? current.get(role, position) : Optional.empty()));
    }
    /** Borrowed active physics-role view; the scene controller owns delivery/retirement and must hand actors off before End. */
    public static dev.neptune.world.cubic.CubeWorldAuthority.Source physicsSource() {
        var current = state();
        if (!current.active()) { throw new IllegalStateException("No active physics scene"); }
        long sceneLifecycle = lifecycle, sceneSession = current.session(); var owner = Thread.currentThread();
        return new dev.neptune.world.cubic.CubeWorldAuthority.Source() {
            private volatile boolean released;
            @Override public Optional<NativeCubeSnapshot> get(dev.neptune.cubic.CubePosition position) {
                return !released && lifecycle == sceneLifecycle && current.active() && current.session() == sceneSession
                    ? current.get(dev.neptune.cubic.CubeRole.PHYSICS, position) : Optional.empty();
            }
            @Override public java.util.Set<dev.neptune.cubic.CubePosition> positions() {
                return !released && lifecycle == sceneLifecycle && current.active() && current.session() == sceneSession
                    ? current.positions(dev.neptune.cubic.CubeRole.PHYSICS) : java.util.Set.of();
            }
            @Override public void close() {
                if (Thread.currentThread() != owner) { throw new IllegalStateException("Physics view lifecycle belongs to its client owner"); }
                released = true;
            }
        };
    }

    private static void enqueue(CubeStreamPayload payload) {
        if (failed) { receipt(payload, false, "Cube scene is closed after an earlier stream failure"); return; }
        long bytes = payload instanceof CubeStreamPayload.Data data ? 128L + data.wireBytes()
            : payload instanceof CubeStreamPayload.Sky ? 4096L : 1024L;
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
        if (client.getNetworkHandler() == null || client.world == null) {
            dev.neptune.world.cubic.CubeActorHolds.clearClientWorldsExcept(null);
            if (state.active() || ready || !queue.isEmpty()) {
                NeptuneMod.LOGGER.info("Cube stream cleared after its client world/connection disappeared; residency={}", state.metrics());
                dev.neptune.world.cubic.CubeWorldAuthority.detachClientWorldsExcept(null); reset();
            }
            return;
        }
        if (failed) { return; }
        if (!ready && client.world.getRegistryKey().equals(World.OVERWORLD)
            && ClientPlayNetworking.canSend(CubeReadyPayload.ID)) {
            ClientPlayNetworking.send(new CubeReadyPayload(CubeStreamPayload.PROTOCOL, limits.maximumPendingMessages(),
                limits.maximumResidentCubes(), limits.maximumResidentBytes()));
            ready = true;
        }
        long started = System.nanoTime();
        for (int processed = 0; processed < limits.messagesPerTick() && !queue.isEmpty(); processed++) {
            if (processed > 0 && System.nanoTime() - started >= limits.decodeBudgetNanos()) { break; }
            if (protectCurrentPhysics(client, queue.peekFirst().payload())) { break; }
            var next = queue.removeFirst(); queuedBytes -= next.bytes();
            try { apply(client, next.payload()); }
            catch (Exception malformed) {
                failClosed(next.payload(), "Cannot apply cube stream: " + malformed.getMessage());
                break;
            }
        }
    }
    private static boolean protectCurrentPhysics(MinecraftClient client, CubeStreamPayload payload) {
        if (!(payload instanceof CubeStreamPayload.Forget forget) || forget.role() != dev.neptune.cubic.CubeRole.PHYSICS
            || !state.active() || forget.session() != state.session() || forget.sequence() != state.lastSequence() + 1
            || state.get(dev.neptune.cubic.CubeRole.PHYSICS, forget.position()).isEmpty() || client.player == null) { return false; }
        var authority = dev.neptune.world.cubic.CubeWorldAuthority.of(client.world);
        if (authority == null || !authority.participates(client.player) || !authority.touches(client.player.getBoundingBox(), net.minecraft.util.math.Vec3d.ZERO)) { return false; }
        var box = client.player.getBoundingBox();
        var required = dev.neptune.cubic.CubeReadinessWindow.required(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ,
            0, 0, 0, client.player.getStepHeight(), 512);
        return required.isEmpty() || required.get().contains(forget.position());
    }

    private static void apply(MinecraftClient client, CubeStreamPayload payload) throws Exception {
        if (payload instanceof CubeStreamPayload.Begin begin) {
            if (begin.session() < state.session()) { receipt(payload, false, "Stale cube session"); return; }
            if (begin.sequence() != 0 || !begin.dimension().equals(World.OVERWORLD.getValue())
                || !begin.dimension().equals(client.world.getRegistryKey().getValue())) {
                throw new IllegalArgumentException("Cube session must begin at sequence zero in the current Overworld");
            }
            boolean applied = state.begin(begin.dimension().toString(), begin.session(), begin.definition());
            if (applied) { streamedMeshes = null; ClientCubeActorControl.reset(); CubeMeshScheduler.reset(); CubeSceneRenderer.clear(); }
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
                boolean replacement = state.get(data.role(), data.position()).isPresent();
                applied = state.put(data.session(), data.sequence(), data.role(), data.position(), snapshot);
                if (applied && data.role() == dev.neptune.cubic.CubeRole.PHYSICS) { dev.neptune.world.cubic.CubeWorldAuthority.refresh(client.world); }
                if (applied) {
                    var authority = dev.neptune.world.cubic.CubeWorldAuthority.of(client.world);
                    if (authority != null && data.role() == dev.neptune.cubic.CubeRole.PHYSICS) { authority.updated(snapshot, state.definition()); }
                    if (data.role() == dev.neptune.cubic.CubeRole.VISUAL) {
                        CubeMeshScheduler.changed(data.position());
                        if (replacement) { CubeMeshScheduler.skyChanged(data.position().x(), data.position().z()); }
                    }
                }
            } else if (payload instanceof CubeStreamPayload.Forget forget) {
                applied = state.forget(forget.session(), forget.sequence(), forget.role(), forget.position());
                if (applied && forget.role() == dev.neptune.cubic.CubeRole.PHYSICS) { dev.neptune.world.cubic.CubeWorldAuthority.refresh(client.world); }
                if (applied && forget.role() == dev.neptune.cubic.CubeRole.VISUAL) { CubeMeshScheduler.changed(forget.position()); }
            } else if (payload instanceof CubeStreamPayload.Sky sky) {
                applied = state.putSky(sky.session(), sky.sequence(), sky.column());
                if (applied) { CubeMeshScheduler.skyChanged(sky.column().x(), sky.column().z()); }
            } else if (payload instanceof CubeStreamPayload.ForgetSky sky) {
                applied = state.forgetSky(sky.session(), sky.sequence(), sky.x(), sky.z());
                if (applied) { CubeMeshScheduler.skyChanged(sky.x(), sky.z()); }
            } else if (payload instanceof CubeStreamPayload.Render render) {
                if (!state.definition().contains(render.center())) { throw new IllegalArgumentException("Render center outside scene"); }
                if (streamedMeshes == null) { streamedMeshes = CubeMeshScheduler.activateCertified(state::skyExterior); }
                streamedMeshes.move(render.center(), render.horizontal(), render.vertical());
                streamedMeshes.followPlayer(render.following());
                applied = state.control(render.session(), render.sequence());
            } else if (payload instanceof CubeStreamPayload.ActorControl control) {
                ClientCubeActorControl.apply(client, control);
                applied = state.control(control.session(), control.sequence());
            } else if (payload instanceof CubeStreamPayload.End end) {
                applied = state.end(end.session(), end.sequence());
                if (applied) { streamedMeshes = null; CubeMeshScheduler.reset(); CubeSceneRenderer.clear(); }
            } else { throw new IllegalArgumentException("Unknown cube stream operation"); }
            receipt(payload, applied, applied ? "Applied" : "Stale cube operation");
        }
    }

    private static boolean duplicate(CubeStreamPayload payload) {
        return payload.session() == state.session() && payload.sequence() <= state.lastSequence();
    }

    private static void failClosed(CubeStreamPayload rejected, String reason) {
        streamedMeshes = null;
        failed = true;
        CubeMeshScheduler.reset();
        CubeSceneRenderer.clear();
        dev.neptune.world.cubic.CubeWorldAuthority.detachClientWorldsExcept(null);
        state.reset();
        receipt(rejected, false, reason);
        while (!queue.isEmpty()) { receipt(queue.removeFirst().payload(), false, "Cube scene closed after stream failure"); }
        queuedBytes = 0;
        NeptuneMod.LOGGER.warn("Independent client cube scene rejected a stream: {}", reason);
        var handler = MinecraftClient.getInstance().getNetworkHandler();
        if (handler != null) { handler.getConnection().disconnect(net.minecraft.text.Text.literal("Neptune could not apply terrain safely. See the game log.")); }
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
