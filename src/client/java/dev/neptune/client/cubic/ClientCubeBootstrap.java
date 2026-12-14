package dev.neptune.client.cubic;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.neptune.network.cubic.CubeBootstrapPayload;
import dev.neptune.network.cubic.CubeStreamPayload;
import dev.neptune.world.cubic.CubeActorHolds;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientConfigurationNetworkHandler;
import net.minecraft.world.World;

/** Configuration knowledge survives GameJoin world creation and binds before the first local actor tick. */
public final class ClientCubeBootstrap {
    private static ClientConfigurationNetworkHandler configuring;
    private static CubeBootstrapPayload pending;
    private static CubeActorHolds.Hold admissionHold;
    private static boolean admitted;
    private ClientCubeBootstrap() { }
    public static void initialize() {
        ClientConfigurationConnectionEvents.INIT.register((handler, client) -> client.execute(() -> {
            reset(); configuring = handler;
        }));
        ClientConfigurationConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> { if (configuring == handler) { reset(); } }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
        ClientConfigurationNetworking.registerGlobalReceiver(CubeBootstrapPayload.ID, (payload, context) -> context.client().execute(() -> {
            if (configuring != context.networkHandler() || pending != null) {
                context.responseSender().disconnect(net.minecraft.text.Text.literal("Neptune rejected unexpected cube bootstrap configuration.")); return;
            }
            pending = payload;
            context.responseSender().sendPacket(new CubeBootstrapPayload.Receipt(payload.token()));
        }));
    }
    public static void beforeFirstActorTick(MinecraftClient client) {
        RenderSystem.assertOnRenderThread();
        if (pending == null) { return; }
        if (client.world == null || client.player == null) { throw new IllegalStateException("Cubic GameJoin has no local actor"); }
        if (!client.world.getRegistryKey().equals(World.OVERWORLD)) { reset(); return; }
        if (admitted || !pending.actor().equals(client.player.getUuid())) { throw new IllegalStateException("Cubic GameJoin actor differs from configuration"); }
        admissionHold = CubeActorHolds.begin(client.player, pending.token(), pending.token()); admitted = true;
    }
    public static CubeActorHolds.Hold adopt(MinecraftClient client, CubeStreamPayload.ActorControl control) {
        RenderSystem.assertOnRenderThread();
        if (pending == null || !admitted || !pending.actor().equals(control.actor())
            || !pending.definition().equals(ClientCubeStreams.state().definition())) { throw new IllegalStateException("Actor hold cannot adopt a different configured cube dataset"); }
        var hold = CubeActorHolds.adopt(client.player, pending.token(), pending.token(), control.session(), control.transition());
        pending = null; admitted = false; return hold;
    }
    public static CubeActorHolds.Metrics admissionMetrics() {
        RenderSystem.assertOnRenderThread(); return admissionHold == null ? new CubeActorHolds.Metrics(0, 0, 0, 0) : admissionHold.metrics();
    }
    public static void supersededAdmission() { RenderSystem.assertOnRenderThread(); pending = null; admitted = false; admissionHold = null; }
    private static void reset() { RenderSystem.assertOnRenderThread(); configuring = null; pending = null; admitted = false; admissionHold = null; }
}
