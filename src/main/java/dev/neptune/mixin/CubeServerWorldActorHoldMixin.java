package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeActorHolds;
import net.minecraft.entity.Entity;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerWorld.class)
public abstract class CubeServerWorldActorHoldMixin {
    @Inject(method = "getEntityLookup", at = @At("RETURN"), cancellable = true)
    private void neptune$independentItemQueries(CallbackInfoReturnable<net.minecraft.world.entity.EntityLookup<Entity>> callback) {
        callback.setReturnValue(dev.neptune.world.cubic.CubeItemRuntime.lookup((ServerWorld) (Object) this, callback.getReturnValue()));
    }
    @Inject(method = "spawnEntity", at = @At("HEAD"))
    private void neptune$ownItemBeforeTracking(Entity entity, CallbackInfoReturnable<Boolean> callback) {
        dev.neptune.world.cubic.CubeItemRuntime.willSpawn(entity);
    }
    @Inject(method = "tickEntity", at = @At("HEAD"), cancellable = true)
    private void neptune$holdEntityBookkeeping(Entity actor, CallbackInfo callback) {
        if (CubeActorHolds.skip(actor, 0) || !dev.neptune.world.cubic.CubeItemRuntime.ticking(actor)) { callback.cancel(); }
    }
}
