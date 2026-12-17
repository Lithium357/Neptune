package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeWorldAuthority;
import net.minecraft.entity.Entity;
import net.minecraft.entity.MovementType;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class CubeEntityAuthorityMixin {
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void neptune$readyMovement(MovementType type, Vec3d movement, CallbackInfo callback) {
        var entity = (Entity) (Object) this;
        if (dev.neptune.world.cubic.CubeActorHolds.skip(entity, 3)) { callback.cancel(); return; }
        var authority = CubeWorldAuthority.of(entity.getEntityWorld());
        if (!dev.neptune.world.cubic.CubeItemRuntime.movementReady(entity, movement)) { entity.setVelocity(Vec3d.ZERO); callback.cancel(); return; }
        if (authority != null && authority.participates(entity) && authority.touches(entity.getBoundingBox(), movement)
            && !authority.ready(entity.getBoundingBox(), movement, entity.getStepHeight())) {
            authority.blockedMove(); entity.setVelocity(Vec3d.ZERO); callback.cancel();
        }
    }
    @Inject(method = "isRegionUnloaded", at = @At("HEAD"), cancellable = true)
    private void neptune$readyFluid(CallbackInfoReturnable<Boolean> result) {
        var entity = (Entity) (Object) this;
        var authority = CubeWorldAuthority.of(entity.getEntityWorld());
        if (authority != null && authority.participates(entity) && authority.touches(entity.getBoundingBox(), Vec3d.ZERO)) {
            result.setReturnValue(!authority.ready(entity.getBoundingBox(), Vec3d.ZERO, 0));
        }
    }
    @Redirect(method = "attemptTickInVoid", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getBottomY()I"))
    private int neptune$datasetVoidBottom(World world) {
        var authority = CubeWorldAuthority.of(world);
        return authority != null && authority.participates((Entity) (Object) this) ? authority.voidBottom() : world.getBottomY();
    }
}
