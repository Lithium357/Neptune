package dev.neptune.test;

import dev.neptune.NeptuneMod;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screen.TitleScreen;

/** Separate probe with no testing API, access widener or test mixins. */
public final class ProductionBootChecks implements ClientModInitializer {
    @Override public void onInitializeClient() {
        new ProductionEnvironmentChecks().onInitializeClient();
        var loader = FabricLoader.getInstance();
        if (loader.isModLoaded("fabric-client-gametest-api-v1") || loader.isModLoaded("neptune-test")) {
            throw new IllegalStateException("Standalone production bootstrap cannot load game-test instrumentation");
        }
        int[] ticks = {0}; boolean[] finished = {false};
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (finished[0]) { return; }
            ticks[0]++;
            if (ticks[0] == 1) { NeptuneMod.LOGGER.info("PRODUCTION BOOT FIRST SCREEN: {}", client.currentScreen == null ? "none" : client.currentScreen.getClass().getName()); }
            if (client.currentScreen instanceof TitleScreen && client.getOverlay() == null && ticks[0] >= 20) {
                finished[0] = true;
                NeptuneMod.LOGGER.info("PRODUCTION STANDALONE BOOT PASS: title screen ready, demo={}, ticks={}, no client game-test API/test mixins; bundled dependencies loaded", client.isDemo(), ticks[0]);
                client.scheduleStop();
            } else if (ticks[0] > 2400) { throw new IllegalStateException("Production bootstrap did not reach a ready title screen"); }
        });
    }
}
