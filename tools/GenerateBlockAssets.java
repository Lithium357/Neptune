import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.neptune.blocks.BlockCatalog;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Deterministic original pixel assets and ordinary vanilla-format block data. */
class GenerateBlockAssets {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static Path root;
    private static final Map<String, List<String>> blockTags = new LinkedHashMap<>();
    private static final Map<String, List<String>> itemTags = new LinkedHashMap<>();
    private static final List<String> painted = new ArrayList<>();

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 1) { throw new IllegalArgumentException("Pass the resource directory"); }
        root = Path.of(arguments[0]);
        var language = new LinkedHashMap<String, String>();
        language.put("generator.neptune.technical_foundation", "Neptune Technical Foundation (Milestone 0)");
        language.put("itemGroup.neptune.building_blocks", "Neptune Building Blocks");
        for (var block : BlockCatalog.BLOCKS) {
            models(block);
            loot(block);
            recipes(block);
            tags(block);
            language.put("block.neptune." + block.id(), title(block.id()));
            if (block.shape() == BlockCatalog.Shape.CUBE || block.shape() == BlockCatalog.Shape.PILLAR
                || block.shape() == BlockCatalog.Shape.FALLING || block.shape() == BlockCatalog.Shape.DEEP_SNOW) {
                texture(block, false);
                if (block.shape() == BlockCatalog.Shape.PILLAR) { texture(block, true); }
            }
        }
        json("assets/neptune/lang/en_us.json", language);
        for (var entry : blockTags.entrySet()) { tagFile("block", entry.getKey(), entry.getValue()); }
        for (var entry : itemTags.entrySet()) { tagFile("item", entry.getKey(), entry.getValue()); }
        powderSnow();
        contactSheet(root.toAbsolutePath().getParent().getParent().getParent().resolve("build/block-texture-preview.png"));
        System.out.println("Generated complete assets/data for " + BlockCatalog.BLOCKS.size() + " blocks; " + painted.size() + " original textures");
    }

    private static void models(BlockCatalog.Definition block) throws Exception {
        String id = block.id();
        String model = "neptune:block/" + id;
        String texture = "neptune:block/" + (block.shape() == BlockCatalog.Shape.SLAB || block.shape() == BlockCatalog.Shape.STAIRS || block.shape() == BlockCatalog.Shape.WALL ? block.source() : id);
        var variants = new LinkedHashMap<String, Object>();
        switch (block.shape()) {
            case SLAB -> {
                json("assets/neptune/models/block/" + id + ".json", m("parent", "minecraft:block/slab", "textures", m("bottom", texture, "top", texture, "side", texture)));
                json("assets/neptune/models/block/" + id + "_top.json", m("parent", "minecraft:block/slab_top", "textures", m("bottom", texture, "top", texture, "side", texture)));
                variants.put("type=bottom", m("model", model));
                variants.put("type=top", m("model", model + "_top"));
                variants.put("type=double", m("model", "neptune:block/" + block.source()));
            }
            case STAIRS -> {
                for (String suffix : List.of("", "_inner", "_outer")) {
                    String parent = suffix.isEmpty() ? "stairs" : suffix.equals("_inner") ? "inner_stairs" : "outer_stairs";
                    json("assets/neptune/models/block/" + id + suffix + ".json", m("parent", "minecraft:block/" + parent, "textures", m("bottom", texture, "top", texture, "side", texture)));
                }
                String[] facings = {"east", "south", "west", "north"};
                for (int facing = 0; facing < 4; facing++) {
                    for (String half : List.of("bottom", "top")) {
                        for (String shape : List.of("straight", "inner_left", "inner_right", "outer_left", "outer_right")) {
                            boolean top = half.equals("top");
                            int rotation = facing * 90;
                            if (shape.endsWith("left")) { rotation -= 90; }
                            if (top && !shape.equals("straight")) { rotation += 90; }
                            String suffix = shape.startsWith("inner") ? "_inner" : shape.startsWith("outer") ? "_outer" : "";
                            var variant = rotated(model + suffix, top ? 180 : 0, Math.floorMod(rotation, 360), true);
                            variants.put("facing=" + facings[facing] + ",half=" + half + ",shape=" + shape, variant);
                        }
                    }
                }
            }
            case WALL -> {
                for (String suffix : List.of("_post", "_side", "_side_tall", "_inventory")) {
                    json("assets/neptune/models/block/" + id + suffix + ".json", m("parent", "minecraft:block/" + (suffix.equals("_inventory") ? "wall_inventory" : "template_wall" + suffix), "textures", m("wall", texture)));
                }
                var parts = new ArrayList<Object>();
                parts.add(m("when", m("up", "true"), "apply", m("model", model + "_post")));
                String[] directions = {"north", "east", "south", "west"};
                for (String height : List.of("low", "tall")) {
                    for (int direction = 0; direction < 4; direction++) {
                        parts.add(m("when", m(directions[direction], height), "apply", rotated(model + (height.equals("low") ? "_side" : "_side_tall"), 0, direction * 90, true)));
                    }
                }
                json("assets/neptune/blockstates/" + id + ".json", m("multipart", parts));
            }
            case PILLAR -> {
                json("assets/neptune/models/block/" + id + ".json", m("parent", "minecraft:block/cube_column", "textures", m("side", texture, "end", texture + "_end")));
                json("assets/neptune/models/block/" + id + "_horizontal.json", m("parent", "minecraft:block/cube_column_horizontal", "textures", m("side", texture, "end", texture + "_end")));
                variants.put("axis=y", m("model", model));
                variants.put("axis=x", rotated(model + "_horizontal", 90, 90, false));
                variants.put("axis=z", rotated(model + "_horizontal", 90, 0, false));
            }
            default -> {
                json("assets/neptune/models/block/" + id + ".json", m("parent", "minecraft:block/cube_all", "textures", m("all", texture)));
                variants.put("", m("model", model));
            }
        }
        if (block.shape() != BlockCatalog.Shape.WALL) { json("assets/neptune/blockstates/" + id + ".json", m("variants", variants)); }
        json("assets/neptune/items/" + id + ".json", m("model", m("type", "minecraft:model", "model", model + (block.shape() == BlockCatalog.Shape.WALL ? "_inventory" : ""))));
    }

    private static Map<String, Object> rotated(String model, int x, int y, boolean uvlock) {
        var result = m("model", model);
        if (x != 0) { result.put("x", x); }
        if (y != 0) { result.put("y", y); }
        if (uvlock && (x != 0 || y != 0)) { result.put("uvlock", true); }
        return result;
    }

    private static void loot(BlockCatalog.Definition block) throws Exception {
        var entry = m("type", "minecraft:item", "name", "neptune:" + block.id());
        if (block.shape() == BlockCatalog.Shape.SLAB) {
            entry.put("functions", List.of(m("function", "minecraft:set_count", "count", 2, "add", false,
                "conditions", List.of(m("condition", "minecraft:block_state_property", "block", "neptune:" + block.id(), "properties", m("type", "double")))),
                m("function", "minecraft:explosion_decay")));
        }
        var pool = m("rolls", 1, "bonus_rolls", 0, "entries", List.of(entry));
        if (block.shape() != BlockCatalog.Shape.SLAB) { pool.put("conditions", List.of(m("condition", "minecraft:survives_explosion"))); }
        json("data/neptune/loot_table/blocks/" + block.id() + ".json", m("type", "minecraft:block", "pools", List.of(pool), "random_sequence", "neptune:blocks/" + block.id()));
    }

    private static void recipes(BlockCatalog.Definition block) throws Exception {
        String source = block.source().contains(":") ? block.source() : "neptune:" + block.source();
        String output = "neptune:" + block.id();
        if (block.shape() == BlockCatalog.Shape.DEEP_SNOW) {
            recipe(block.id(), m("type", "minecraft:crafting_shaped", "category", "building", "key", m("#", source), "pattern", List.of("##", "##"), "result", m("id", output, "count", 4)), source);
            recipe("snow_block_from_deep_snow", m("type", "minecraft:crafting_shapeless", "category", "building", "ingredients", List.of(output), "result", m("id", "minecraft:snow_block", "count", 1)), output);
            return;
        }
        if (block.source().isEmpty() || block.id().equals(block.source())) { return; }
        int stonecuttingCount = block.shape() == BlockCatalog.Shape.SLAB ? 2 : 1;
        recipe(block.id() + "_from_stonecutting", m("type", "minecraft:stonecutting", "ingredient", source, "result", m("id", output, "count", stonecuttingCount)), source);
        List<String> pattern;
        int count;
        switch (block.shape()) {
            case SLAB -> { pattern = List.of("###"); count = 6; }
            case STAIRS -> { pattern = List.of("#  ", "## ", "###"); count = 4; }
            case WALL -> { pattern = List.of("###", "###"); count = 6; }
            case PILLAR -> { pattern = List.of("#", "#"); count = 2; }
            default -> { pattern = List.of("##", "##"); count = 4; }
        }
        if (block.finish() == BlockCatalog.Finish.SMOOTH && block.shape() == BlockCatalog.Shape.CUBE) {
            recipe(block.id() + "_from_smelting", m("type", "minecraft:smelting", "category", "blocks", "ingredient", source,
                "result", m("id", output), "experience", 0.1, "cookingtime", 200), source);
        } else {
            recipe(block.id(), m("type", "minecraft:crafting_shaped", "category", "building", "key", m("#", source), "pattern", pattern, "result", m("id", output, "count", count)), source);
        }
    }

    private static void recipe(String name, Object value, String source) throws Exception {
        json("data/neptune/recipe/" + name + ".json", value);
        json("data/neptune/advancement/recipes/building_blocks/" + name + ".json", m("parent", "minecraft:recipes/root", "criteria",
            m("has_source", m("trigger", "minecraft:inventory_changed", "conditions", m("items", List.of(m("items", source)))),
                "has_the_recipe", m("trigger", "minecraft:recipe_unlocked", "conditions", m("recipe", "neptune:" + name))),
            "requirements", List.of(List.of("has_source", "has_the_recipe")), "rewards", m("recipes", List.of("neptune:" + name))));
    }

    private static void tags(BlockCatalog.Definition block) {
        boolean environmental = block.family().equals("deep_snow") || block.family().equals("black_volcanic_sand") || block.family().equals("volcanic_ash");
        addTag(blockTags, environmental ? "minecraft:mineable/shovel" : "minecraft:mineable/pickaxe", block.id());
        if (block.shape() == BlockCatalog.Shape.WALL || block.shape() == BlockCatalog.Shape.SLAB || block.shape() == BlockCatalog.Shape.STAIRS) {
            String shape = block.shape() == BlockCatalog.Shape.WALL ? "walls" : block.shape() == BlockCatalog.Shape.SLAB ? "slabs" : "stairs";
            addTag(blockTags, "minecraft:" + shape, block.id());
            addTag(itemTags, "minecraft:" + shape, block.id());
        }
        if (!environmental && block.id().equals(block.family())) {
            addTag(blockTags, "minecraft:base_stone_overworld", block.id());
            addTag(blockTags, "minecraft:stone_ore_replaceables", block.id());
            addTag(itemTags, "minecraft:stone_tool_materials", block.id());
            addTag(itemTags, "minecraft:stone_crafting_materials", block.id());
        }
        if (block.family().equals("black_volcanic_sand")) { addTag(blockTags, "minecraft:sand", block.id()); addTag(itemTags, "minecraft:sand", block.id()); }
        if (block.family().equals("deep_snow")) { addTag(blockTags, "minecraft:snow", block.id()); }
    }

    private static void addTag(Map<String, List<String>> tags, String tag, String id) {
        tags.computeIfAbsent(tag, ignored -> new ArrayList<>()).add("neptune:" + id);
    }

    private static void tagFile(String registry, String id, List<String> values) throws Exception {
        String[] parts = id.split(":", 2);
        json("data/" + parts[0] + "/tags/" + registry + "/" + parts[1] + ".json", m("replace", false, "values", values));
    }

    private static void texture(BlockCatalog.Definition block, boolean end) throws Exception {
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        int base = BlockCatalog.material(block.family()).color();
        int salt = block.family().hashCode();
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int grain = Math.floorMod(hash(x, y, salt), 17) - 8;
                int shade = grain + naturalShade(block.family(), x, y, salt);
                switch (block.finish()) {
                    case POLISHED -> shade = grain / 3 + naturalShade(block.family(), x, y, salt) / 2 + (x == 0 || y == 0 ? 4 : 0);
                    case SMOOTH -> shade = grain / 4 + naturalShade(block.family(), x, y, salt) / 5;
                    case BRICKS -> {
                        int offset = y / 8 * 8;
                        shade = grain / 2 + Math.floorMod(hash((x + offset) / 16, y / 8, salt), 13) - 6;
                        if (y % 8 == 0 || (x + offset) % 16 == 0) { shade = -30; }
                        if (y % 8 == 1 || (x + offset) % 16 == 1) { shade += 7; }
                    }
                    case TILES -> {
                        shade = grain / 3;
                        if (x % 8 == 0 || y % 8 == 0) { shade -= 22; }
                        if (x % 8 == 1 || y % 8 == 1) { shade += 6; }
                    }
                    case PILLAR -> {
                        shade = grain / 3 + (x % 4 == 0 ? -15 : x % 4 == 1 ? 9 : 0);
                        if (end) { shade = grain / 3 + (Math.min(Math.min(x, 15 - x), Math.min(y, 15 - y)) % 4 == 0 ? -14 : 3); }
                    }
                    default -> { }
                }
                image.setRGB(x, y, tinted(base, shade));
            }
        }
        String name = block.id() + (end ? "_end" : "");
        png("assets/neptune/textures/block/" + name + ".png", image);
        painted.add(name);
    }

    private static int naturalShade(String family, int x, int y, int salt) {
        int random = Math.floorMod(hash(x, y, salt + 11), 101);
        return switch (family) {
            case "limestone" -> random < 8 ? -13 : y % 7 == 0 && random < 40 ? -5 : 0;
            case "marble" -> Math.abs(StrictMath.sin(x * 0.33 + y * 0.47 + StrictMath.sin(y * 0.6))) > 0.96 ? -26 : 0;
            case "shale" -> y % 4 == 0 ? -15 : y % 4 == 1 ? 5 : 0;
            case "slate" -> Math.floorMod(y + x / 3, 8) == 0 ? -20 : y % 4 == 0 ? -6 : 0;
            case "gneiss" -> Math.floorMod(y + (int) (2 * StrictMath.sin(x * 0.4)), 8) < 3 ? -22 : 13;
            case "schist" -> Math.floorMod(x + y * 2, 7) < 2 ? -15 : random < 10 ? 22 : 0;
            case "quartzite" -> random < 30 ? 13 : random > 88 ? -13 : 0;
            case "travertine" -> random < 13 ? -25 : y % 5 == 0 ? -10 : y % 5 == 1 ? 9 : 0;
            case "scoria" -> Math.floorMod(hash(x / 2, y / 2, salt + 23), 7) < 2 ? -28 : random < 16 ? 10 : 0;
            case "black_volcanic_sand" -> random < 12 ? 16 : 0;
            case "volcanic_ash" -> (int) (4 * StrictMath.sin(y + x * 0.3));
            case "deep_snow" -> (int) (7 * StrictMath.sin(x * 0.5 + y * 0.25)) + (random < 8 ? -10 : 0);
            default -> 0;
        };
    }

    private static void powderSnow() throws Exception {
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int dx = Math.floorMod(x + y / 8 * 3, 8) - 3;
                int dy = y % 8 - 3;
                int shade = Math.floorMod(hash(x, y, 4919), 7) - 3;
                if (dx * dx + dy * dy <= 5) { shade -= 29; }
                else if (dx * dx + dy * dy <= 10) { shade -= 8; }
                image.setRGB(x, y, tinted(0xf4f8fa, shade));
            }
        }
        png("assets/minecraft/textures/block/powder_snow.png", image);
    }

    private static int hash(int x, int y, int salt) {
        int value = x * 0x9e3779b9 ^ y * 0x85ebca6b ^ salt;
        value ^= value >>> 16; value *= 0x7feb352d; value ^= value >>> 15; value *= 0x846ca68b;
        return value ^ value >>> 16;
    }

    private static int tinted(int rgb, int shade) {
        int red = Math.max(0, Math.min(255, (rgb >> 16 & 255) + shade));
        int green = Math.max(0, Math.min(255, (rgb >> 8 & 255) + shade));
        int blue = Math.max(0, Math.min(255, (rgb & 255) + shade));
        return red << 16 | green << 8 | blue;
    }

    private static void contactSheet(Path file) throws Exception {
        int columns = 6;
        var sheet = new BufferedImage(columns * 128, ((painted.size() + columns - 1) / columns) * 112, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = sheet.createGraphics();
        graphics.setColor(new Color(0x17212b)); graphics.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
        for (int index = 0; index < painted.size(); index++) {
            String name = painted.get(index);
            var image = ImageIO.read(root.resolve("assets/neptune/textures/block/" + name + ".png").toFile());
            int x = index % columns * 128;
            int y = index / columns * 112;
            graphics.drawImage(image, x + 32, y + 4, 64, 64, null);
            graphics.setColor(Color.WHITE);
            String label = name.replace('_', ' ');
            if (label.length() > 21) { graphics.drawString(label.substring(0, 21), x + 4, y + 84); graphics.drawString(label.substring(21), x + 4, y + 98); }
            else { graphics.drawString(label, x + 4, y + 84); }
        }
        graphics.dispose(); Files.createDirectories(file.getParent()); ImageIO.write(sheet, "png", file.toFile());
    }

    private static String title(String id) {
        var result = new StringBuilder();
        for (String word : id.split("_")) { if (!result.isEmpty()) { result.append(' '); } result.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1)); }
        return result.toString();
    }

    private static Map<String, Object> m(Object... values) {
        var result = new LinkedHashMap<String, Object>();
        for (int index = 0; index < values.length; index += 2) { result.put((String) values[index], values[index + 1]); }
        return result;
    }

    private static void json(String name, Object value) throws Exception {
        Path file = root.resolve(name); Files.createDirectories(file.getParent()); Files.writeString(file, JSON.toJson(value) + "\n");
    }

    private static void png(String name, BufferedImage image) throws Exception {
        Path file = root.resolve(name); Files.createDirectories(file.getParent()); ImageIO.write(image, "png", file.toFile()); image.flush();
    }
}
