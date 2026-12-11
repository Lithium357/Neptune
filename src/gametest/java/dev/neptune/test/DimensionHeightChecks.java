package dev.neptune.test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.neptune.NeptuneMod;
import net.minecraft.registry.RegistryOps;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.dimension.DimensionType;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

final class DimensionHeightChecks {
    private DimensionHeightChecks() { }

    static void verify(ServerWorld world) {
        JsonObject template;
        try (var stream = DimensionHeightChecks.class.getResourceAsStream("/data/neptune/dimension_type/overworld.json")) {
            if (stream == null) { throw new AssertionError("Production dimension resource missing"); }
            template = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException failure) { throw new IllegalStateException("Cannot read production dimension", failure); }
        var ops = RegistryOps.of(JsonOps.INSTANCE, world.getRegistryManager());
        check(template, ops, -64, 384, 384, true);
        check(template, ops, -2032, 4064, 4064, true);
        check(template, ops, -2032, 4080, 4080, false);
        check(template, ops, -2048, 4064, 4064, false);
        check(template, ops, 2016, 16, 16, true);
        check(template, ops, 2032, 16, 16, false);
        check(template, ops, 0, 0, 0, false);
        check(template, ops, 0, 17, 17, false);
        check(template, ops, 1, 16, 16, false);
        check(template, ops, 0, 16, 17, false);
        if (DimensionType.MAX_HEIGHT != 4064 || DimensionType.MIN_HEIGHT != -2032 || DimensionType.MAX_COLUMN_HEIGHT != 2031) {
            throw new AssertionError("Minecraft dimension constants changed: " + DimensionType.MAX_HEIGHT + "/"
                + DimensionType.MIN_HEIGHT + "/" + DimensionType.MAX_COLUMN_HEIGHT);
        }
        NeptuneMod.LOGGER.info("MINECRAFT 1.21.11 HEIGHT CODEC PASS: ten boundary cases; maximum span4064, minY-2032, maxY2031; production attributes/timelines retained");
    }

    private static void check(JsonObject template, RegistryOps<com.google.gson.JsonElement> ops,
                              int minimum, int height, int logical, boolean expected) {
        var json = template.deepCopy();
        json.addProperty("min_y", minimum);
        json.addProperty("height", height);
        json.addProperty("logical_height", logical);
        var parsed = DimensionType.CODEC.parse(ops, json);
        if (expected != parsed.result().isPresent()) {
            throw new AssertionError("Dimension bounds " + minimum + "/" + height + "/" + logical + ": " + parsed);
        }
    }
}
