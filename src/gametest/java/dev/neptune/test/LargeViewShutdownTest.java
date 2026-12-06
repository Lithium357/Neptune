package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.world.NeptuneChunkGenerator;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.util.Identifier;

public final class LargeViewShutdownTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.largeViewSmoke")) { return; }
        context.runOnClient(client -> {
            client.options.getViewDistance().setValue(16);
            client.options.getSimulationDistance().setValue(8);
        });
        net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
        var crashCopy = System.getProperty("neptune.test.crashSave");
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Saving Hang Reproduction");
            creator.setSeed("-8475683815244478873");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.ofVanilla("normal"))).findFirst().orElseThrow());
        }).create()) {
            save = game.getWorldSave();
            context.runOnClient(client -> {
                if (client.options.getViewDistance().getValue() != 16 || client.options.getSimulationDistance().getValue() != 8) {
                    throw new AssertionError("Reproduction must use actual requested distances 16/8");
                }
            });
            for (int sample = 0; sample < (crashCopy == null ? 3 : 0); sample++) {
                int sampleIndex = sample;
                context.waitTicks(400);
                game.getServer().runOnServer(server -> NeptuneMod.LOGGER.info("LARGE VIEW HOLD: sample={}, serverView={}, heapMiB={}, generationVersion={}",
                    sampleIndex, server.getPlayerManager().getViewDistance(), Runtime.getRuntime().maxMemory() / 1048576L, NeptuneChunkGenerator.DATA_VERSION));
            }
            game.getServer().runOnServer(server -> server.getOverworld().save(null, true, false));
            NeptuneMod.LOGGER.info("LARGE VIEW SAVE PASS: user seed, real16/8, explicit save; copiedSave={}", crashCopy != null);
        }
        context.waitTicks(10);
        if (crashCopy != null) { MemoryRecoveryTest.copyWorkspaceSnapshot(java.nio.file.Path.of(crashCopy), save.getSaveDirectory()); }
        try (var reopened = save.open()) {
            context.waitTicks(crashCopy == null ? 100 : 1200);
            reopened.getServer().runOnServer(server -> {
                if (((NeptuneChunkGenerator) server.getOverworld().getChunkManager().getChunkGenerator()).model().settings.seed() != -8475683815244478873L) {
                    throw new AssertionError("Reopened actual user seed");
                }
                server.getOverworld().save(null, true, false);
                verifyStructureBounds(server.getOverworld());
                NeptuneMod.LOGGER.info("LARGE VIEW REOPEN SAVE: reconstructedBounds={}, copiedSave={}",
                    ((NeptuneChunkGenerator) server.getOverworld().getChunkManager().getChunkGenerator()).reconstructedStructureBounds(), crashCopy != null);
            });
        }
        NeptuneMod.LOGGER.info("LARGE VIEW SHUTDOWN PASS: creation/hold/save/close/reopen/save/close completed without forcing Java to exit");
    }

    private static void verifyStructureBounds(net.minecraft.server.world.ServerWorld world) {
        var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
        var player = world.getPlayers().getFirst();
        var center = player.getChunkPos();
        int checked = 0;
        for (int dz = -16; dz <= 16; dz++) {
            for (int dx = -16; dx <= 16; dx++) {
                var chunk = world.getChunk(center.x + dx, center.z + dz, net.minecraft.world.chunk.ChunkStatus.FULL, false);
                if (chunk == null) { continue; }
                for (var entry : chunk.getStructureStarts().entrySet()) {
                    var start = entry.getValue();
                    if (!start.hasChildren()) { continue; }
                    var expected = NeptuneChunkGenerator.structureProtectionBounds(start, world);
                    var actual = generator.structureBounds(world, entry.getKey(), start.getPos());
                    if (expected.getMinX() != actual.getMinX() || expected.getMinY() != actual.getMinY() || expected.getMinZ() != actual.getMinZ()
                        || expected.getMaxX() != actual.getMaxX() || expected.getMaxY() != actual.getMaxY() || expected.getMaxZ() != actual.getMaxZ()) {
                        throw new AssertionError("Reconstructed protection bounds differ from the native structure at " + start.getPos());
                    }
                    checked++;
                }
            }
        }
        if (checked == 0) { throw new AssertionError("Structure-bound comparison needs actual native starts"); }
        NeptuneMod.LOGGER.info("STRUCTURE BOUNDS PASS: {} native protection masks exactly match reconstructed masks, including vertically shifted structures", checked);
    }
}
