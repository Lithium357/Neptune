package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeActorHolds;
import net.minecraft.entity.Entity;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerWorld.class)
public abstract class CubeServerWorldActorHoldMixin {
    @Inject(method = "tickEntity", at = @At("HEAD"), cancellable = true)
    private void neptune$holdEntityBookkeeping(Entity actor, CallbackInfo callback) {
        if (CubeActorHolds.skip(actor, 0)) { callback.cancel(); }
    }
}
