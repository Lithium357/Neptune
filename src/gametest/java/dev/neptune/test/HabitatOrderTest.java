package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.landscape.LandscapeBiome;
import dev.neptune.landscape.LandscapeField;
import dev.neptune.world.NeptuneChunkGenerator;
import dev.neptune.world.NativeVegetationCandidates;
import dev.neptune.vegetation.AtomicVegetationCandidates;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.block.Block;
import net.minecraft.block.PlantBlock;
import net.minecraft.block.Blocks;
import net.minecraft.block.TallPlantBlock;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

public final class HabitatOrderTest implements FabricClientGameTest {
    private final Map<String, int[]> reference = new LinkedHashMap<>();
    private final Map<String, BlockPos> centers = new LinkedHashMap<>();
    private final Map<String, List<AtomicVegetationCandidates.Candidate<NativeVegetationCandidates.NativeWrite>>> referenceCatalogs = new LinkedHashMap<>();
    private static final LandscapeBiome[] HABITATS = {LandscapeBiome.JUNGLE, LandscapeBiome.DESERT, LandscapeBiome.TAIGA, LandscapeBiome.DEEP_OCEAN};

    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.habitatSmoke")) { return; }
        NetworkSynchronizerChecks.verifyLostWakeup();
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
                        for (var habitat : HABITATS) { centers.put(habitat.name(), find(world, generator, habitat)); }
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
                        long candidateCount = 0, completeFerns = 0, suppressedFerns = 0, completeKelpColumns = 0, suppressedKelpColumns = 0, nbtBytes = 0, gzipBytes = 0;
                        int[] first = reference.computeIfAbsent(habitat.name(), ignored -> new int[9 * 256 * world.getHeight()]);
                        var types = new java.util.TreeMap<String, Integer>();
                        var pos = new BlockPos.Mutable();
                        java.security.MessageDigest digest;
                        try { digest = java.security.MessageDigest.getInstance("SHA-256"); }
                        catch (java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
                        for (int dz = -1; dz <= 1; dz++) {
                            for (int dx = -1; dx <= 1; dx++) {
                                var chunk = world.getChunk(cx + dx, cz + dz);
                                var catalogStats = verifyCatalog(world, chunk, habitat, reverse);
                                candidateCount += catalogStats.candidates();
                                completeFerns += catalogStats.completeFerns();
                                suppressedFerns += catalogStats.suppressedFerns();
                                completeKelpColumns += catalogStats.completeKelpColumns();
                                suppressedKelpColumns += catalogStats.suppressedKelpColumns();
                                nbtBytes += catalogStats.nbtBytes();
                                gzipBytes += catalogStats.gzipBytes();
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
                                            boolean plant = state.getBlock() instanceof PlantBlock || state.getBlock() instanceof net.minecraft.block.AbstractPlantPartBlock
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
                        NeptuneMod.LOGGER.info("HABITAT CATALOGS: {}, reverse={}, chunks=9, candidates={}, completeFernProposals={}, leafSuppressedFernProposals={}, completeKelpColumns={}, seagrassSuppressedKelpColumns={}, nbtBytes={}, gzipBytes={}",
                            habitat, reverse, candidateCount, completeFerns, suppressedFerns, completeKelpColumns, suppressedKelpColumns, nbtBytes, gzipBytes);
                        require(plants > 0, "Natural vegetation present in " + habitat);
                        if (habitat == LandscapeBiome.JUNGLE || habitat == LandscapeBiome.TAIGA) { require(logs > 0, "Natural trees present in " + habitat); }
                        require(invalid == 0, "Natural plants retain valid support in " + habitat + ": " + invalid);
                        require(differences == 0, "Habitat order differs in " + habitat + ": " + differences);
                        require(candidateCount > 0, "Native retained candidates present in " + habitat);
                        if (habitat == LandscapeBiome.TAIGA) {
                            require(completeFerns > 0, "Taiga retains complete native fern proposals");
                            require(suppressedFerns > 0, "Taiga exercises native fern/canopy conflict with complete retained proposals");
                        }
                        if (habitat == LandscapeBiome.DEEP_OCEAN) {
                            require(types.getOrDefault("minecraft:kelp", 0) > 0 && types.getOrDefault("minecraft:kelp_plant", 0) > 0,
                                "Deep ocean retains actual valid kelp heads and bodies");
                            require(completeKelpColumns > 0, "Deep ocean retains complete native kelp-column proposals");
                            require(suppressedKelpColumns > 0, "Deep ocean exercises retained kelp-column/seagrass conflict");
                        }
                    }
                    verifyRockyTaiga(world);
                });
            }
            context.waitTicks(10);
        }
        NeptuneMod.LOGGER.info("HABITAT ORDER PASS: jungle/desert/taiga/deep-ocean, natural plants/support, nine full-height chunks per region, opposite request orders");
    }

    private record CatalogStats(int candidates, int completeFerns, int suppressedFerns, int completeKelpColumns,
        int suppressedKelpColumns, int nbtBytes, int gzipBytes) { }

    private CatalogStats verifyCatalog(net.minecraft.server.world.ServerWorld world, net.minecraft.world.chunk.Chunk chunk,
        LandscapeBiome habitat, boolean reverse) {
        var catalog = chunk.getAttached(dev.neptune.world.VegetationOwnership.CANDIDATES);
        List<AtomicVegetationCandidates.Candidate<NativeVegetationCandidates.NativeWrite>> snapshot = catalog == null ? List.of() : catalog.snapshot();
        String key = habitat.name() + ":" + chunk.getPos().x + "," + chunk.getPos().z;
        if (reverse) {
            require(snapshot.equals(referenceCatalogs.get(key)), "Native candidate states/flags/depth/rank/owner differ by request order for " + key);
        } else { referenceCatalogs.put(key, snapshot); }
        int nbtBytes = 0, gzipBytes = 0;
        if (catalog != null && !snapshot.isEmpty()) {
            var bytes = GenerationOrderTest.verifyCandidateCodec(catalog, key);
            nbtBytes = bytes.nbtBytes();
            gzipBytes = bytes.gzipBytes();
        }
        var byOwnerPosition = new java.util.HashMap<Integer, AtomicVegetationCandidates.Candidate<NativeVegetationCandidates.NativeWrite>>();
        for (var candidate : snapshot) { byOwnerPosition.put(candidate.position() * 9 + candidate.owner(), candidate); }
        int completeFerns = 0, suppressedFerns = 0;
        for (var lower : snapshot) {
            var lowerState = lower.state().state();
            if (!lowerState.isOf(Blocks.LARGE_FERN) || lowerState.get(TallPlantBlock.HALF) != DoubleBlockHalf.LOWER) { continue; }
            var upper = byOwnerPosition.get((lower.position() + 256) * 9 + lower.owner());
            if (upper == null || upper.rank() != lower.rank() || !upper.state().state().isOf(Blocks.LARGE_FERN)
                || upper.state().state().get(TallPlantBlock.HALF) != DoubleBlockHalf.UPPER) { continue; }
            completeFerns++;
            var position = new BlockPos(chunk.getPos().getStartX() + (lower.position() & 15),
                world.getBottomY() + lower.position() / 256, chunk.getPos().getStartZ() + (lower.position() / 16 & 15));
            var actualLower = chunk.getBlockState(position);
            var actualUpper = chunk.getBlockState(position.up());
            if (actualLower.isIn(BlockTags.LEAVES) || actualUpper.isIn(BlockTags.LEAVES)) {
                boolean retainedCanopy = false;
                for (int owner = 0; owner < 9; owner++) {
                    var atLower = byOwnerPosition.get(lower.position() * 9 + owner);
                    var atUpper = byOwnerPosition.get((lower.position() + 256) * 9 + owner);
                    if (atLower != null && atLower.priority() > lower.priority() && atLower.state().state().isIn(BlockTags.LEAVES)
                        || atUpper != null && atUpper.priority() > lower.priority() && atUpper.state().state().isIn(BlockTags.LEAVES)) {
                        retainedCanopy = true;
                    }
                }
                require(retainedCanopy, "Canopy-suppressed fern retains its higher-priority leaf proposal at " + position);
                require(!(actualLower.isOf(Blocks.LARGE_FERN) && actualLower.get(TallPlantBlock.HALF) == DoubleBlockHalf.LOWER),
                    "Canopy conflict leaves no orphan fern LOWER at " + position);
                require(!(actualUpper.isOf(Blocks.LARGE_FERN) && actualUpper.get(TallPlantBlock.HALF) == DoubleBlockHalf.UPPER),
                    "Canopy conflict leaves no orphan fern UPPER at " + position.up());
                suppressedFerns++;
            }
        }
        int completeKelpColumns = 0, suppressedKelpColumns = 0;
        for (var base : snapshot) {
            if (!isKelp(base.state().state())) { continue; }
            var previous = base.position() < 256 ? null : byOwnerPosition.get((base.position() - 256) * 9 + base.owner());
            if (previous != null && previous.rank() == base.rank() && isKelp(previous.state().state())) { continue; }
            var members = new java.util.ArrayList<AtomicVegetationCandidates.Candidate<NativeVegetationCandidates.NativeWrite>>();
            var member = base;
            while (member != null && member.rank() == base.rank() && isKelp(member.state().state())) {
                members.add(member);
                member = byOwnerPosition.get((member.position() + 256) * 9 + base.owner());
            }
            if (!members.getLast().state().state().isOf(Blocks.KELP)
                || members.subList(0, members.size() - 1).stream().anyMatch(body -> !body.state().state().isOf(Blocks.KELP_PLANT))) { continue; }
            completeKelpColumns++;
            boolean seagrassConflict = false;
            for (var candidate : members) {
                var position = catalogPosition(world, chunk, candidate.position());
                var actual = chunk.getBlockState(position);
                if (!actual.isOf(Blocks.SEAGRASS) && !actual.isOf(Blocks.TALL_SEAGRASS)) { continue; }
                for (int owner = 0; owner < 9; owner++) {
                    var alternative = byOwnerPosition.get(candidate.position() * 9 + owner);
                    if (alternative != null && alternative.priority() > candidate.priority()
                        && alternative.state().state().isOf(actual.getBlock())) { seagrassConflict = true; }
                }
            }
            if (seagrassConflict) {
                for (var candidate : members) {
                    var position = catalogPosition(world, chunk, candidate.position());
                    require(!isKelp(chunk.getBlockState(position)), "Suppressed native kelp column leaves no disconnected segment at " + position);
                }
                suppressedKelpColumns++;
            }
        }
        return new CatalogStats(snapshot.size(), completeFerns, suppressedFerns, completeKelpColumns, suppressedKelpColumns, nbtBytes, gzipBytes);
    }

    private static boolean isKelp(net.minecraft.block.BlockState state) { return state.isOf(Blocks.KELP) || state.isOf(Blocks.KELP_PLANT); }

    private static BlockPos catalogPosition(net.minecraft.server.world.ServerWorld world, net.minecraft.world.chunk.Chunk chunk, int position) {
        return new BlockPos(chunk.getPos().getStartX() + (position & 15), world.getBottomY() + position / 256,
            chunk.getPos().getStartZ() + (position / 16 & 15));
    }
    private static BlockPos find(net.minecraft.server.world.ServerWorld world, NeptuneChunkGenerator generator, LandscapeBiome habitat) {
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
            if (generator.column(x, z).sample().biome() != habitat) { continue; }
            if (habitat == LandscapeBiome.JUNGLE || habitat == LandscapeBiome.TAIGA) {
                int y = generator.getHeight(x, z, net.minecraft.world.Heightmap.Type.OCEAN_FLOOR_WG, world, world.getChunkManager().getNoiseConfig());
                var ground = generator.getColumnSample(x, z, world, world.getChunkManager().getNoiseConfig()).getState(y - 1);
                if (!ground.isIn(BlockTags.DIRT)) { continue; }
                NeptuneMod.LOGGER.info("HABITAT FOREST SOIL: {} x={} z={} plantingY={} ground={}", habitat, x, z, y, ground);
            }
            return new BlockPos(x, 0, z);
        }
        throw new AssertionError("No actual habitat fixture found for " + habitat);
    }

    private static void verifyRockyTaiga(net.minecraft.server.world.ServerWorld world) {
        var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
        int x = 27576, z = 44472;
        var column = generator.column(x, z);
        require(column.sample().biome() == LandscapeBiome.TAIGA, "Recorded rocky taiga control remains in its climate band");
        int y = generator.getHeight(x, z, net.minecraft.world.Heightmap.Type.OCEAN_FLOOR_WG, world, world.getChunkManager().getNoiseConfig());
        var position = new BlockPos(x, y, z);
        var predicted = generator.getColumnSample(x, z, world, world.getChunkManager().getNoiseConfig()).getState(y - 1);
        require(!predicted.isIn(BlockTags.DIRT) && !world.getBlockState(position.down()).isIn(BlockTags.DIRT), "Rocky control has actual non-soil ground");
        require(!net.minecraft.block.Blocks.SPRUCE_SAPLING.getDefaultState().canPlaceAt(world, position), "Native spruce correctly rejects bare rock");
        NeptuneMod.LOGGER.info("ROCKY TAIGA CONTROL PASS: {} ground={} roughness={}; soil-bearing forest tested separately", position,
            world.getBlockState(position.down()), column.sample().roughness());
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
