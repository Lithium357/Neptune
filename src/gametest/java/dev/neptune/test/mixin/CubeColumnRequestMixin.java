package dev.neptune.test.mixin;

import dev.neptune.test.CubeColumnProbe;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerChunkManager.class)
public abstract class CubeColumnRequestMixin {
    @Inject(method = "getChunk(IILnet/minecraft/world/chunk/ChunkStatus;Z)Lnet/minecraft/world/chunk/Chunk;",
        at = @At("HEAD"))
    private void neptune$countColumnRequest(int x, int z, ChunkStatus status, boolean create,
                                           CallbackInfoReturnable<Chunk> callback) {
        CubeColumnProbe.request(create);
    }
}
