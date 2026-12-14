package dev.neptune.client.mixin;

import dev.neptune.client.cubic.ClientCubeActorControl;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public abstract class CubeClientRespawnMixin {
    @Inject(method = "onPlayerRespawn", at = @At("TAIL"))
    private void neptune$admitReplacementBeforeTick(PlayerRespawnS2CPacket packet, CallbackInfo ci) {
        ClientCubeActorControl.admitReplacement(MinecraftClient.getInstance());
    }
}
