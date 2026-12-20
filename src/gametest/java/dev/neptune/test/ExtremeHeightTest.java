package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.blocks.BlockCatalog;
import dev.neptune.blocks.NeptuneBlocks;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.fluid.Fluids;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.structure.StructureTemplate;
import net.minecraft.structure.StructurePlacementData;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3i;
import net.minecraft.world.Heightmap;
import net.minecraft.world.LightType;
import net.minecraft.world.World;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.loot.LootTable;

import java.nio.file.Files;
import java.util.List;
import java.util.UUID;

public final class ExtremeHeightTest implements FabricClientGameTest {
    private static final BlockPos LOW = new BlockPos(8, -2032, 8);
    private static final BlockPos HIGH = new BlockPos(8, 2031, 8);
    private static final BlockPos CHEST = new BlockPos(6, -2031, 6);
    private static final BlockPos LOW_WATER = new BlockPos(12, -2030, 12);
    private static final BlockPos HIGH_WATER = new BlockPos(12, 2030, 12);
    private static final BlockPos LOW_STRUCTURE = new BlockPos(4, -2031, 10);
    private static final BlockPos HIGH_STRUCTURE = new BlockPos(4, 2031, 10);
    private final UUID[] entities = new UUID[2];
    private UUID snowProbe;
    private static final BlockPos DEEP_SNOW_FLOOR = new BlockPos(2, 48, 12);

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Boolean.getBoolean("neptune.test.cubeBirthSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeGeographicBootstrapSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeGeographySmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeLightSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeBootstrapFailureSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeRespawnSmoke") || Boolean.getBoolean("neptune.test.cubeBootstrapSmoke") || Boolean.getBoolean("neptune.test.cubeSessionSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubePhysicsSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeAsyncMeshSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeRenderSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeInterestSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeNetworkSmoke")) { return; }
        if (Boolean.getBoolean("neptune.test.cubeSmoke") || Boolean.getBoolean("neptune.test.memorySmoke") || Boolean.getBoolean("neptune.test.orderSmoke") || Boolean.getBoolean("neptune.test.largeViewSmoke") || Boolean.getBoolean("neptune.test.referenceSmoke") || Boolean.getBoolean("neptune.test.habitatSmoke") || Boolean.getBoolean("neptune.test.placementSmoke")) { return; }
        context.runOnClient(client -> {
            client.options.getViewDistance().setValue(2);
            client.options.getSimulationDistance().setValue(5);
        });
        TestWorldSave save;
        try (TestSingleplayerContext game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Milestone 0 Height Test");
            creator.setSeed("1313165396");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type ->
                type.preset().getKey().orElseThrow().getValue().equals(Identifier.of("neptune", "technical_foundation")))
                .findFirst().orElseThrow(() -> new AssertionError("Neptune preset missing")));
        }).create()) {
            save = game.getWorldSave();
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                DimensionHeightChecks.verify(world);
                require(Registries.ENTITY_TYPE.containsId(Identifier.ofVanilla("nautilus")),
                    "Approved Minecraft 1.21.11 target supplies the native nautilus");
                require(world.getBottomY() == -2032 && world.getHeight() == 4064 && world.getTopYInclusive() == 2031,
                    "Overworld vertical bounds");
                require(server.getWorld(World.NETHER).getBottomY() == 0 && server.getWorld(World.NETHER).getHeight() == 256,
                    "Nether dimension unchanged");
                require(server.getWorld(World.END).getBottomY() == 0 && server.getWorld(World.END).getHeight() == 256,
                    "End dimension unchanged");
                require(world.getBlockState(new BlockPos(1, -2032, 1)).isOf(Blocks.BEDROCK), "Generated bottom bedrock");
                require(world.getBlockState(new BlockPos(1, 47, 1)).isOf(Blocks.GRASS_BLOCK), "Generated surface below sea datum +48");
                require(world.getBlockState(new BlockPos(1, 48, 1)).isAir(), "Generated air at sea datum +48");
                initializeBuildingBlocks(server);
                GenerationLightingChecks.place(world);
                for (BlockPos position : BlockPos.iterate(4, -2031, 4, 13, -2027, 13)) {
                    world.setBlockState(position, Blocks.AIR.getDefaultState());
                }
                require(world.setBlockState(LOW, Blocks.GLOWSTONE.getDefaultState()), "Place minimum-height marker");
                require(world.setBlockState(HIGH, Blocks.SEA_LANTERN.getDefaultState()), "Place maximum-height marker");
                require(!world.setBlockState(LOW.down(), Blocks.DIAMOND_BLOCK.getDefaultState()), "Reject below minimum Y");
                require(!world.setBlockState(HIGH.up(), Blocks.DIAMOND_BLOCK.getDefaultState()), "Reject above maximum Y");
                require(world.getTopY(Heightmap.Type.WORLD_SURFACE, 8, 8) == 2032, "Full-height surface heightmap");
                require(world.getWorldBorder().getSize() == 250000, "Foundation finite border initialized");
                world.setBlockState(CHEST, Blocks.CHEST.getDefaultState());
                ((ChestBlockEntity) world.getBlockEntity(CHEST)).setStack(0, new ItemStack(Items.DIAMOND, 1));
                waterContainer(world, LOW_WATER);
                waterContainer(world, HIGH_WATER);
                var template = new StructureTemplate();
                var source = new BlockPos(3, 2, 3);
                world.setBlockState(source, Blocks.GOLD_BLOCK.getDefaultState());
                template.saveFromWorld(world, source, new Vec3i(1, 1, 1), false, List.of());
                require(template.place(world, LOW_STRUCTURE, LOW_STRUCTURE, new StructurePlacementData(), world.getRandom(), 3), "Low structure placement");
                require(template.place(world, HIGH_STRUCTURE, HIGH_STRUCTURE, new StructurePlacementData(), world.getRandom(), 3), "High structure placement");
                int[] entityHeights = {-2031, 2029};
                for (int index = 0; index < entityHeights.length; index++) {
                    var entity = new ArmorStandEntity(world, 10.5, entityHeights[index], 8.5);
                    entity.setNoGravity(true);
                    entity.setInvulnerable(true);
                    entities[index] = entity.getUuid();
                    require(world.spawnEntity(entity), "Extreme-height entity spawn");
                }
                world.save(null, true, false);
                NeptuneMod.LOGGER.info("M0 PASS: placement, bounds, heightmap, vanilla dimensions, first save");
            });
            verifyClient(context);
            game.getServer().runCommand("gamemode spectator @a");
            game.getServer().runCommand("tp @a 8 59 36 180 40");
            game.getClientWorld().waitForChunksRender(2400);
            context.takeScreenshot("neptune-m5-building-palette");
            game.getServer().runOnServer(server -> verifyBuildingBlocks(server.getOverworld()));
            game.getServer().runCommand("tp @a 8 2030 6 0 0");
            game.getClientWorld().waitForChunksRender(2400);
            context.takeScreenshot("neptune-m0-maximum-height");
            context.waitTicks(40);
            game.getServer().runOnServer(server -> {
                require(server.getOverworld().getLightLevel(LightType.BLOCK, HIGH) == 15, "Upper block lighting");
                require(server.getOverworld().getLightLevel(LightType.BLOCK, LOW) == 15, "Lower block lighting");
                require(server.getOverworld().getLightLevel(LightType.BLOCK, LOW.up()) >= 14, "Lower light propagates into chamber");
                GenerationLightingChecks.verify(server.getOverworld());
                verifySubsystems(server.getOverworld());
                server.getOverworld().save(null, true, false);
            });
        }
        require(Files.isRegularFile(save.getSaveDirectory().resolve("region/r.0.0.mca")), "Region file saved to disk");
        context.waitTicks(10);
        try (TestSingleplayerContext reopened = save.open()) {
            reopened.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                require(world.getBottomY() == -2032 && world.getHeight() == 4064, "Dimension persists on reload");
                require(world.getBlockState(LOW).isOf(Blocks.GLOWSTONE), "Minimum-height marker survives reload");
                require(world.getBlockState(HIGH).isOf(Blocks.SEA_LANTERN), "Maximum-height marker survives reload");
                require(world.getTopY(Heightmap.Type.WORLD_SURFACE, 8, 8) == 2032, "Heightmap survives reload");
                require(world.getWorldBorder().getSize() == 250000, "Finite border survives reload");
                verifySubsystems(world);
                verifyBuildingBlocks(world);
                GenerationLightingChecks.verify(world);
                require(Files.isRegularFile(save.getSaveDirectory().resolve("neptune/foundation.json")), "Seed/settings metadata persisted");
                NeptuneMod.LOGGER.info("M0 PASS: close/reopen, actual region storage, extreme markers, heightmap, finite border");
            });
            verifyClient(context);
            reopened.getServer().runCommand("tp @a 8 -2030 6 0 45");
            context.waitFor(client -> client.player != null && client.player.getY() < -2000, 1200);
            reopened.getClientWorld().waitForChunksRender(2400);
            context.waitTicks(20);
            context.takeScreenshot("neptune-m0-minimum-height-reloaded");
        }
        NeptuneMod.LOGGER.info("M0 EXTREME HEIGHT INTEGRATION PASS; saved world={}", save.getSaveDirectory());
    }

    private void initializeBuildingBlocks(net.minecraft.server.MinecraftServer server) {
        var world = server.getOverworld();
        require(NeptuneBlocks.all().size() == 53, "Restrained 53-block roster registered");
        int index = 0;
        for (var definition : BlockCatalog.BLOCKS) {
            var block = NeptuneBlocks.get(definition.id());
            require(Registries.BLOCK.getId(block).equals(Identifier.of("neptune", definition.id())), "Registered block ID " + definition.id());
            require(block.asItem() != Items.AIR, "Block item " + definition.id());
            boolean environmental = definition.family().equals("deep_snow") || definition.family().equals("black_volcanic_sand") || definition.family().equals("volcanic_ash");
            require(block.getDefaultState().isIn(environmental ? BlockTags.SHOVEL_MINEABLE : BlockTags.PICKAXE_MINEABLE), "Mining tag " + definition.id());
            if (!environmental) { require(new ItemStack(Items.WOODEN_PICKAXE).isSuitableFor(block.getDefaultState()), "Ordinary pickaxe suitability " + definition.id()); }
            var key = RegistryKey.of(RegistryKeys.LOOT_TABLE, Identifier.of("neptune", "blocks/" + definition.id()));
            require(server.getReloadableRegistries().getLootTable(key) != LootTable.EMPTY, "Loot table loaded " + definition.id());
            world.setBlockState(palettePosition(index++), block.getDefaultState());
        }
        long recipes = server.getRecipeManager().values().stream().filter(entry -> entry.id().getValue().getNamespace().equals("neptune")).count();
        require(recipes == 84, "All 84 crafting/stonecutting/smelting recipes loaded, got " + recipes);
        world.setBlockState(DEEP_SNOW_FLOOR, NeptuneBlocks.DEEP_SNOW.getDefaultState());
        var shape = NeptuneBlocks.DEEP_SNOW.getDefaultState().getCollisionShape(world, DEEP_SNOW_FLOOR);
        require(!shape.isEmpty() && shape.getBoundingBox().getLengthY() == 1.0, "Deep snow has solid full-block collision");
        var probe = new ArmorStandEntity(world, 2.5, 49, 12.5);
        probe.setInvulnerable(true);
        require(Math.abs(velocityMultiplier(probe) - Blocks.SOUL_SAND.getVelocityMultiplier()) < 0.0001f, "Deep snow matches soul-sand slowdown");
        probe.equipStack(EquipmentSlot.FEET, new ItemStack(Items.LEATHER_BOOTS));
        require(velocityMultiplier(probe) == 1.0f, "Leather boots negate deep snow slowdown");
        probe.equipStack(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
        require(Math.abs(velocityMultiplier(probe) - 0.4f) < 0.0001f, "Other boots retain slowdown");
        probe.equipStack(EquipmentSlot.FEET, ItemStack.EMPTY);
        snowProbe = probe.getUuid();
        require(world.spawnEntity(probe), "Deep snow probe spawned");
        NeptuneMod.LOGGER.info("M5 PASS: 53 blocks/items, tags, loot, 84 recipes, full deep-snow collision and boots-aware engine velocity multiplier");
    }

    private void verifyBuildingBlocks(ServerWorld world) {
        int index = 0;
        for (var definition : BlockCatalog.BLOCKS) {
            require(world.getBlockState(palettePosition(index++)).isOf(NeptuneBlocks.get(definition.id())), "Building palette persists " + definition.id());
        }
        var probe = world.getEntity(snowProbe);
        require(probe != null && Math.abs(probe.getY() - 49) < 0.01, "Deep snow does not sink");
        require(probe.getFrozenTicks() == 0, "Deep snow does not freeze");
        NeptuneMod.LOGGER.info("M5 PASS: palette blocks retained; deep snow probe remains on solid surface without freezing");
    }

    private static BlockPos palettePosition(int index) { return new BlockPos(index % 9 * 2, 48, 16 + index / 9 * 2); }

    static float velocityMultiplier(Entity entity) {
        try {
            var name = net.fabricmc.loader.api.FabricLoader.getInstance().getMappingResolver()
                .mapMethodName("intermediary", "net.minecraft.class_1297", "method_23326", "()F");
            var method = Entity.class.getDeclaredMethod(name);
            method.setAccessible(true);
            return (float) method.invoke(entity);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Unable to inspect exact-version engine movement multiplier", failure);
        }
    }

    private void verifySubsystems(ServerWorld world) {
        require(world.getBlockState(LOW_STRUCTURE).isOf(Blocks.GOLD_BLOCK)
            && world.getBlockState(HIGH_STRUCTURE).isOf(Blocks.GOLD_BLOCK), "Structure template blocks at both extremes");
        require(world.getFluidState(LOW_WATER).isOf(Fluids.WATER)
            && world.getFluidState(HIGH_WATER).isOf(Fluids.WATER), "Contained fluids at both extremes");
        require(world.getFluidState(LOW_WATER.east()).isOf(Fluids.FLOWING_WATER)
            && world.getFluidState(HIGH_WATER.east()).isOf(Fluids.FLOWING_WATER), "Scheduled water flow at both extremes");
        var chest = (ChestBlockEntity) world.getBlockEntity(CHEST);
        require(chest != null && chest.getStack(0).isOf(Items.DIAMOND) && chest.getStack(0).getCount() == 1,
            "Block entity inventory at lower extreme");
        for (UUID uuid : entities) {
            require(world.getEntity(uuid) instanceof ArmorStandEntity, "Entity persistence/ticking at extreme height");
        }
        NeptuneMod.LOGGER.info("M0 PASS: extreme-height entities, contained fluids, block entity inventory and structure template placement");
    }

    private static void waterContainer(ServerWorld world, BlockPos center) {
        world.setBlockState(center.down(), Blocks.STONE.getDefaultState());
        world.setBlockState(center.east().down(), Blocks.STONE.getDefaultState());
        world.setBlockState(center.north(), Blocks.STONE.getDefaultState());
        world.setBlockState(center.south(), Blocks.STONE.getDefaultState());
        world.setBlockState(center.east().north(), Blocks.STONE.getDefaultState());
        world.setBlockState(center.east().south(), Blocks.STONE.getDefaultState());
        world.setBlockState(center.east(2), Blocks.STONE.getDefaultState());
        world.setBlockState(center.west(), Blocks.GLOWSTONE.getDefaultState());
        world.setBlockState(center.east(), Blocks.AIR.getDefaultState());
        world.setBlockState(center, Blocks.WATER.getDefaultState());
    }

    private static void verifyClient(ClientGameTestContext context) {
        context.waitFor(client -> client.world != null && client.world.getBlockState(LOW).isOf(Blocks.GLOWSTONE)
            && client.world.getBlockState(HIGH).isOf(Blocks.SEA_LANTERN), 2400);
        NeptuneMod.LOGGER.info("M0 PASS: client received both extreme-height block states over integrated-server networking");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
