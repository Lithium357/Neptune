package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeWorldSession;
import net.minecraft.network.packet.c2s.play.ClientStatusC2SPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayNetworkHandler.class)
public abstract class CubeRespawnRequestMixin {
    @Inject(method = "onClientStatus", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/PlayerManager;respawnPlayer(Lnet/minecraft/server/network/ServerPlayerEntity;ZLnet/minecraft/entity/Entity$RemovalReason;)Lnet/minecraft/server/network/ServerPlayerEntity;", ordinal = 1), cancellable = true)
    private void neptune$waitForSceneAdmission(ClientStatusC2SPacket packet, CallbackInfo ci) {
        if (CubeWorldSession.deferRespawn((ServerPlayNetworkHandler) (Object) this, packet)) { ci.cancel(); }
    }
}
