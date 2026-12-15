package dev.neptune.test.mixin;

import dev.neptune.test.CubeBootstrapFailureProbe;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayerEntity.class)
public abstract class CubeBootstrapFailureActorMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void neptune$countFailedStartupActors(CallbackInfo ci) {
        CubeBootstrapFailureProbe.constructed(((ServerPlayerEntity) (Object) this).getEntityWorld().getServer());
    }
}
