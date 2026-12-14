package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeSavedBootstrap;
import net.minecraft.server.network.ServerConfigurationNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerConfigurationNetworkHandler.class)
public abstract class CubeBootstrapConfigurationMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private void neptune$boundConfigurationWait(CallbackInfo ci) { CubeSavedBootstrap.tickConfiguration((ServerConfigurationNetworkHandler) (Object) this); }
}
