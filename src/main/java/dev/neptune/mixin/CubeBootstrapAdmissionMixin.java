package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeSavedBootstrap;
import net.minecraft.network.ClientConnection;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.network.ConnectedClientData;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerManager.class)
public abstract class CubeBootstrapAdmissionMixin {
    @Inject(method = "onPlayerConnect", at = @At("HEAD"))
    private void neptune$holdSavedActor(ClientConnection connection, ServerPlayerEntity player, ConnectedClientData data, CallbackInfo ci) {
        CubeSavedBootstrap.admit(connection, player);
    }
    @Inject(method = "onPlayerConnect", at = @At("TAIL"))
    private void neptune$restoreHeldMotion(ClientConnection connection, ServerPlayerEntity player, ConnectedClientData data, CallbackInfo ci) {
        CubeSavedBootstrap.restoreMotion(player);
    }
}
