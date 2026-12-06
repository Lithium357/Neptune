package dev.neptune.world;

import dev.neptune.NeptuneMod;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.ChunkStatus;

public final class UndergroundReferenceGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.referenceSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Underground Reference"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.ofVanilla("normal"))).findFirst().orElseThrow());
        }).create()) {
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
                int cx = (generator.model().spawn.getX() + 512) >> 4, cz = (generator.model().spawn.getZ() + 512) >> 4;

                var position = new BlockPos.Mutable();
                var differences = new java.util.TreeMap<String, Integer>();
                int checked = 0, air = 0, ores = 0;
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        var chunk = world.getChunk(cx + dx, cz + dz, ChunkStatus.CARVERS, true);
                        if (chunk.getStatus().isLaterThan(ChunkStatus.CARVERS)) { throw new AssertionError("Reference fixture must precede native decoration"); }
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int wx = (cx + dx) * 16 + x, wz = (cz + dz) * 16 + z;
                        int bed = generator.column(wx, wz).bed();
                        for (int y = Math.max(world.getBottomY(), bed - 400); y <= bed - 4; y++) {
                            position.set(wx, y, wz);
                            var actual = chunk.getBlockState(position);
                            var reference = generator.referenceBlockState(wx, y, wz);
                            checked++;
                            if (actual.isAir()) { air++; }
                            String actualName = net.minecraft.registry.Registries.BLOCK.getId(actual.getBlock()).toString();
                            if (actualName.endsWith("_ore")) { ores++; }
                            if (!actual.equals(reference)) {
                                differences.merge(actualName + " -> " + net.minecraft.registry.Registries.BLOCK.getId(reference.getBlock()), 1, Integer::sum);
                            }
                        }
                    }
                }
                    }
                }
                NeptuneMod.LOGGER.info("UNDERGROUND REFERENCE: checked={}, caveAir={}, oreBlocks={}, differences={}", checked, air, ores, differences);
                if (air == 0 || ores == 0) { throw new AssertionError("Reference test must include natural caves and vanilla ore veins"); }
                if (!differences.isEmpty()) { throw new AssertionError("Vegetation reference omits generated underground states: " + differences); }
                var metrics = generator.undergroundReferenceMetrics();
                if (metrics.hits() == 0 || metrics.misses() == 0 || metrics.peakEstimatedBytes() > generator.model().referenceCacheBytes) {
                    throw new AssertionError("Reference cache must be exercised within its configured estimated budget: " + metrics);
                }
                NeptuneMod.LOGGER.info("UNDERGROUND CACHE METRICS: {}, configuredBytes={}", metrics, generator.model().referenceCacheBytes);
                NeptuneMod.LOGGER.info("UNDERGROUND REFERENCE PASS: actual carved/ore chunk matches every sampled reference block before decoration");
            });
        }
    }
}
