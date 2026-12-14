package dev.neptune.client;

import dev.neptune.NeptuneMod;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.client.MinecraftClient;

public final class NeptuneClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        dev.neptune.client.cubic.ClientCubeStreams.initialize(NeptuneMod.configuration().cubeStreams());
        dev.neptune.client.cubic.ClientCubeBootstrap.initialize();
        dev.neptune.client.cubic.CubeSceneRenderer.initialize();
        dev.neptune.client.cubic.CubeMeshScheduler.initialize(NeptuneMod.configuration().cubeMeshing());
        ClientTickEvents.END_CLIENT_TICK.register(client -> { if (client.world != null) { dev.neptune.world.cubic.CubeWorldAuthority.tick(client.world); } });
        var guard = new ClientMemoryGuard(NeptuneMod.configuration().clientMemory());
        ServerLifecycleEvents.SERVER_STARTING.register(server -> MinecraftClient.getInstance().execute(() -> guard.prepare(MinecraftClient.getInstance())));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> guard.joined(client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> guard.restore(client));
        ClientTickEvents.END_CLIENT_TICK.register(guard::tick);
        NeptuneMod.LOGGER.info("Neptune client initialized; normal new worlds use geographic generation; the Technical Foundation preset is diagnostic");
    }
}
