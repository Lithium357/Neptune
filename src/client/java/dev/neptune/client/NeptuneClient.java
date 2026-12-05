package dev.neptune.client;

import dev.neptune.NeptuneMod;
import net.fabricmc.api.ClientModInitializer;

public final class NeptuneClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        NeptuneMod.LOGGER.info("Neptune client initialized; normal new worlds use geographic generation; the Technical Foundation preset is diagnostic");
    }
}
