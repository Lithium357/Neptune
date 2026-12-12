package dev.neptune.test.mixin;

import dev.neptune.test.CubeColumnProbe;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.HeightLimitView;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettesFactory;
import net.minecraft.world.chunk.UpgradeData;
import net.minecraft.world.gen.chunk.BlendingData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Chunk.class)
public abstract class CubeColumnContainerMixin {
    @Inject(method = "<init>(Lnet/minecraft/util/math/ChunkPos;Lnet/minecraft/world/chunk/UpgradeData;"
        + "Lnet/minecraft/world/HeightLimitView;Lnet/minecraft/world/chunk/PalettesFactory;J"
        + "[Lnet/minecraft/world/chunk/ChunkSection;Lnet/minecraft/world/gen/chunk/BlendingData;)V",
        at = @At("RETURN"))
    private void neptune$countColumnContainer(ChunkPos position, UpgradeData upgradeData,
        HeightLimitView heightLimit, PalettesFactory palettesFactory, long inhabitedTime,
        ChunkSection[] sections, BlendingData blendingData, CallbackInfo callback) {
        if (Boolean.getBoolean("neptune.test.cubePhysicsSmoke")) {
            CubeColumnProbe.chunkContainer(heightLimit.getHeight() / 16);
        }
    }
}
