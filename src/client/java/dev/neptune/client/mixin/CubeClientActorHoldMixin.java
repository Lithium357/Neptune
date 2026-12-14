package dev.neptune.client.mixin;

import dev.neptune.world.cubic.CubeActorHolds;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayerEntity.class)
public abstract class CubeClientActorHoldMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void neptune$holdClientTick(CallbackInfo callback) {
        if (CubeActorHolds.skip((ClientPlayerEntity) (Object) this, 2)) { callback.cancel(); }
    }
}
