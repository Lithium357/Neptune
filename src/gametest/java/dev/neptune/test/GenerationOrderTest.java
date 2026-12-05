package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.world.NeptuneChunkGenerator;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.block.Block;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameRules;

import java.util.LinkedHashMap;
import java.util.Map;

public final class GenerationOrderTest implements FabricClientGameTest {
    private int[] referenceStates;
    private String referenceFeatureOrder;
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.orderSmoke")) { return; }
        context.runOnClient(client -> {
            client.options.getViewDistance().setValue(2);
            client.options.getSimulationDistance().setValue(5);
        });
        Map<String, String> reference = null;
        for (int pass = 0; pass < 2; pass++) {
            boolean reverse = pass == 1;
            try (var game = context.worldBuilder().adjustSettings(creator -> {
                creator.setWorldName("Neptune Generation Order " + (reverse ? "Reverse" : "Forward"));
                creator.setSeed("1313165396");
                creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                    .equals(Identifier.ofVanilla("normal"))).findFirst().orElseThrow());
            }).create()) {
                game.getServer().runCommand("gamerule randomTickSpeed 0");
                game.getServer().runOnServer(server -> {
                    require(server.getOverworld().getGameRules().getInt(GameRules.RANDOM_TICK_SPEED) == 0, "Random growth disabled for generation comparison");
                    var world = server.getOverworld();
                    var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
                    String features = featureOrder(world, generator);
                    if (referenceFeatureOrder == null) { referenceFeatureOrder = features; }
                    require(referenceFeatureOrder.equals(features), "Biome/feature indexing changed between identical worlds");
                    NeptuneMod.LOGGER.info("ORDER FEATURE INDEX: {}", features);
                    int cx = (generator.model().spawn.getX() + 512) >> 4;
                    int cz = (generator.model().spawn.getZ() + 512) >> 4;
                    long start = System.nanoTime();
                    for (int step = 0; step < 25; step++) {
                        int cell = reverse ? 24 - step : step;
                        world.getChunk(cx + cell % 5 - 2, cz + cell / 5 - 2);
                    }
                    NeptuneMod.LOGGER.info("ORDER ASSEMBLY METRICS: {}", generator.assemblyMetrics());
                    NeptuneMod.LOGGER.info("ORDER GENERATION: reverse={}, 25 full chunks with engine dependency halo, milliseconds={}", reverse, (System.nanoTime() - start) / 1e6);
                });
                context.waitTicks(20);
                var hashes = new LinkedHashMap<String, String>();
                game.getServer().runOnServer(server -> {
                    var world = server.getOverworld();
                    var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
                    fingerprint(world, (generator.model().spawn.getX() + 512) >> 4, (generator.model().spawn.getZ() + 512) >> 4, hashes, reverse);
                });
                if (reference == null) { reference = hashes; }
                else { require(reference.equals(hashes), "Exploration-order block states differ: forward=" + reference + ", reverse=" + hashes); }
                game.getServer().runOnServer(server -> server.getOverworld().save(null, true, false));
            }
            context.waitTicks(10);
        }
        NeptuneMod.LOGGER.info("GENERATION ORDER PASS: forward/reverse completed halo, nine full-height inner chunks, exact block-state hashes={}", reference);
    }

    private void fingerprint(ServerWorld world, int cx, int cz, Map<String, String> output, boolean compare) {
        int logs = 0, index = 0, differences = 0, undergroundDifferences = 0;
        var histogram = new java.util.TreeMap<String, Integer>();
        if (!compare) { referenceStates = new int[9 * 256 * world.getHeight()]; }
        var pos = new BlockPos.Mutable();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                var chunk = world.getChunk(cx + dx, cz + dz);
                java.security.MessageDigest hash;
                try { hash = java.security.MessageDigest.getInstance("SHA-256"); }
                catch (java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
                for (int y = world.getBottomY(); y <= world.getTopYInclusive(); y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            var state = chunk.getBlockState(pos.set((cx + dx) * 16 + x, y, (cz + dz) * 16 + z));
                            int id = Block.getRawIdFromState(state);
                            if (compare && referenceStates[index] != id) {
                                var previous = Block.getStateFromRawId(referenceStates[index]);
                                differences++;
                                histogram.merge(net.minecraft.registry.Registries.BLOCK.getId(previous.getBlock()) + " -> " + net.minecraft.registry.Registries.BLOCK.getId(state.getBlock()), 1, Integer::sum);
                                if (y < ((NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator()).column(pos.getX(), pos.getZ()).bed() - 5) { undergroundDifferences++; }
                                if (differences <= 16) { NeptuneMod.LOGGER.info("ORDER BLOCK DIFFERENCE: {}: {} -> {}", pos, previous, state); }
                            }
                            if (!compare) { referenceStates[index] = id; }
                            index++;
                            hash.update((byte) id); hash.update((byte) (id >>> 8)); hash.update((byte) (id >>> 16)); hash.update((byte) (id >>> 24));
                            if (state.isIn(BlockTags.LOGS)) { logs++; }
                        }
                    }
                }
                output.put((cx + dx) + "," + (cz + dz), java.util.HexFormat.of().formatHex(hash.digest()));
            }
        }
        NeptuneMod.LOGGER.info("ORDER DIFFERENCES: total={}, below-surface-minus-five={}, histogram={}", differences, undergroundDifferences, histogram);
        require(logs > 0, "Comparison includes naturally generated trees");
        NeptuneMod.LOGGER.info("ORDER FINGERPRINT: chunks={}, full-height blocks={}, natural log blocks={}, hashes={}", output.size(), 9L * 256 * world.getHeight(), logs, output);
    }

    private static String featureOrder(ServerWorld world, NeptuneChunkGenerator generator) {
        try {
            var field = net.minecraft.world.gen.chunk.ChunkGenerator.class.getDeclaredField("indexedFeaturesListSupplier");
            field.setAccessible(true);
            var supplier = (java.util.function.Supplier<?>) field.get(generator);
            var stages = (java.util.List<?>) supplier.get();
            var registry = world.getRegistryManager().getOrThrow(net.minecraft.registry.RegistryKeys.PLACED_FEATURE);
            var result = new StringBuilder();
            for (int index = 0; index < stages.size(); index++) {
                var stage = (net.minecraft.world.gen.feature.util.PlacedFeatureIndexer.IndexedFeatures) stages.get(index);
                result.append(index).append(':');
                stage.features().forEach(feature -> result.append(registry.getId(feature)).append(','));
                result.append(';');
            }
            return result.toString();
        } catch (ReflectiveOperationException failure) { throw new AssertionError("Unable to inspect exact-version feature indexing", failure); }
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
