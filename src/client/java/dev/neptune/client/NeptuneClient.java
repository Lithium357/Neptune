package dev.neptune.client;

import dev.neptune.NeptuneMod;
import net.fabricmc.api.ClientModInitializer;

public final class NeptuneClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        NeptuneMod.LOGGER.info("Neptune client initialized; use the Neptune Technical Foundation world type for height validation");
    }
}
