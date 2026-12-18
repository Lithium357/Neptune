package dev.neptune.world.cubic;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.neptune.cubic.*;
import dev.neptune.geography.GeographicTerrain;
import dev.neptune.mixin.CubeTreeFeatureAccess;
import net.minecraft.block.*;
import net.minecraft.registry.*;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.*;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.gen.feature.*;
import net.minecraft.world.gen.foliage.FoliagePlacer;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;

/** Immutable-terrain native tree proposals. No neighboring cube or live-world access. */
public final class NativeCubeForest {
    private final GeographicTerrain terrain;
    private final CubeTreeSettings settings;
    private final List<TreeFeatureConfig> configurations;
    private record Origin(BlockPos position, long seed, int feature) { }
    private record Write(BlockState state, int rank) { }
    private record Winner(Write write, long owner) { }

    public static CubeTreeSettings capture(RegistryWrapper.WrapperLookup registries) {
        var registry = registries.getOrThrow(RegistryKeys.CONFIGURED_FEATURE);
        var ops = RegistryOps.of(JsonOps.INSTANCE, registries); var encoded = new ArrayList<String>();
        for (String name : CubeTreeSettings.FEATURES) {
            var configured = registry.getOrThrow(RegistryKey.of(RegistryKeys.CONFIGURED_FEATURE, Identifier.ofVanilla(name))).value();
            if (configured.feature() != Feature.TREE || !(configured.config() instanceof TreeFeatureConfig tree)) { throw new IllegalStateException("Expected native tree " + name); }
            requireGeometry(tree); encoded.add(TreeFeatureConfig.CODEC.encodeStart(ops, tree).getOrThrow().toString());
        }
        return new CubeTreeSettings(1, 8, 12, 24, 8192, encoded);
    }
    public NativeCubeForest(GeographicTerrain terrain, CubeTreeSettings settings, RegistryWrapper.WrapperLookup registries) {
        this.terrain = terrain; this.settings = settings;
        var ops = RegistryOps.of(JsonOps.INSTANCE, registries);
        configurations = settings.configurations().stream().map(value -> {
            var tree = TreeFeatureConfig.CODEC.parse(ops, JsonParser.parseString(value)).getOrThrow(); requireGeometry(tree); return tree;
        }).toList();
    }
    private static void requireGeometry(TreeFeatureConfig tree) {
        if (!tree.decorators.isEmpty() || tree.rootPlacer.isPresent()) { throw new IllegalArgumentException("Tree geometry revision1 requires its frozen decorator-free native configuration"); }
    }
    private static long mix(long value) {
        value = (value ^ value >>> 30) * 0xbf58476d1ce4e5b9L;
        value = (value ^ value >>> 27) * 0x94d049bb133111ebL;
        return value ^ value >>> 31;
    }
    private List<Origin> origins(int cubeX, int cubeZ) throws IOException {
        int minX = cubeX * 16 - settings.radius(), minZ = cubeZ * 16 - settings.radius();
        var result = new ArrayList<Origin>(); var bounds = terrain.settings();
        for (int gz = Math.floorDiv(minZ, settings.spacing()); gz <= Math.floorDiv(cubeZ * 16 + 15 + settings.radius(), settings.spacing()); gz++) {
            for (int gx = Math.floorDiv(minX, settings.spacing()); gx <= Math.floorDiv(cubeX * 16 + 15 + settings.radius(), settings.spacing()); gx++) {
                long seed = mix(bounds.seed() ^ (long) gx * 0x632be59bd9b4e019L ^ (long) gz * 0x9e3779b97f4a7c15L);
                int x = gx * settings.spacing() + (int) Math.floorMod(seed, settings.spacing());
                int z = gz * settings.spacing() + (int) Math.floorMod(mix(seed), settings.spacing());
                if (!bounds.contains(x - settings.radius() - 2, z - settings.radius() - 2) || !bounds.contains(x + settings.radius() + 2, z + settings.radius() + 2)) { continue; }
                var column = terrain.column(x, z); var sample = column.sample();
                if (column.water(bounds.seaLevel()) != Integer.MIN_VALUE || column.ice() != Integer.MIN_VALUE || column.bed() + settings.height() > bounds.maximumY()) { continue; }
                int chance = switch (sample.biome()) {
                    case FOREST, BIRCH_FOREST -> 800;
                    case TAIGA, JUNGLE -> 850;
                    case SWAMP -> 450;
                    case SAVANNA -> 180;
                    case PLAINS -> 60;
                    default -> 0;
                };
                if (Math.floorMod(mix(seed + 1), 1000) >= chance) { continue; }
                var ground = dev.neptune.world.TerrainBlockPalette.state(bounds, sample, column.bed(), column.ice(), terrain.surface(x, z), x, column.bed(), z, Blocks.STONE.getDefaultState());
                if (!ground.isOf(Blocks.GRASS_BLOCK) && !ground.isOf(Blocks.DIRT)) { continue; }
                int feature = switch (sample.biome()) {
                    case BIRCH_FOREST -> 1;
                    case TAIGA -> Math.floorMod(mix(seed + 2), 3) == 0 ? 3 : 2;
                    case SAVANNA -> 4;
                    case JUNGLE -> 5;
                    default -> Math.floorMod(mix(seed + 2), 4) == 0 ? 1 : 0;
                };
                result.add(new Origin(new BlockPos(x, column.bed() + 1, z), seed, feature));
            }
        }
        return result;
    }
    void potential(int cubeX, int cubeZ, int[] potential) throws IOException {
        for (var origin : origins(cubeX, cubeZ)) {
            for (int cell = 0; cell < 256; cell++) {
                if (Math.abs(cubeX * 16 + cell % 16 - origin.position.getX()) <= settings.radius()
                    && Math.abs(cubeZ * 16 + cell / 16 - origin.position.getZ()) <= settings.radius()) {
                    potential[cell] = Math.max(potential[cell], origin.position.getY() + settings.height());
                }
            }
        }
    }
    Map<Integer, BlockState> sample(CubeWorldDefinition definition, CubePosition cube, Function<BlockPos, BlockState> base) throws IOException {
        var winners = new HashMap<Integer, Winner>();
        for (var origin : origins(cube.x(), cube.z())) {
            if (origin.position.getY() > cube.minBlockY() + 16 || origin.position.getY() + settings.height() < cube.minBlockY()) { continue; }
            var plan = new Plan(definition, origin.position, settings, base); var world = CubeTreeWorld.create(plan);
            var roots = new HashSet<BlockPos>(); var logs = new HashSet<BlockPos>(); var leaves = new HashSet<BlockPos>();
            var placer = new FoliagePlacer.BlockPlacer() {
                @Override public void placeBlock(BlockPos position, BlockState state) { leaves.add(position.toImmutable()); plan.put(position, state); }
                @Override public boolean hasPlacedBlock(BlockPos position) { return leaves.contains(position); }
            };
            boolean generated = ((CubeTreeFeatureAccess) (Object) Feature.TREE).neptune$geometry(world, Random.create(origin.seed), origin.position,
                (position, state) -> { roots.add(position.toImmutable()); plan.put(position, state); },
                (position, state) -> { logs.add(position.toImmutable()); plan.put(position, state); }, placer, configurations.get(origin.feature));
            if (!generated || logs.isEmpty()) { continue; }
            var box = BlockBox.encompassPositions(plan.writes.keySet()).orElseThrow();
            CubeTreeFeatureAccess.neptune$leafDistances(world, box, logs, Set.of(), roots);
            for (var entry : plan.writes.entrySet()) {
                var pos = entry.getKey();
                if (CubePosition.fromBlock(pos.getX(), pos.getY(), pos.getZ()).equals(cube)) {
                    int index = Math.floorMod(pos.getY(), 16) * 256 + Math.floorMod(pos.getZ(), 16) * 16 + Math.floorMod(pos.getX(), 16);
                    var previous = winners.get(index); var write = entry.getValue();
                    if (previous == null || write.rank > previous.write.rank || write.rank == previous.write.rank && Long.compareUnsigned(origin.seed, previous.owner) < 0) {
                        winners.put(index, new Winner(write, origin.seed));
                    }
                }
            }
        }
        var result = new HashMap<Integer, BlockState>(); winners.forEach((key, value) -> result.put(key, value.write.state)); return result;
    }
    public static final class Plan {
        final CubeWorldDefinition definition;
        private final BlockPos origin;
        private final CubeTreeSettings settings;
        private final Function<BlockPos, BlockState> base;
        private final Map<BlockPos, Write> writes = new HashMap<>();
        Plan(CubeWorldDefinition definition, BlockPos origin, CubeTreeSettings settings, Function<BlockPos, BlockState> base) {
            this.definition = definition; this.origin = origin; this.settings = settings; this.base = base;
        }
        BlockState state(BlockPos position) {
            check(position, 2);
            var write = writes.get(position); return write == null ? base.apply(position) : write.state;
        }
        boolean put(BlockPos position, BlockState state) {
            check(position, 0);
            if (!definition.containsBlock(position.getX(), position.getY(), position.getZ()) || state.hasBlockEntity()) { throw new IllegalStateException("Unsupported/out-of-bounds native tree write " + position); }
            if (!writes.containsKey(position) && writes.size() >= settings.maximumWrites()) { throw new IllegalStateException("Native tree exceeded its saved proposal budget"); }
            int rank = state.isIn(BlockTags.LOGS) ? 3 : state.isIn(BlockTags.LEAVES) ? 1 : 2;
            writes.put(position.toImmutable(), new Write(state, rank)); return true;
        }
        private void check(BlockPos position, int halo) {
            if (Math.abs(position.getX() - origin.getX()) > settings.radius() + halo || Math.abs(position.getZ() - origin.getZ()) > settings.radius() + halo
                || position.getY() < origin.getY() - 2 - halo || position.getY() > origin.getY() + settings.height() + halo) {
                throw new IllegalStateException("Native tree exceeded its saved spatial envelope " + position);
            }
        }
    }
}
