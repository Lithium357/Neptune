package dev.neptune.test.mixin;

import dev.neptune.test.CubeBootstrapReadGate;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public abstract class CubeBootstrapNetworkPumpMixin {
    @Inject(method = "tickNetworkIo", at = @At("TAIL"))
    private void neptune$observePausedConfiguration(CallbackInfo ci) {
        CubeBootstrapReadGate.networkPump((MinecraftServer) (Object) this);
    }
}
