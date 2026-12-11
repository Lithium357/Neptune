package dev.neptune.world;

import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;

import java.util.List;

/** Generation-region writes do not publish changes to clients already tracking a full chunk. */
final class LoadedChunkUpdates {
    private LoadedChunkUpdates() { }

    static void publish(ServerWorld world, Chunk chunk, List<BlockPos> changed) {
        if (changed.isEmpty()) { return; }
        var positions = List.copyOf(changed);
        var chunkPos = chunk.getPos();
        world.getServer().execute(() -> {
            if (!world.getChunkManager().isChunkLoaded(chunkPos.x, chunkPos.z)) { return; }
            for (var position : positions) {
                world.getChunkManager().getLightingProvider().checkBlock(position);
                world.getChunkManager().markForUpdate(position);
            }
        });
    }
}
