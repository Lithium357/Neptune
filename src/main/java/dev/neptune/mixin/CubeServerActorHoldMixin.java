package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeActorHolds;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayerEntity.class)
public abstract class CubeServerActorHoldMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void neptune$holdWorldTick(CallbackInfo callback) {
        if (CubeActorHolds.skip((ServerPlayerEntity) (Object) this, 0)) { callback.cancel(); }
    }
    @Inject(method = "playerTick", at = @At("HEAD"), cancellable = true)
    private void neptune$holdPlayerTick(CallbackInfo callback) {
        if (CubeActorHolds.skip((ServerPlayerEntity) (Object) this, 1)) { callback.cancel(); }
    }
}
