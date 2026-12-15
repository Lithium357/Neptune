package dev.neptune.test.mixin;

import dev.neptune.test.CubeBootstrapFailureProbe;
import net.minecraft.server.network.ServerConfigurationNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerConfigurationNetworkHandler.class)
public abstract class CubeBootstrapFailureMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private void neptune$observeConfigurationHandler(CallbackInfo ci) { CubeBootstrapFailureProbe.handler((ServerConfigurationNetworkHandler) (Object) this); }
}
