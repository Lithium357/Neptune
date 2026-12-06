package dev.neptune.world;

import dev.neptune.geography.FixedMath;
import dev.neptune.geology.GeologicalMaterial;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.chunk.Chunk;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Coordinate-owned cave links and surface-relative vanilla ore veins; writes only the supplied chunk. */
final class UndergroundPlacement {
    private record Ore(Block normal, Block deep, int minimumDepth, int maximumDepth, int chance, int radius) { }
    private static final Ore[] ORES = {
        new Ore(Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE, 4, 128, 3, 3),
        new Ore(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE, 8, 176, 3, 3),
        new Ore(Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE, 8, 112, 4, 3),
        new Ore(Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, 64, 256, 10, 2),
        new Ore(Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE, 96, 320, 7, 2),
        new Ore(Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE, 48, 256, 12, 2),
        new Ore(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE, 144, 384, 20, 2),
        new Ore(Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE, 24, 160, 24, 1)
    };
    private static final Set<Block> NATURAL = Arrays.stream(GeologicalMaterial.values()).filter(material -> material != GeologicalMaterial.AIR)
        .map(material -> Registries.BLOCK.get(Identifier.of(material.blockId()))).collect(Collectors.toUnmodifiableSet());
    private UndergroundPlacement() { }

    private interface Voxels {
        BlockState get(BlockPos position);
        void set(BlockPos position, BlockState state);
    }
    static void generate(NeptuneChunkGenerator generator, ChunkRegion region, Chunk chunk) {
        generate(generator, region.getSeed(), chunk.getPos(), new Voxels() {
            public BlockState get(BlockPos position) { return chunk.getBlockState(position); }
            public void set(BlockPos position, BlockState state) { chunk.setBlockState(position, state, 0); }
        });
    }
    static java.util.Map<Long, BlockState> reference(NeptuneChunkGenerator generator, int chunkX, int chunkZ) {
        var changes = new java.util.HashMap<Long, BlockState>();
        var columns = new java.util.ArrayList<java.util.function.IntFunction<BlockState>>(java.util.Collections.nCopies(256, null));
        int startX = chunkX * 16, startZ = chunkZ * 16;
        generate(generator, generator.model().settings.seed(), new net.minecraft.util.math.ChunkPos(chunkX, chunkZ), new Voxels() {
            public BlockState get(BlockPos position) {
                var changed = changes.get(position.asLong());
                if (changed != null) { return changed; }
                int index = (position.getZ() - startZ) * 16 + position.getX() - startX;
                if (columns.get(index) == null) { columns.set(index, generator.referenceTerrainColumn(position.getX(), position.getZ())); }
                return columns.get(index).apply(position.getY());
            }
            public void set(BlockPos position, BlockState state) { changes.put(position.asLong(), state); }
        });
        return java.util.Map.copyOf(changes);
    }
    private static void generate(NeptuneChunkGenerator generator, long seed, net.minecraft.util.math.ChunkPos chunkPos, Voxels voxels) {
        int startX = chunkPos.getStartX(), startZ = chunkPos.getStartZ();
        var position = new BlockPos.Mutable();
        for (int gz = Math.floorDiv(startZ - 96, 64); gz <= Math.floorDiv(startZ + 96, 64); gz++) {
            for (int gx = Math.floorDiv(startX - 96, 64); gx <= Math.floorDiv(startX + 96, 64); gx++) {
                for (int direction = 0; direction < 2; direction++) {
                    if ((FixedMath.hash(gx, gz, 701 + direction, seed) & 3) == 0) { continue; }
                    int[] a = caveNode(generator, gx, gz, seed), b = caveNode(generator, gx + (direction == 0 ? 1 : 0), gz + (direction == 1 ? 1 : 0), seed);
                    int radius = 2 + (FixedMath.hash(gx, gz, 709 + direction, seed) & 1);
                    for (int step = 0; step <= 24; step++) {
                        int x = a[0] + (b[0] - a[0]) * step / 24;
                        int z = a[2] + (b[2] - a[2]) * step / 24;
                        int y = a[1] + (b[1] - a[1]) * step / 24 + (int) ((long) step * (24 - step) * ((FixedMath.hash(gx, gz, 719, seed) >>> 27) - 16) / 144);
                        for (int dz = -radius; dz <= radius; dz++) {
                            for (int dx = -radius; dx <= radius; dx++) {
                                if (x + dx < startX || x + dx >= startX + 16 || z + dz < startZ || z + dz >= startZ + 16) { continue; }
                                var column = generator.column(x + dx, z + dz);
                                int roof = column.bed() - 12;
                                for (int dy = -radius; dy <= radius; dy++) {
                                    int cy = y + dy;
                                    if (dx * dx + dz * dz + dy * dy > radius * radius || cy <= generator.getMinimumY() + 8 || cy > roof) { continue; }
                                    position.set(x + dx, cy, z + dz);
                                    if (NATURAL.contains(voxels.get(position).getBlock())) {
                                        boolean ocean = column.bed() < generator.getSeaLevel();
                                        boolean aquifer = cy < generator.getSeaLevel() - 96
                                            && (FixedMath.hash(Math.floorDiv(x + dx, 128), Math.floorDiv(z + dz, 128), 733, seed) & 7) == 0;
                                        voxels.set(position, (ocean || aquifer ? Blocks.WATER : Blocks.CAVE_AIR).getDefaultState());
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        for (int oreIndex = 0; oreIndex < ORES.length; oreIndex++) {
            var ore = ORES[oreIndex];
            for (int gz = Math.floorDiv(startZ - ore.radius(), 32); gz <= Math.floorDiv(startZ + 15 + ore.radius(), 32); gz++) {
                for (int gx = Math.floorDiv(startX - ore.radius(), 32); gx <= Math.floorDiv(startX + 15 + ore.radius(), 32); gx++) {
                    for (int layer = ore.minimumDepth() / 16; layer <= ore.maximumDepth() / 16; layer++) {
                        int hash = FixedMath.hash(gx, gz, 727 + oreIndex * 4099 + layer * 131, seed);
                        if ((hash >>> 1) % ore.chance() != 0) { continue; }
                        int x = gx * 32 + ((hash >>> 8) & 31), z = gz * 32 + ((hash >>> 13) & 31);
                        int depth = layer * 16 + ((hash >>> 18) & 15);
                        if (depth < ore.minimumDepth() || depth > ore.maximumDepth()) { continue; }
                        var column = generator.column(x, z);
                        if (oreIndex == 7 && column.sample().roughness() < 150) { continue; }
                        int y = column.bed() - depth;
                        for (int dz = -ore.radius(); dz <= ore.radius(); dz++) {
                            for (int dx = -ore.radius(); dx <= ore.radius(); dx++) {
                                if (x + dx < startX || x + dx >= startX + 16 || z + dz < startZ || z + dz >= startZ + 16) { continue; }
                                int roof = generator.column(x + dx, z + dz).bed() - 4;
                                for (int dy = -ore.radius(); dy <= ore.radius(); dy++) {
                                    int cy = y + dy;
                                    if (dx * dx + dy * dy + dz * dz > ore.radius() * ore.radius() || cy <= generator.getMinimumY() + 5 || cy > roof) { continue; }
                                    position.set(x + dx, cy, z + dz);
                                    BlockState existing = voxels.get(position);
                                    if (NATURAL.contains(existing.getBlock())) { voxels.set(position, (existing.isOf(Blocks.DEEPSLATE) ? ore.deep() : ore.normal()).getDefaultState()); }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static int[] caveNode(NeptuneChunkGenerator generator, int x, int z, long seed) {
        int hash = FixedMath.hash(x, z, 691, seed);
        int cx = x * 64 + 16 + ((hash >>> 8) & 31), cz = z * 64 + 16 + ((hash >>> 13) & 31);
        return new int[]{cx, Math.max(generator.getMinimumY() + 32, generator.column(cx, cz).bed() - 48 - ((hash >>> 18) & 127)), cz};
    }
}
