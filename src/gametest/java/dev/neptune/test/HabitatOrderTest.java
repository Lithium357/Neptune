package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.landscape.LandscapeBiome;
import dev.neptune.landscape.LandscapeField;
import dev.neptune.world.NeptuneChunkGenerator;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.block.Block;
import net.minecraft.block.PlantBlock;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.LinkedHashMap;
import java.util.Map;

public final class HabitatOrderTest implements FabricClientGameTest {
    private final Map<String, int[]> reference = new LinkedHashMap<>();
    private final Map<String, BlockPos> centers = new LinkedHashMap<>();
    private static final LandscapeBiome[] HABITATS = {LandscapeBiome.JUNGLE, LandscapeBiome.DESERT, LandscapeBiome.TAIGA, LandscapeBiome.DEEP_OCEAN};

    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.habitatSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        for (int pass = 0; pass < 2; pass++) {
            boolean reverse = pass == 1;
            try (var game = context.worldBuilder().adjustSettings(creator -> {
                creator.setWorldName("Neptune Habitat Order " + (reverse ? "Reverse" : "Forward"));
                creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                    .equals(Identifier.ofVanilla("normal"))).findFirst().orElseThrow());
            }).create()) {
                game.getServer().runCommand("gamerule minecraft:random_tick_speed 0");
                game.getServer().runOnServer(server -> {
                    var world = server.getOverworld();
                    var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
                    if (centers.isEmpty()) {
                        for (var habitat : HABITATS) { centers.put(habitat.name(), find(generator, habitat)); }
                        NeptuneMod.LOGGER.info("HABITAT FIXTURES: {}", centers);
                    }
                    for (var habitat : HABITATS) {
                        var center = centers.get(habitat.name());
                        int cx = center.getX() >> 4, cz = center.getZ() >> 4;
                        long start = System.nanoTime();
                        for (int step = 0; step < 25; step++) {
                            int cell = reverse ? 24 - step : step;
                            world.getChunk(cx + cell % 5 - 2, cz + cell / 5 - 2);
                        }
                        NeptuneMod.LOGGER.info("HABITAT GENERATED: {}, reverse={}, milliseconds={}", habitat, reverse, (System.nanoTime() - start) / 1e6);
                    }
                    NeptuneMod.LOGGER.info("HABITAT REFERENCE CACHE: {}", ((NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator()).undergroundReferenceMetrics());
                });
                context.waitTicks(20);
                game.getServer().runOnServer(server -> {
                    var world = server.getOverworld();
                    for (var habitat : HABITATS) {
                        var center = centers.get(habitat.name());
                        int cx = center.getX() >> 4, cz = center.getZ() >> 4;
                        int index = 0, differences = 0, plants = 0, logs = 0, invalid = 0;
                        int[] first = reference.computeIfAbsent(habitat.name(), ignored -> new int[9 * 256 * world.getHeight()]);
                        var types = new java.util.TreeMap<String, Integer>();
                        var pos = new BlockPos.Mutable();
                        java.security.MessageDigest digest;
                        try { digest = java.security.MessageDigest.getInstance("SHA-256"); }
                        catch (java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
                        for (int dz = -1; dz <= 1; dz++) {
                            for (int dx = -1; dx <= 1; dx++) {
                                var chunk = world.getChunk(cx + dx, cz + dz);
                                for (int y = world.getBottomY(); y <= world.getTopYInclusive(); y++) {
                                    for (int z = 0; z < 16; z++) {
                                        for (int x = 0; x < 16; x++) {
                                            pos.set((cx + dx) * 16 + x, y, (cz + dz) * 16 + z);
                                            var state = chunk.getBlockState(pos);
                                            int id = Block.getRawIdFromState(state);
                                            if (reverse && first[index] != id) {
                                                differences++;
                                                if (differences <= 8) { NeptuneMod.LOGGER.info("HABITAT DIFFERENCE: {} {}: {} -> {}", habitat, pos, Block.getStateFromRawId(first[index]), state); }
                                            }
                                            if (!reverse) { first[index] = id; }
                                            index++;
                                            digest.update((byte) id); digest.update((byte) (id >>> 8)); digest.update((byte) (id >>> 16)); digest.update((byte) (id >>> 24));
                                            if (state.isIn(BlockTags.LOGS)) { logs++; }
                                            boolean plant = state.getBlock() instanceof PlantBlock || state.getBlock() instanceof net.minecraft.block.AbstractPlantBlock
                                                || state.getBlock() instanceof net.minecraft.block.VineBlock || state.getBlock() instanceof net.minecraft.block.CactusBlock
                                                || state.getBlock() instanceof net.minecraft.block.SugarCaneBlock;
                                            if (plant) {
                                                plants++; types.merge(net.minecraft.registry.Registries.BLOCK.getId(state.getBlock()).toString(), 1, Integer::sum);
                                                if (!state.canPlaceAt(world, pos)) {
                                                    invalid++;
                                                    if (invalid <= 8) {
                                                        NeptuneMod.LOGGER.info("HABITAT INVALID PLANT: {} {} at {}", habitat, state, pos);
                                                        NeptuneMod.LOGGER.info("HABITAT SUPPORT CONTEXT: above={}, north={}, east={}, south={}, west={}",
                                                            world.getBlockState(pos.up()), world.getBlockState(pos.north()), world.getBlockState(pos.east()),
                                                            world.getBlockState(pos.south()), world.getBlockState(pos.west()));
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        NeptuneMod.LOGGER.info("HABITAT RESULT: {}, reverse={}, states={}, differences={}, logs={}, plants={}, invalid={}, types={}, hash={}", habitat, reverse,
                            index, differences, logs, plants, invalid, types, java.util.HexFormat.of().formatHex(digest.digest()));
                        require(plants > 0, "Natural vegetation present in " + habitat);
                        if (habitat == LandscapeBiome.JUNGLE || habitat == LandscapeBiome.TAIGA) { require(logs > 0, "Natural trees present in " + habitat); }
                        require(invalid == 0, "Natural plants retain valid support in " + habitat + ": " + invalid);
                        require(differences == 0, "Habitat order differs in " + habitat + ": " + differences);
                    }
                });
            }
            context.waitTicks(10);
        }
        NeptuneMod.LOGGER.info("HABITAT ORDER PASS: jungle/desert/taiga/deep-ocean, natural plants/support, nine full-height chunks per region, opposite request orders");
    }
    private static BlockPos find(NeptuneChunkGenerator generator, LandscapeBiome habitat) {
        var model = generator.model();
        var candidates = new java.util.ArrayList<Integer>();
        for (int cell = 0; cell < model.landscape.width() * model.landscape.height(); cell++) {
            if (model.landscape.value(LandscapeField.BIOME, cell) == habitat.ordinal()) { candidates.add(cell); }
        }
        NeptuneMod.LOGGER.info("HABITAT COARSE COVERAGE: {} has {} candidate cells", habitat, candidates.size());
        candidates.sort(java.util.Comparator.comparingLong(cell -> {
            long x = -model.settings.width() / 2 + cell % model.landscape.width() * model.landscape.spacing();
            long z = -model.settings.length() / 2 + cell / model.landscape.width() * model.landscape.spacing();
            return x * x + z * z;
        }));
        for (int cell : candidates) {
            int x = -model.settings.width() / 2 + cell % model.landscape.width() * model.landscape.spacing();
            int z = -model.settings.length() / 2 + cell / model.landscape.width() * model.landscape.spacing();
            if (generator.column(x, z).sample().biome() == habitat) { return new BlockPos(x, 0, z); }
        }
        throw new AssertionError("No actual habitat fixture found for " + habitat);
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
