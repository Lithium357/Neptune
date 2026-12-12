package dev.neptune.test.mixin;

import dev.neptune.test.CubeColumnProbe;
import net.minecraft.server.world.ServerChunkLoadingManager;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.ChunkLoader;
import net.minecraft.world.chunk.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerChunkLoadingManager.class)
public abstract class CubeColumnLoaderMixin {
    @Inject(method = "createLoader(Lnet/minecraft/world/chunk/ChunkStatus;Lnet/minecraft/util/math/ChunkPos;)"
        + "Lnet/minecraft/world/chunk/ChunkLoader;", at = @At("HEAD"))
    private void neptune$countColumnLoader(ChunkStatus status, ChunkPos position,
                                          CallbackInfoReturnable<ChunkLoader> callback) {
        CubeColumnProbe.loader();
    }
}
