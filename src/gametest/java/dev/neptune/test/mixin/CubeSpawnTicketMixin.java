package dev.neptune.test.mixin;

import dev.neptune.test.CubeSpawnTicketProbe;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.util.math.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerChunkManager.class)
public abstract class CubeSpawnTicketMixin {
    @Inject(method = "addChunkLoadingTicket(Lnet/minecraft/server/world/ChunkTicketType;Lnet/minecraft/util/math/ChunkPos;I)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"))
    private void neptune$observeSpawnLoad(ChunkTicketType type, ChunkPos position, int radius, CallbackInfoReturnable<?> ci) {
        if (type == ChunkTicketType.PLAYER_SPAWN) { CubeSpawnTicketProbe.initial(); }
    }
    @Inject(method = "addTicket(Lnet/minecraft/server/world/ChunkTicketType;Lnet/minecraft/util/math/ChunkPos;I)V", at = @At("HEAD"))
    private void neptune$observeSpawnRefresh(ChunkTicketType type, ChunkPos position, int radius, CallbackInfo ci) {
        if (type == ChunkTicketType.PLAYER_SPAWN) { CubeSpawnTicketProbe.refresh(); }
    }
}
