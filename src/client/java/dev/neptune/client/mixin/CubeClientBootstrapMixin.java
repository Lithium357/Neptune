package dev.neptune.client.mixin;

import dev.neptune.client.cubic.ClientCubeBootstrap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.GameJoinS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public abstract class CubeClientBootstrapMixin {
    @Inject(method = "onGameJoin", at = @At("TAIL"))
    private void neptune$holdConfiguredActor(GameJoinS2CPacket packet, CallbackInfo ci) { ClientCubeBootstrap.beforeFirstActorTick(MinecraftClient.getInstance()); }
}
