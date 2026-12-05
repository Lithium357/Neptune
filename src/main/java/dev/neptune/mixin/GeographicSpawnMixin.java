package dev.neptune.mixin;

import dev.neptune.world.NeptuneChunkGenerator;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.source.util.MultiNoiseUtil;
import net.minecraft.world.chunk.ChunkLoadProgress;
import net.minecraft.world.level.ServerWorldProperties;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(MinecraftServer.class)
public abstract class GeographicSpawnMixin {
    @Redirect(method = "setupSpawn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/biome/source/util/MultiNoiseUtil$MultiNoiseSampler;findBestSpawnPosition()Lnet/minecraft/util/math/BlockPos;"))
    private static BlockPos neptune$geographicSpawn(MultiNoiseUtil.MultiNoiseSampler sampler, ServerWorld world,
                                                   ServerWorldProperties properties, boolean bonusChest, boolean debug, ChunkLoadProgress progress) {
        if (world.getChunkManager().getChunkGenerator() instanceof NeptuneChunkGenerator generator) { return generator.model().spawn; }
        return sampler.findBestSpawnPosition();
    }
}
