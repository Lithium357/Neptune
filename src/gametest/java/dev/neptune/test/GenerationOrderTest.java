package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.world.NeptuneChunkGenerator;
import dev.neptune.world.NativeVegetationCandidates;
import dev.neptune.vegetation.AtomicVegetationCandidates;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.block.Block;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.rule.GameRules;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

public final class GenerationOrderTest implements FabricClientGameTest {
    private int[] referenceStates;
    private String referenceFeatureOrder;
    private final Map<String, List<AtomicVegetationCandidates.Candidate<NativeVegetationCandidates.NativeWrite>>> referenceCatalogs = new LinkedHashMap<>();
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.orderSmoke")) { return; }
        context.runOnClient(client -> {
            client.options.getViewDistance().setValue(2);
            client.options.getSimulationDistance().setValue(5);
        });
        Map<String, String> reference = null;
        boolean resume = Boolean.getBoolean("neptune.test.orderResume");
        for (int pass = 0; pass < 2; pass++) {
            boolean reverse = pass == 1;
            net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
            var persisted = new LinkedHashMap<String, int[]>();
            var persistedCandidates = new LinkedHashMap<String, List<AtomicVegetationCandidates.Candidate<NativeVegetationCandidates.NativeWrite>>>();
            Map<String, String> hashes = null;
            try (var game = context.worldBuilder().adjustSettings(creator -> {
                creator.setWorldName("Neptune Generation Order " + (reverse ? "Reverse" : "Forward"));
                creator.setSeed("1313165396");
                creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                    .equals(Identifier.ofVanilla("normal"))).findFirst().orElseThrow());
            }).create()) {
                save = game.getWorldSave();
                game.getServer().runCommand("gamerule minecraft:random_tick_speed 0");
                generate(game, reverse, 0, resume && !reverse ? 12 : 25);
                if (resume && !reverse) {
                    game.getServer().runOnServer(server -> {
                        var world = server.getOverworld();
                        var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
                        int cx = (generator.model().spawn.getX() + 512) >> 4, cz = (generator.model().spawn.getZ() + 512) >> 4;
                        for (int dz = -2; dz <= 2; dz++) {
                            for (int dx = -2; dx <= 2; dx++) {
                                var chunk = world.getChunkManager().getChunk(cx + dx, cz + dz, net.minecraft.world.chunk.ChunkStatus.EMPTY, false);
                                if (chunk != null) {
                                    var ownership = chunk.getAttached(dev.neptune.world.VegetationOwnership.TYPE);
                                    if (ownership != null) { persisted.put((cx + dx) + "," + (cz + dz), ownership.packed()); }
                                    var catalog = chunk.getAttached(dev.neptune.world.VegetationOwnership.CANDIDATES);
                                    if (catalog != null && !catalog.snapshot().isEmpty()) {
                                        String key = (cx + dx) + "," + (cz + dz);
                                        persistedCandidates.put(key, catalog.snapshot());
                                        var bytes = verifyCandidateCodec(catalog, "interrupted " + key);
                                        NeptuneMod.LOGGER.info("ORDER CATALOG BEFORE SAVE: chunk={}, candidates={}, nbtBytes={}, gzipBytes={}",
                                            key, catalog.snapshot().size(), bytes.nbtBytes(), bytes.gzipBytes());
                                    }
                                }
                            }
                        }
                        require(!persisted.isEmpty(), "Real ownership data exists before the interrupted save");
                        require(!persistedCandidates.isEmpty(), "Real retained candidates exist before the interrupted save");
                    });
                } else { hashes = snapshot(context, game, reverse); }
                game.getServer().runOnServer(server -> server.getOverworld().save(null, true, false));
            }
            context.waitTicks(10);
            if (resume && !reverse) {
                try (var reopened = save.open()) {
                    reopened.getServer().runOnServer(server -> {
                        var world = server.getOverworld();
                        persisted.forEach((key, packed) -> {
                            String[] parts = key.split(",");
                            var chunk = world.getChunkManager().getChunk(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), net.minecraft.world.chunk.ChunkStatus.EMPTY, true);
                            var ownership = chunk.getAttached(dev.neptune.world.VegetationOwnership.TYPE);
                            require(ownership != null && java.util.Arrays.equals(packed, ownership.packed()), "Ownership persisted exactly for " + key);
                        });
                        NeptuneMod.LOGGER.info("ORDER OWNERSHIP RELOAD PASS: {} real chunks retain exact packed priorities before resumed generation", persisted.size());
                        int candidateCount = 0;
                        for (var entry : persistedCandidates.entrySet()) {
                            String[] parts = entry.getKey().split(",");
                            var chunk = world.getChunkManager().getChunk(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                                net.minecraft.world.chunk.ChunkStatus.EMPTY, true);
                            var catalog = chunk.getAttached(dev.neptune.world.VegetationOwnership.CANDIDATES);
                            require(catalog != null && entry.getValue().equals(catalog.snapshot()),
                                "Retained candidate states/flags/depth/rank/owner persisted exactly for " + entry.getKey());
                            candidateCount += entry.getValue().size();
                        }
                        NeptuneMod.LOGGER.info("ORDER CATALOG RELOAD PASS: {} real chunks retain {} exact candidates before resumed generation",
                            persistedCandidates.size(), candidateCount);
                    });
                    generate(reopened, false, 12, 25);
                    hashes = snapshot(context, reopened, false);
                }
                context.waitTicks(10);
            }
            if (reference == null) { reference = hashes; }
            else { require(reference.equals(hashes), "Exploration-order block states differ: forward=" + reference + ", reverse=" + hashes); }
        }
        NeptuneMod.LOGGER.info("GENERATION ORDER PASS: interruptedReload={}, forward/reverse completed halo, nine full-height inner chunks, exact block-state hashes={}", resume, reference);
    }

    record CatalogBytes(int nbtBytes, int gzipBytes) { }

    /** Native named-state codec plus compressed NBT roundtrip, measured without writing another world/file. */
    static CatalogBytes verifyCandidateCodec(NativeVegetationCandidates catalog, String label) {
        var encoded = NativeVegetationCandidates.CODEC.encodeStart(net.minecraft.nbt.NbtOps.INSTANCE, catalog).getOrThrow();
        var decoded = NativeVegetationCandidates.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE, encoded).getOrThrow();
        require(catalog.snapshot().equals(decoded.snapshot()), "Native candidate codec roundtrip for " + label);
        require(encoded instanceof net.minecraft.nbt.NbtCompound, "Native candidate codec has compound root for " + label);
        try {
            var raw = new java.io.ByteArrayOutputStream();
            net.minecraft.nbt.NbtIo.write(encoded, new java.io.DataOutputStream(raw));
            var compressed = new java.io.ByteArrayOutputStream();
            net.minecraft.nbt.NbtIo.writeCompressed((net.minecraft.nbt.NbtCompound) encoded, compressed);
            var restoredNbt = net.minecraft.nbt.NbtIo.readCompressed(new java.io.ByteArrayInputStream(compressed.toByteArray()),
                net.minecraft.nbt.NbtSizeTracker.of(256L * 1024 * 1024));
            var restored = NativeVegetationCandidates.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE, restoredNbt).getOrThrow();
            require(catalog.snapshot().equals(restored.snapshot()), "Compressed native candidate NBT roundtrip for " + label);
            return new CatalogBytes(raw.size(), compressed.size());
        } catch (java.io.IOException failure) {
            throw new AssertionError("Native candidate NBT serialization for " + label, failure);
        }
    }

    private void generate(net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext game, boolean reverse, int startAt, int endAt) {
        game.getServer().runOnServer(server -> {
            var world = server.getOverworld();
            require(world.getGameRules().getValue(GameRules.RANDOM_TICK_SPEED) == 0, "Random growth disabled for generation comparison");
            var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
            String features = featureOrder(world, generator);
            if (referenceFeatureOrder == null) { referenceFeatureOrder = features; }
            require(referenceFeatureOrder.equals(features), "Biome/feature indexing changed between identical worlds");
            NeptuneMod.LOGGER.info("ORDER FEATURE INDEX: {}", features);
            int cx = (generator.model().spawn.getX() + 512) >> 4, cz = (generator.model().spawn.getZ() + 512) >> 4;
            long start = System.nanoTime();
            for (int step = startAt; step < endAt; step++) {
                int cell = reverse ? 24 - step : step;
                world.getChunk(cx + cell % 5 - 2, cz + cell / 5 - 2);
            }
            NeptuneMod.LOGGER.info("ORDER ASSEMBLY METRICS: {}", generator.assemblyMetrics());
            NeptuneMod.LOGGER.info("ORDER GENERATION: reverse={}, requests={}..{}, milliseconds={}", reverse, startAt, endAt, (System.nanoTime() - start) / 1e6);
        });
    }

    private Map<String, String> snapshot(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext game, boolean compare) {
        context.waitTicks(20);
        var hashes = new LinkedHashMap<String, String>();
        game.getServer().runOnServer(server -> {
            var world = server.getOverworld();
            var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
            fingerprint(world, (generator.model().spawn.getX() + 512) >> 4, (generator.model().spawn.getZ() + 512) >> 4, hashes, compare);
        });
        return hashes;
    }
    private void fingerprint(ServerWorld world, int cx, int cz, Map<String, String> output, boolean compare) {
        int logs = 0, index = 0, differences = 0, undergroundDifferences = 0, invalidPlants = 0, candidateCount = 0;
        var histogram = new java.util.TreeMap<String, Integer>();
        if (!compare) { referenceStates = new int[9 * 256 * world.getHeight()]; }
        var pos = new BlockPos.Mutable();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                var chunk = world.getChunk(cx + dx, cz + dz);
                String chunkKey = (cx + dx) + "," + (cz + dz);
                var catalog = chunk.getAttached(dev.neptune.world.VegetationOwnership.CANDIDATES);
                List<AtomicVegetationCandidates.Candidate<NativeVegetationCandidates.NativeWrite>> candidateSnapshot =
                    catalog == null ? List.of() : catalog.snapshot();
                candidateCount += candidateSnapshot.size();
                if (compare) {
                    require(candidateSnapshot.equals(referenceCatalogs.get(chunkKey)), "Completed inner catalog differs across request orders for " + chunkKey);
                } else { referenceCatalogs.put(chunkKey, candidateSnapshot); }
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
                            if (state.getBlock() instanceof net.minecraft.block.PlantBlock && !state.canPlaceAt(world, pos)) {
                                invalidPlants++;
                                if (invalidPlants <= 8) { NeptuneMod.LOGGER.info("ORDER INVALID PLANT: {} at {}", state, pos); }
                            }
                        }
                    }
                }
                output.put((cx + dx) + "," + (cz + dz), java.util.HexFormat.of().formatHex(hash.digest()));
            }
        }
        NeptuneMod.LOGGER.info("ORDER DIFFERENCES: total={}, below-surface-minus-five={}, histogram={}", differences, undergroundDifferences, histogram);
        require(invalidPlants == 0, "Natural plants retain valid support, invalid=" + invalidPlants);
        require(logs > 0, "Comparison includes naturally generated trees");
        require(candidateCount > 0, "Comparison includes retained native vegetation proposals");
        NeptuneMod.LOGGER.info("ORDER INNER CATALOGS: reverse={}, chunks=9, exactCandidates={}", compare, candidateCount);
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
