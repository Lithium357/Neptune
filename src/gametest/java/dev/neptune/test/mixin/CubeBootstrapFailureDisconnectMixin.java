package dev.neptune.test.mixin;

import dev.neptune.test.CubeBootstrapFailureProbe;
import net.minecraft.server.network.ServerCommonNetworkHandler;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonNetworkHandler.class)
public abstract class CubeBootstrapFailureDisconnectMixin {
    @Inject(method = "disconnect(Lnet/minecraft/text/Text;)V", at = @At("HEAD"))
    private void neptune$observeFailureReason(Text reason, CallbackInfo ci) { CubeBootstrapFailureProbe.disconnect(this, reason); }
}
