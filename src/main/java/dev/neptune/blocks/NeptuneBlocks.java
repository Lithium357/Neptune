package dev.neptune.blocks;

import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ColoredFallingBlock;
import net.minecraft.block.PillarBlock;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.StairsBlock;
import net.minecraft.block.WallBlock;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.text.Text;
import net.minecraft.util.ColorCode;
import net.minecraft.util.Identifier;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class NeptuneBlocks {
    private static final Map<String, Block> BLOCKS = new LinkedHashMap<>();

    static {
        for (var definition : BlockCatalog.BLOCKS) { register(definition); }
    }

    public static final Block DEEP_SNOW = BLOCKS.get("deep_snow");

    private NeptuneBlocks() { }

    private static void register(BlockCatalog.Definition definition) {
        var id = Identifier.of("neptune", definition.id());
        var key = RegistryKey.of(RegistryKeys.BLOCK, id);
        var material = BlockCatalog.material(definition.family());
        Block reference = definition.shape() == BlockCatalog.Shape.DEEP_SNOW ? Blocks.SNOW_BLOCK
            : definition.shape() == BlockCatalog.Shape.FALLING ? Blocks.SAND
            : definition.family().equals("volcanic_ash") ? Blocks.CLAY : Blocks.STONE;
        var settings = AbstractBlock.Settings.copy(reference).registryKey(key).strength(material.hardness(), 6.0f);
        if (definition.shape() == BlockCatalog.Shape.DEEP_SNOW) { settings.velocityMultiplier(0.4f); }
        if (!definition.family().equals("deep_snow") && !definition.family().equals("volcanic_ash")
            && !definition.family().equals("black_volcanic_sand")) { settings.requiresTool(); }
        Block block = switch (definition.shape()) {
            case PILLAR -> new PillarBlock(settings);
            case SLAB -> new SlabBlock(settings);
            case STAIRS -> new StoneStairs(get(definition.source()).getDefaultState(), settings);
            case WALL -> new WallBlock(settings);
            case FALLING -> new ColoredFallingBlock(new ColorCode(material.color()), settings);
            default -> new Block(settings);
        };
        Registry.register(Registries.BLOCK, key, block);
        var itemKey = RegistryKey.of(RegistryKeys.ITEM, id);
        Registry.register(Registries.ITEM, itemKey,
            new BlockItem(block, new Item.Settings().registryKey(itemKey).useBlockPrefixedTranslationKey()));
        BLOCKS.put(definition.id(), block);
    }

    public static void initialize() {
        Registry.register(Registries.ITEM_GROUP, Identifier.of("neptune", "building_blocks"), FabricItemGroup.builder()
            .icon(() -> get("limestone").asItem().getDefaultStack())
            .displayName(Text.translatable("itemGroup.neptune.building_blocks"))
            .entries((context, entries) -> BLOCKS.values().forEach(block -> entries.add(block.asItem())))
            .build());
    }

    public static Block get(String id) {
        var block = BLOCKS.get(id);
        if (block == null) { throw new IllegalArgumentException("Unknown registered block " + id); }
        return block;
    }

    public static Map<String, Block> all() { return Collections.unmodifiableMap(BLOCKS); }

    private static final class StoneStairs extends StairsBlock {
        private StoneStairs(BlockState base, AbstractBlock.Settings settings) { super(base, settings); }
    }
}
