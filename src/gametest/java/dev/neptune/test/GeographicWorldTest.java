package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.landscape.LandscapeField;
import dev.neptune.world.NeptuneChunkGenerator;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.nio.file.Files;

public final class GeographicWorldTest implements FabricClientGameTest {
    private BlockPos peak;
    private BlockPos deep;
    private BlockPos marker;
    private int spawnHeight;
    private int peakHeight;
    private int oceanFloor;
    private java.util.Map<String, BlockPos> naturalSurfaces;

    @Override public void runTest(ClientGameTestContext context) {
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
            client.options.getViewDistance().setValue(3);
            client.options.getSimulationDistance().setValue(5);
        });
        TestWorldSave save;
        try (TestSingleplayerContext game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Geographic Integration");
            creator.setSeed("1313165396");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(net.minecraft.util.Identifier.ofVanilla("normal"))).findFirst().orElseThrow());
        }).create()) {
            save = game.getWorldSave();
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                require(world.getChunkManager().getChunkGenerator() instanceof NeptuneChunkGenerator, "Normal new-world creation selects Neptune geography");
                var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
                var model = generator.model();
                require(world.getBottomY() == -2032 && world.getHeight() == 4064 && world.getSeaLevel() == 48, "Full-height profile and +48 sea datum");
                require(model.settings.seed() == 1313165396, "Actual world seed bound");
                require(!(server.getWorld(World.NETHER).getChunkManager().getChunkGenerator() instanceof NeptuneChunkGenerator)
                    && !(server.getWorld(World.END).getChunkManager().getChunkGenerator() instanceof NeptuneChunkGenerator), "Nether and End retain vanilla generators");
                var spawn = model.spawn;
                spawnHeight = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, spawn.getX(), spawn.getZ());
                require(spawnHeight > 48 && !world.getBlockState(new BlockPos(spawn.getX(), spawnHeight - 1, spawn.getZ())).isAir(), "Real land terrain at geographic spawn");
                require(world.getBlockState(new BlockPos(spawn.getX(), -2032, spawn.getZ())).isOf(Blocks.BEDROCK), "Bottom bedrock generated naturally");
                verifyResources(world, spawn);
                int highest = 0, lowest = 0;
                for (int cell = 0; cell < model.landscape.width() * model.landscape.height(); cell++) {
                    int elevation = model.landscape.value(LandscapeField.BASE_ELEVATION, cell);
                    if (elevation > model.landscape.value(LandscapeField.BASE_ELEVATION, highest)) { highest = cell; }
                    if (elevation < model.landscape.value(LandscapeField.BASE_ELEVATION, lowest)) { lowest = cell; }
                }
                peak = new BlockPos(-125000 + highest % model.landscape.width() * 256, 0, -125000 + highest / model.landscape.width() * 256);
                deep = new BlockPos(-125000 + lowest % model.landscape.width() * 256, 0, -125000 + lowest / model.landscape.width() * 256);
                marker = new BlockPos(spawn.getX(), spawnHeight + 5, spawn.getZ());
                world.setBlockState(marker, Blocks.GOLD_BLOCK.getDefaultState());
                world.save(null, true, false);
                NeptuneMod.LOGGER.info("GEOGRAPHIC PASS: normal preset, actual seed, full profile, dry spawn at {}, bedrock and vanilla dimensions", spawn);
            });
            game.getClientWorld().waitForChunksRender(2400);
            context.waitTicks(40);
            context.takeScreenshot("neptune-geographic-spawn");
            game.getServer().runCommand("gamemode spectator @a");
            game.getServer().runCommand("tp @a " + peak.getX() + " 2050 " + (peak.getZ() - 24) + " 0 50");
            context.waitFor(client -> client.player != null && Math.abs(client.player.getX() - peak.getX()) < 2 && client.player.getY() > 2000, 1200);
            game.getClientWorld().waitForChunksRender(2400);
            context.waitTicks(40);
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                world.getChunk(peak.getX() >> 4, peak.getZ() >> 4);
                int height = world.getTopY(Heightmap.Type.WORLD_SURFACE, peak.getX(), peak.getZ());
                require(height > 1700 && height <= 2032, "Actual generated mountain reaches exceptional altitude, got " + height);
                peakHeight = height;
                naturalSurfaces = NaturalSurfaceChecks.verify(world, (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator());
                var top = new BlockPos(peak.getX(), height - 1, peak.getZ());
                require(world.getBlockState(top).canPlaceAt(world, top), "Natural mountain surface has valid block support");
                NeptuneMod.LOGGER.info("GEOGRAPHIC PASS: natural mountain at {} has top Y {}", peak, height);
            });
            game.getServer().runCommand("tp @a " + peak.getX() + " " + (peakHeight + 12) + " " + (peak.getZ() - 12) + " 0 35");
            context.waitFor(client -> client.player != null && Math.abs(client.player.getY() - (peakHeight + 12)) < 2, 1200);
            game.getClientWorld().waitForChunksRender(2400);
            context.waitTicks(40);
            context.takeScreenshot("neptune-geographic-mountain");
            for (String kind : java.util.List.of("open", "bridge", "deep")) {
                var feature = naturalSurfaces.get(kind);
                int surface = kind.equals("open") ? 1805 : feature.getY();
                game.getServer().runCommand("tp @a " + feature.getX() + " " + (surface + 12) + " " + (feature.getZ() - 12) + " 0 45");
                context.waitFor(client -> client.player != null && Math.abs(client.player.getX() - feature.getX()) < 2
                    && Math.abs(client.player.getZ() - (feature.getZ() - 12)) < 2, 1200);
                game.getClientWorld().waitForChunksRender(2400);
                context.waitTicks(40);
                context.takeScreenshot("neptune-natural-" + kind);
            }
            game.getServer().runCommand("tp @a " + deep.getX() + " 60 " + deep.getZ() + " 0 60");
            context.waitFor(client -> client.player != null && Math.abs(client.player.getX() - deep.getX()) < 2 && client.player.getY() < 100, 1200);
            game.getClientWorld().waitForChunksRender(2400);
            context.waitTicks(20);
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                world.getChunk(deep.getX() >> 4, deep.getZ() >> 4);
                require(world.getBlockState(deep.withY(48)).isOf(Blocks.WATER), "Ocean surface at +48");
                int floor = world.getTopY(Heightmap.Type.OCEAN_FLOOR, deep.getX(), deep.getZ());
                require(floor < -1700 && floor > -2032, "Actual deep trench floor with bedrock clearance, got " + floor);
                oceanFloor = floor;
                NeptuneMod.LOGGER.info("GEOGRAPHIC ASSEMBLY METRICS: {}", ((NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator()).assemblyMetrics());
                world.save(null, true, false);
                NeptuneMod.LOGGER.info("GEOGRAPHIC PASS: natural ocean at {}, floor Y {}", deep, floor);
            });
            context.takeScreenshot("neptune-geographic-ocean");
        }
        require(Files.isRegularFile(save.getSaveDirectory().resolve("neptune/world-settings.json")), "World settings persisted");
        require(Files.isRegularFile(save.getSaveDirectory().resolve("neptune/landscape.npl.gz")), "Landscape dataset persisted");
        require(Files.isRegularFile(save.getSaveDirectory().resolve("neptune/glaciers.npi.gz")), "Glacier dataset persisted");
        context.waitTicks(10);
        try (TestSingleplayerContext reopened = save.open()) {
            reopened.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                world.getChunk(peak.getX() >> 4, peak.getZ() >> 4);
                world.getChunk(deep.getX() >> 4, deep.getZ() >> 4);
                world.getChunk(marker.getX() >> 4, marker.getZ() >> 4);
                require(world.getChunkManager().getChunkGenerator() instanceof NeptuneChunkGenerator, "Geographic generator codec survives reload");
                NaturalSurfaceChecks.verifyReload(world, naturalSurfaces);
                require(world.getBlockState(marker).isOf(Blocks.GOLD_BLOCK), "Player block survives geographic-world reload");
                require(world.getBlockState(deep.withY(48)).isOf(Blocks.WATER), "Ocean water survives reload");
                require(world.getTopY(Heightmap.Type.WORLD_SURFACE, peak.getX(), peak.getZ()) == peakHeight, "Exact mountain height survives reload");
                require(world.getTopY(Heightmap.Type.OCEAN_FLOOR, deep.getX(), deep.getZ()) == oceanFloor, "Exact trench floor survives reload");
            });
        }
        NeptuneMod.LOGGER.info("GEOGRAPHIC WORLD INTEGRATION PASS; saved world={}", save.getSaveDirectory());
    }

    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }

    private static void verifyResources(net.minecraft.server.world.ServerWorld world, BlockPos spawn) {
        var counts = new java.util.TreeMap<String, Integer>();
        var position = new BlockPos.Mutable();
        int trees = 0, air = 0, water = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = (spawn.getX() >> 4) + dx, cz = (spawn.getZ() >> 4) + dz;
                var chunk = world.getChunk(cx, cz);
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int wx = cx * 16 + x, wz = cz * 16 + z;
                        int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, wx, wz);
                        if (world.getBlockState(position.set(wx, top - 1, wz)).isIn(net.minecraft.registry.tag.BlockTags.LOGS)) { trees++; }
                        int bed = ((NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator()).column(wx, wz).bed();
                        for (int y = Math.max(-2024, bed - 400); y < bed - 4; y++) {
                            var state = chunk.getBlockState(position.set(wx, y, wz));
                            String id = net.minecraft.registry.Registries.BLOCK.getId(state.getBlock()).getPath();
                            if (id.endsWith("_ore")) { counts.merge(id.replace("deepslate_", ""), 1, Integer::sum); }
                            if (state.isAir()) { air++; }
                            if (state.isOf(Blocks.WATER)) { water++; }
                        }
                    }
                }
            }
        }
        require(trees > 0, "Vanilla trees generated near spawn");
        require(counts.getOrDefault("coal_ore", 0) > 0 && counts.getOrDefault("iron_ore", 0) > 0 && counts.getOrDefault("copper_ore", 0) > 0,
            "Common survival ores exist within 400 blocks of local surface");
        require(counts.getOrDefault("diamond_ore", 0) > 0, "Diamond ore is practically accessible without mining thousands of blocks");
        require(air > 0, "Dry connected cave passages occur below the spawn region");
        NeptuneMod.LOGGER.info("GEOGRAPHIC RESOURCE SAMPLE: nine spawn chunks, depths 5..400, ores={}, tree columns={}, cave-air={}, water={}", counts, trees, air, water);
    }
}
