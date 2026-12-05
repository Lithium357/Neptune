package dev.neptune.world;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import dev.neptune.NeptuneMod;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public final class FoundationWorld {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();

    private FoundationWorld() {
    }

    public static void initialize(MinecraftServer server) {
        var world = server.getOverworld();
        if (world.getChunkManager().getChunkGenerator() instanceof NeptuneChunkGenerator) {
            world.getWorldBorder().setSize(Math.max(((NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator()).model().settings.width(),
                ((NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator()).model().settings.length()));
            return;
        }
        boolean neptune = world.getDimensionEntry().getKey().map(key ->
            key.getValue().toString().equals("neptune:overworld")).orElse(false);
        if (!neptune) {
            return;
        }
        var path = server.getSavePath(WorldSavePath.ROOT).resolve("neptune/foundation.json");
        try {
            if (Files.exists(path)) {
                try (var reader = Files.newBufferedReader(path)) {
                    JsonObject saved = JSON.fromJson(reader, JsonObject.class);
                    if (saved.get("formatVersion").getAsInt() != 2 || saved.get("seed").getAsLong() != world.getSeed()
                        || saved.get("minY").getAsInt() != world.getBottomY()
                        || saved.get("height").getAsInt() != world.getHeight() || saved.get("seaLevel").getAsInt() != 48) {
                        throw new IllegalStateException("Neptune world metadata differs from loaded world; refusing to overwrite it");
                    }
                }
                return;
            }
            JsonObject settings = new JsonObject();
            settings.addProperty("formatVersion", 2);
            settings.addProperty("minecraft", "1.21.10");
            settings.addProperty("seed", world.getSeed());
            settings.addProperty("minY", world.getBottomY());
            settings.addProperty("height", world.getHeight());
            settings.addProperty("seaLevel", 48);
            settings.addProperty("borderSize", 250000);
            settings.addProperty("geographyStatus", "not_generated_milestone0");
            Files.createDirectories(path.getParent());
            var temporary = path.resolveSibling("foundation.json.tmp");
            try (var writer = Files.newBufferedWriter(temporary)) {
                JSON.toJson(settings, writer);
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE);
            world.getWorldBorder().setSize(250000);
            NeptuneMod.LOGGER.info("Initialized Neptune technical world: Y {}..{}, finite 250000-block border", world.getBottomY(), world.getTopYInclusive());
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to persist Neptune foundation metadata", exception);
        }
    }
}
