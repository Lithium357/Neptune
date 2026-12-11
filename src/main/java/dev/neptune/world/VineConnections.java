package dev.neptune.world;

import dev.neptune.mixin.RegionContextAccess;
import net.minecraft.block.Blocks;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.VineBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.fluid.FluidState;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.ArrayList;
import java.util.function.BiFunction;

/** Adds native attachment faces after independently planned canopies overlap. Never removes or places a vine. */
public final class VineConnections {
    private VineConnections() { }

    static BlockState attach(BlockState state, BlockView view, BlockPos position) {
        var above = view.getBlockState(position.up());
        var connected = state;
        for (var entry : VineBlock.FACING_PROPERTIES.entrySet()) {
            var direction = entry.getKey();
            var face = entry.getValue();
            boolean support = direction == Direction.UP
                ? VineBlock.shouldConnectTo(view, position.up(), Direction.DOWN)
                : VineBlock.shouldConnectTo(view, position.offset(direction), direction)
                    || above.isOf(Blocks.VINE) && above.get(face);
            if (!connected.get(face) && support) { connected = connected.with(face, true); }
        }
        return connected;
    }

    static BlockState merge(BlockState first, BlockState second) {
        var merged = second;
        for (var face : VineBlock.FACING_PROPERTIES.values()) {
            if (first.get(face)) { merged = merged.with(face, true); }
        }
        return merged;
    }

    static void generated(ChunkRegion region) {
        var context = (RegionContextAccess) region;
        var center = region.getCenterPos();
        BiFunction<Integer, Integer, Chunk> lookup = (x, z) -> {
            int distance = center.getChebyshevDistance(x, z);
            if (!context.neptune$getChunks().isWithinBounds(x, z)
                || distance >= context.neptune$getGenerationStep().directDependencies().size()) { return null; }
            return context.neptune$getChunks().get(x, z).getUncheckedOrNull(ChunkStatus.EMPTY);
        };
        reconcileNeighborhood(region.toServerWorld(), center, lookup);
        schedule(region.toServerWorld(), center);
    }

    public static void schedule(ServerWorld world, ChunkPos center) {
        if (!(world.getChunkManager().getChunkGenerator() instanceof NeptuneChunkGenerator)) { return; }
        world.getServer().execute(() -> reconcileNeighborhood(world, center,
            (x, z) -> world.getChunkManager().getWorldChunk(x, z)));
    }

    private static void reconcileNeighborhood(ServerWorld world, ChunkPos center, BiFunction<Integer, Integer, Chunk> lookup) {
        var view = new AvailableView(world.getBottomY(), world.getHeight(), lookup);
        for (int z = center.z - 1; z <= center.z + 1; z++) {
            for (int x = center.x - 1; x <= center.x + 1; x++) {
                var chunk = lookup.apply(x, z);
                if (chunk == null) { continue; }
                var changed = new ArrayList<BlockPos>();
                synchronized (chunk) {
                    var ownership = chunk.getAttached(VegetationOwnership.TYPE);
                    if (ownership == null) { continue; }
                    var positions = ownership.positionsAtRank(2);
                    for (int index = positions.length - 1; index >= 0; index--) {
                        int local = positions[index];
                        var position = new BlockPos(chunk.getPos().getStartX() + (local & 15),
                            chunk.getBottomY() + local / 256, chunk.getPos().getStartZ() + (local / 16 & 15));
                        var state = chunk.getBlockState(position);
                        if (!state.isOf(Blocks.VINE)) { continue; }
                        var connected = attach(state, view, position);
                        if (!connected.equals(state)) {
                            chunk.setBlockState(position, connected, Block.FORCE_STATE | Block.NOTIFY_LISTENERS);
                            changed.add(position);
                        }
                    }
                    if (!changed.isEmpty()) { chunk.markNeedsSaving(); }
                }
                LoadedChunkUpdates.publish(world, chunk, changed);
            }
        }
    }

    private record AvailableView(int bottomY, int height, BiFunction<Integer, Integer, Chunk> lookup) implements BlockView {
        @Override public int getBottomY() { return bottomY; }
        @Override public int getHeight() { return height; }
        @Override public BlockEntity getBlockEntity(BlockPos position) { return null; }
        @Override public BlockState getBlockState(BlockPos position) {
            if (position.getY() < bottomY || position.getY() >= bottomY + height) { return Blocks.AIR.getDefaultState(); }
            var chunk = lookup.apply(position.getX() >> 4, position.getZ() >> 4);
            return chunk == null ? Blocks.AIR.getDefaultState() : chunk.getBlockState(position);
        }
        @Override public FluidState getFluidState(BlockPos position) { return getBlockState(position).getFluidState(); }
    }
}
