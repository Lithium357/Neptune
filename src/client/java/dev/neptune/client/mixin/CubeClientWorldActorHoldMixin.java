package dev.neptune.client.mixin;

import dev.neptune.world.cubic.CubeActorHolds;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientWorld.class)
public abstract class CubeClientWorldActorHoldMixin {
    @Inject(method = "tickEntity", at = @At("HEAD"), cancellable = true)
    private void neptune$holdEntityBookkeeping(Entity actor, CallbackInfo callback) {
        if (CubeActorHolds.skip(actor, 2)) { callback.cancel(); }
    }
}
