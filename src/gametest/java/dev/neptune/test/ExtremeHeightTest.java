package dev.neptune.test;

import dev.neptune.NeptuneMod;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.entity.decoration.ArmorStandEntity;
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

    @Override
    public void runTest(ClientGameTestContext context) {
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
                require(world.getBottomY() == -2032 && world.getHeight() == 4064 && world.getTopYInclusive() == 2031,
                    "Overworld vertical bounds");
                require(server.getWorld(World.NETHER).getBottomY() == 0 && server.getWorld(World.NETHER).getHeight() == 256,
                    "Nether dimension unchanged");
                require(server.getWorld(World.END).getBottomY() == 0 && server.getWorld(World.END).getHeight() == 256,
                    "End dimension unchanged");
                require(world.getBlockState(new BlockPos(1, -2032, 1)).isOf(Blocks.BEDROCK), "Generated bottom bedrock");
                require(world.getBlockState(new BlockPos(1, 47, 1)).isOf(Blocks.GRASS_BLOCK), "Generated surface below sea datum +48");
                require(world.getBlockState(new BlockPos(1, 48, 1)).isAir(), "Generated air at sea datum +48");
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
            game.getServer().runCommand("tp @a 8 2030 6 0 0");
            game.getClientWorld().waitForChunksRender(2400);
            context.takeScreenshot("neptune-m0-maximum-height");
            context.waitTicks(40);
            game.getServer().runOnServer(server -> {
                require(server.getOverworld().getLightLevel(LightType.BLOCK, HIGH) == 15, "Upper block lighting");
                require(server.getOverworld().getLightLevel(LightType.BLOCK, LOW) == 15, "Lower block lighting");
                require(server.getOverworld().getLightLevel(LightType.BLOCK, LOW.up()) >= 14, "Lower light propagates into chamber");
                verifySubsystems(server.getOverworld());
                server.getOverworld().save(null, true, false);
            });
        }
        require(Files.isRegularFile(save.getSaveDirectory().resolve("region/r.0.0.mca")), "Region file saved to disk");
        try (TestSingleplayerContext reopened = save.open()) {
            reopened.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                require(world.getBottomY() == -2032 && world.getHeight() == 4064, "Dimension persists on reload");
                require(world.getBlockState(LOW).isOf(Blocks.GLOWSTONE), "Minimum-height marker survives reload");
                require(world.getBlockState(HIGH).isOf(Blocks.SEA_LANTERN), "Maximum-height marker survives reload");
                require(world.getTopY(Heightmap.Type.WORLD_SURFACE, 8, 8) == 2032, "Heightmap survives reload");
                require(world.getWorldBorder().getSize() == 250000, "Finite border survives reload");
                verifySubsystems(world);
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
        world.setBlockState(center.west(), Blocks.STONE.getDefaultState());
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
