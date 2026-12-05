package dev.neptune.blocks;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class BlockAssetsTest {
    @Test
    void everySelectedBlockHasCompleteModelsLootTranslationAndAcquisitionData() throws Exception {
        assertEquals(53, BlockCatalog.BLOCKS.size());
        var ids = new HashSet<String>();
        JsonObject language = json("assets/neptune/lang/en_us.json");
        assertEquals("Neptune Technical Foundation (Milestone 0)", language.get("generator.neptune.technical_foundation").getAsString());
        for (var block : BlockCatalog.BLOCKS) {
            assertTrue(ids.add(block.id()));
            assertFalse(block.id().endsWith("_ore"));
            JsonObject states = json("assets/neptune/blockstates/" + block.id() + ".json");
            modelReferences(states);
            var item = json("assets/neptune/items/" + block.id() + ".json");
            assertEquals("minecraft:model", item.getAsJsonObject("model").get("type").getAsString());
            modelReferences(item);
            var loot = json("data/neptune/loot_table/blocks/" + block.id() + ".json");
            assertEquals("minecraft:block", loot.get("type").getAsString());
            assertTrue(loot.getAsJsonArray("pools").size() > 0);
            assertTrue(language.has("block.neptune." + block.id()));
            if (block.shape() == BlockCatalog.Shape.DEEP_SNOW) {
                recipe(block.id()); recipe("snow_block_from_deep_snow");
            } else if (!block.source().isEmpty() && !block.source().equals(block.id())) {
                recipe(block.id() + "_from_stonecutting");
                recipe(block.finish() == BlockCatalog.Finish.SMOOTH && block.shape() == BlockCatalog.Shape.CUBE ? block.id() + "_from_smelting" : block.id());
            }
        }
        Set<String> toolMaterials = new HashSet<>();
        for (var value : json("data/minecraft/tags/item/stone_tool_materials.json").getAsJsonArray("values")) { toolMaterials.add(value.getAsString()); }
        for (String family : new String[]{"limestone", "marble", "shale", "slate", "gneiss", "schist", "quartzite", "travertine", "scoria"}) {
            assertTrue(ids.contains(family));
            assertTrue(toolMaterials.contains("neptune:" + family));
        }
    }

    @Test
    void snowHazardHasDistinctTexturePatternAndBrightness() throws Exception {
        var powder = image("assets/minecraft/textures/block/powder_snow.png");
        var deep = image("assets/neptune/textures/block/deep_snow.png");
        long powderBrightness = 0;
        long deepBrightness = 0;
        int different = 0;
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int p = powder.getRGB(x, y);
                int d = deep.getRGB(x, y);
                powderBrightness += brightness(p);
                deepBrightness += brightness(d);
                if (p != d) { different++; }
            }
        }
        assertTrue(different > 200);
        assertTrue(powderBrightness > deepBrightness + 256 * 4);
    }

    private static int brightness(int color) { return ((color >> 16 & 255) + (color >> 8 & 255) + (color & 255)) / 3; }

    private static void recipe(String id) throws Exception {
        var recipe = json("data/neptune/recipe/" + id + ".json");
        assertTrue(Set.of("minecraft:crafting_shaped", "minecraft:crafting_shapeless", "minecraft:stonecutting", "minecraft:smelting").contains(recipe.get("type").getAsString()));
        assertTrue(recipe.getAsJsonObject("result").has("id"));
        assertEquals("minecraft:recipes/root", json("data/neptune/advancement/recipes/building_blocks/" + id + ".json").get("parent").getAsString());
    }

    private static void modelReferences(JsonElement element) throws Exception {
        if (element.isJsonObject()) {
            for (var entry : element.getAsJsonObject().entrySet()) {
                if (entry.getKey().equals("model") && entry.getValue().isJsonPrimitive()) {
                    String model = entry.getValue().getAsString();
                    if (model.startsWith("neptune:")) {
                        var definition = json("assets/neptune/models/" + model.substring("neptune:".length()) + ".json");
                        assertTrue(definition.get("parent").getAsString().startsWith("minecraft:block/"));
                        for (var texture : definition.getAsJsonObject("textures").entrySet()) {
                            String resource = texture.getValue().getAsString();
                            assertTrue(resource.startsWith("neptune:"));
                            image("assets/neptune/textures/" + resource.substring("neptune:".length()) + ".png");
                        }
                    }
                }
                modelReferences(entry.getValue());
            }
        } else if (element.isJsonArray()) {
            for (var value : element.getAsJsonArray()) { modelReferences(value); }
        }
    }

    private static JsonObject json(String name) throws Exception {
        try (var input = BlockAssetsTest.class.getClassLoader().getResourceAsStream(name)) {
            assertNotNull(input, "Missing resource " + name);
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static BufferedImage image(String name) throws Exception {
        try (var input = BlockAssetsTest.class.getClassLoader().getResourceAsStream(name)) {
            assertNotNull(input, "Missing texture " + name);
            var image = ImageIO.read(input);
            assertNotNull(image);
            assertEquals(16, image.getWidth()); assertEquals(16, image.getHeight());
            return image;
        }
    }
}
