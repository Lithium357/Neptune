package dev.neptune.world;

import dev.neptune.NeptuneMod;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

public final class StructurePlacementGameTest implements FabricClientGameTest {
    private BlockPos spawner;
    private int canopyBlocks;

    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.placementSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(5); client.options.getSimulationDistance().setValue(5); });
        net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Structure Geography"); creator.setSeed("-8475683815244478873"); creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setGenerateStructures(true);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.ofVanilla("normal"))).findFirst().orElseThrow());
        }).create()) {
            save = game.getWorldSave();
            game.getServer().runCommand("gamerule minecraft:random_tick_speed 0");
            game.getServer().runOnServer(server -> verifyTrial(server.getOverworld()));
            game.getServer().runOnServer(server -> verifyCanopy(server.getOverworld()));
            game.getServer().runCommand("gamemode spectator @a");
            game.getServer().runCommand("time set noon");
            game.getServer().runCommand("weather clear");
            game.getServer().runCommand("tp @a -10890 240 17604 0 50");
            context.runOnClient(client -> { client.options.hudHidden = true; client.getWindow().setWindowedSize(1280, 720); });
            context.waitTicks(60);
            game.getClientWorld().waitForChunksRender(1800);
            SurfaceFrame[] captured = new SurfaceFrame[1];
            game.getServer().runOnServer(server -> captured[0] = capture(server.getOverworld()));
            context.runOnClient(client -> {
                var frame = captured[0];
                int differences = 0, column = 0, index = 0;
                var pos = new BlockPos.Mutable();
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int cx = -681 + dx, cz = 1102 + dz;
                        require(client.world.isChunkLoaded(cx, cz), "Parity sample client chunk is loaded");
                        for (int z = 0; z < 16; z++) {
                            for (int x = 0; x < 16; x++) {
                                int bottom = frame.heights()[column++];
                                for (int y = bottom; y < bottom + 128; y++) {
                                    pos.set(cx * 16 + x, y, cz * 16 + z);
                                    int actual = net.minecraft.block.Block.getRawIdFromState(client.world.getBlockState(pos));
                                    int expected = frame.states()[index++];
                                    if (actual != expected) {
                                        differences++;
                                        if (differences <= 8) { NeptuneMod.LOGGER.info("CLIENT SURFACE DIFFERENCE: {} server={} client={}", pos,
                                            net.minecraft.block.Block.getStateFromRawId(expected), net.minecraft.block.Block.getStateFromRawId(actual)); }
                                    }
                                }
                            }
                        }
                    }
                }
                require(differences == 0, "Rendered-client surface differs from server by " + differences + " states");
                NeptuneMod.LOGGER.info("CLIENT SURFACE PARITY PASS: {} terrain/vegetation states across nine loaded chunks", index);
            });
            context.takeScreenshot("neptune-1.21.11-structure-canopy");
            var late = new BlockPos(-10890, 280, 17638);
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                require(world.getBlockState(late).isAir(), "Late-delivery fixture starts in air");
                var chunk = world.getChunk(late);
                chunk.setBlockState(late, Blocks.GLOWSTONE.getDefaultState(), 0);
                if (!Boolean.getBoolean("neptune.test.missingUpdateBaseline")) { LoadedChunkUpdates.publish(world, chunk, java.util.List.of(late)); }
            });
            context.waitFor(client -> client.world.getBlockState(late).isOf(Blocks.GLOWSTONE)
                && client.world.getLightLevel(net.minecraft.world.LightType.BLOCK, late) == 15, 200);
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                var chunk = world.getChunk(late);
                chunk.setBlockState(late, Blocks.AIR.getDefaultState(), 0);
                LoadedChunkUpdates.publish(world, chunk, java.util.List.of(late));
            });
            context.waitFor(client -> client.world.getBlockState(late).isAir()
                && client.world.getLightLevel(net.minecraft.world.LightType.BLOCK, late) == 0, 200);
            NeptuneMod.LOGGER.info("LATE CHUNK DELIVERY PASS: already received chunk updates both block state and lighting; fixture restored");
            double[][] coast = new double[1][];
            game.getServer().runOnServer(server -> coast[0] = coastView(server.getOverworld()));
            var view = coast[0];
            game.getServer().runCommand("tp @a " + view[0] + " " + view[1] + " " + view[2] + " " + view[3] + " 40");
            context.waitTicks(80);
            game.getClientWorld().waitForChunksRender(1800);
            context.takeScreenshot("neptune-1.21.11-natural-coast");
            game.getServer().runCommand("tp @a -9733.592169 111 18126.135944 108.434949 40");
            context.waitTicks(80);
            game.getClientWorld().waitForChunksRender(1800);
            game.getServer().runOnServer(server -> verifyCoastBed(server.getOverworld()));
            context.takeScreenshot("neptune-1.21.11-original-coast-fixed-camera");
            game.getServer().runOnServer(server -> server.getOverworld().save(null, true, false));
        }
        context.waitTicks(10);
        try (var reopened = save.open()) {
            reopened.getServer().runOnServer(server -> {
                require(server.getOverworld().getBlockState(spawner).isOf(Blocks.TRIAL_SPAWNER), "Natural underground trial spawner survives reload");
                verifyCanopy(server.getOverworld());
            });
        }
        NeptuneMod.LOGGER.info("STRUCTURE GEOGRAPHY PASS: natural trial chamber buried below seabed; finite native temple mask; canopy={} blocks; save/reload", canopyBlocks);
    }

    private double[] coastView(ServerWorld world) {
        var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
        var model = generator.model();
        long distance = Long.MAX_VALUE;
        int coarseX = 0, coarseZ = 0;
        for (int cell = 0; cell < model.landscape.width() * model.landscape.height(); cell++) {
            if (model.landscape.value(dev.neptune.landscape.LandscapeField.BIOME, cell) != dev.neptune.landscape.LandscapeBiome.BEACH.ordinal()) { continue; }
            int x = -model.settings.width() / 2 + cell % model.landscape.width() * model.landscape.spacing();
            int z = -model.settings.length() / 2 + cell / model.landscape.width() * model.landscape.spacing();
            long dx = x - model.spawn.getX(), dz = z - model.spawn.getZ();
            long candidate = dx * dx + dz * dz;
            if (candidate < distance) { distance = candidate; coarseX = x; coarseZ = z; }
        }
        require(distance != Long.MAX_VALUE, "Coastal preview fixture exists");
        BlockPos shore = null;
        for (int radius = 0; radius <= 256 && shore == null; radius += 16) {
            for (int z = coarseZ - radius; z <= coarseZ + radius && shore == null; z += 4) {
                for (int x = coarseX - radius; x <= coarseX + radius; x += 4) {
                    var column = generator.column(x, z);
                    if (column.sample().biome() == dev.neptune.landscape.LandscapeBiome.BEACH) { shore = new BlockPos(x, column.bed(), z); break; }
                }
            }
        }
        require(shore != null, "Refined coastline is present");
        double dx = generator.column(shore.getX() + 32, shore.getZ()).bed() - generator.column(shore.getX() - 32, shore.getZ()).bed();
        double dz = generator.column(shore.getX(), shore.getZ() + 32).bed() - generator.column(shore.getX(), shore.getZ() - 32).bed();
        double length = Math.hypot(dx, dz);
        if (length < 1) { dx = 1; dz = 0; length = 1; }
        double x = shore.getX() - dx / length * 70, z = shore.getZ() - dz / length * 70;
        double yaw = Math.toDegrees(Math.atan2(-dx, dz));
        NeptuneMod.LOGGER.info("NATURAL COAST VIEW: shore={}, camera={},{},{}, yaw={}", shore, x, shore.getY() + 60, z, yaw);
        return new double[]{x, shore.getY() + 60, z, yaw};
    }

    private void verifyCoastBed(ServerWorld world) {
        var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
        var position = new BlockPos.Mutable();
        int checked = 0, differences = 0, treeFoundationBlocks = 0;
        for (int z = 18048; z < 18176; z++) {
            for (int x = -9856; x < -9728; x++) {
                int expected;
                try { expected = generator.model().sample(x, z).elevation(); }
                catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
                int actual = world.getSeaLevel() + 32;
                while (actual >= expected - 16) {
                    position.set(x, actual, z);
                    var state = world.getBlockState(position);
                    if (actual > expected && state.isOf(Blocks.DIRT) && isRecordedTreeFoundation(world, position)) {
                        treeFoundationBlocks++;
                        actual--;
                        continue;
                    }
                    if (state.isSolidBlock(world, position) && !state.isIn(net.minecraft.registry.tag.BlockTags.LOGS)
                        && !state.isIn(net.minecraft.registry.tag.BlockTags.LEAVES)) { break; }
                    actual--;
                }
                if (actual != expected) {
                    differences++;
                    if (differences <= 8) { NeptuneMod.LOGGER.info("COAST BED DIFFERENCE: x={} z={} reference={} actual={} state={}", x, z, expected, actual, world.getBlockState(position)); }
                }
                checked++;
            }
        }
        require(differences == 0, "Actual coastal terrain differs from immutable geography in " + differences + " columns");
        NeptuneMod.LOGGER.info("COAST BED PARITY PASS: {} actual solid surfaces match independent geographic samples across 64 chunks; {} recorded native tree-foundation blocks above ground", checked, treeFoundationBlocks);
    }

    private boolean isRecordedTreeFoundation(ServerWorld world, BlockPos position) {
        var ownership = world.getChunk(position).getAttached(VegetationOwnership.TYPE);
        int packedPosition = (position.getY() - world.getBottomY()) * 256 + (position.getZ() & 15) * 16 + (position.getX() & 15);
        if (ownership == null || ownership.priorityAt(packedPosition) < 0) { return false; }
        for (int offset = 1; offset <= 4; offset++) {
            var state = world.getBlockState(position.up(offset));
            if (state.isIn(net.minecraft.registry.tag.BlockTags.LOGS)) { return true; }
            if (!state.isOf(Blocks.DIRT)) { return false; }
        }
        return false;
    }

    private record SurfaceFrame(int[] heights, int[] states) { }
    private SurfaceFrame capture(ServerWorld world) {
        var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
        int[] heights = new int[9 * 256], states = new int[9 * 256 * 128];
        int column = 0, index = 0;
        var pos = new BlockPos.Mutable();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = -681 + dx, cz = 1102 + dz;
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int bottom = generator.column(cx * 16 + x, cz * 16 + z).ground() - 3;
                        heights[column++] = bottom;
                        for (int y = bottom; y < bottom + 128; y++) {
                            pos.set(cx * 16 + x, y, cz * 16 + z);
                            states[index++] = net.minecraft.block.Block.getRawIdFromState(world.getBlockState(pos));
                        }
                    }
                }
            }
        }
        return new SurfaceFrame(heights, states);
    }

    private void verifyTrial(ServerWorld world) {
        var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
        var registry = world.getRegistryManager().getOrThrow(RegistryKeys.STRUCTURE);
        var entry = registry.getEntry(Identifier.ofVanilla("trial_chambers")).orElseThrow();
        var located = generator.locateStructure(world, RegistryEntryList.of(entry), new BlockPos(-7396, 48, 18975), 12, false);
        require(located != null, "Natural trial chamber located near reported ocean site");
        int cx = located.getFirst().getX() >> 4, cz = located.getFirst().getZ() >> 4;
        net.minecraft.structure.StructureStart found = null;
        for (int dz = -1; dz <= 1 && found == null; dz++) {
            for (int dx = -1; dx <= 1 && found == null; dx++) {
                var candidate = world.getChunk(cx + dx, cz + dz).getStructureStart(entry.value());
                if (candidate != null && candidate.hasChildren()) { found = candidate; }
            }
        }
        require(found != null, "Located chamber has an actual native start");
        var bounds = found.getBoundingBox();
        int lowestBed = GeographicStructurePlacement.minimumBed(generator, bounds);
        require(lowestBed < world.getSeaLevel() - 16, "Fixture must exercise a submerged seabed");
        require(bounds.getMaxY() <= lowestBed - 24 && bounds.getMinY() >= world.getBottomY() + 16,
            "Entire underground layout fits below rock roof with bedrock clearance");
        int spawners = 0;
        var pos = new BlockPos.Mutable();
        for (int z = bounds.getMinZ(); z <= bounds.getMaxZ(); z++) {
            for (int x = bounds.getMinX(); x <= bounds.getMaxX(); x++) {
                var chunk = world.getChunk(x >> 4, z >> 4);
                for (int y = bounds.getMinY(); y <= bounds.getMaxY(); y++) {
                    pos.set(x, y, z);
                    if (chunk.getBlockState(pos).isOf(Blocks.TRIAL_SPAWNER)) { spawners++; spawner = pos.toImmutable(); }
                }
            }
        }
        require(spawners > 0, "Relocated templates actually place natural trial-spawner blocks");
        NeptuneMod.LOGGER.info("UNDERGROUND STRUCTURE PASS: origin={}, bounds={}, lowestRockBed={}, nativeSpawners={}", found.getPos(), bounds, lowestBed, spawners);
    }

    private void verifyCanopy(ServerWorld world) {
        var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
        var registry = world.getRegistryManager().getOrThrow(RegistryKeys.STRUCTURE);
        var structure = registry.getEntry(Identifier.ofVanilla("jungle_pyramid")).orElseThrow().value();
        var origin = new ChunkPos(-681, 1102);
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) { world.getChunk(origin.x + dx, origin.z + dz); }
        }
        var start = world.getChunk(origin.x, origin.z).getStructureStart(structure);
        require(start != null && start.hasChildren(), "Actual user-seed jungle temple fixture");
        var bounds = start.getBoundingBox();
        var mask = generator.structureBounds(world, structure, origin);
        require(mask.getMinY() == bounds.getMinY() && mask.getMaxY() == bounds.getMaxY(), "Temple protection follows actual finite native height");
        require(mask.getMaxY() - mask.getMinY() < 64, "No full-height exclusion column above temple");
        int leaves = 0;
        var pos = new BlockPos.Mutable();
        for (int z = bounds.getMinZ(); z <= bounds.getMaxZ(); z++) {
            for (int x = bounds.getMinX(); x <= bounds.getMaxX(); x++) {
                for (int y = bounds.getMaxY() + 1; y <= bounds.getMaxY() + 80; y++) {
                    pos.set(x, y, z);
                    if (world.getBlockState(pos).isIn(net.minecraft.registry.tag.BlockTags.LEAVES)) { leaves++; }
                }
            }
        }
        require(leaves > 0, "Native canopy can cross above the buried temple footprint");
        canopyBlocks = leaves;
        NeptuneMod.LOGGER.info("FINITE STRUCTURE CANOPY PASS: actualBounds={}, mask={}, leavesAboveFootprint={}", bounds, mask, leaves);
    }

    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
