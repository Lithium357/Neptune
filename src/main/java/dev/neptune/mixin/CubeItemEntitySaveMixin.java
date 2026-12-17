package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeItemOwnership;
import dev.neptune.world.cubic.CubeItemRuntime;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class CubeItemEntitySaveMixin {
    @Inject(method = "shouldSave", at = @At("HEAD"), cancellable = true)
    private void neptune$independentItemSave(CallbackInfoReturnable<Boolean> result) {
        if ((Object) this instanceof CubeItemOwnership item && item.neptune$cubeItem()) { result.setReturnValue(false); }
    }
    @Inject(method = "setRemoved", at = @At("HEAD"))
    private void neptune$removeTrackedItem(Entity.RemovalReason reason, CallbackInfo callback) { CubeItemRuntime.removing((Entity) (Object) this); }
}
