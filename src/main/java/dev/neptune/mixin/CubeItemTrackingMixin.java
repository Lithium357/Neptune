package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeItemRuntime;
import net.minecraft.entity.Entity;
import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.world.entity.EntityLike;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerEntityManager.class)
public abstract class CubeItemTrackingMixin {
    @Inject(method = "startTracking", at = @At("HEAD"), cancellable = true)
    private void neptune$startTracking(EntityLike entity, CallbackInfo callback) { if (entity instanceof Entity nativeEntity && !CubeItemRuntime.track(nativeEntity, true, false)) { callback.cancel(); } }
    @Inject(method = "stopTracking", at = @At("HEAD"), cancellable = true)
    private void neptune$stopTracking(EntityLike entity, CallbackInfo callback) { if (entity instanceof Entity nativeEntity && !CubeItemRuntime.track(nativeEntity, false, false)) { callback.cancel(); } }
    @Inject(method = "startTicking", at = @At("HEAD"), cancellable = true)
    private void neptune$startTicking(EntityLike entity, CallbackInfo callback) { if (entity instanceof Entity nativeEntity && !CubeItemRuntime.track(nativeEntity, true, true)) { callback.cancel(); } }
    @Inject(method = "stopTicking", at = @At("HEAD"), cancellable = true)
    private void neptune$stopTicking(EntityLike entity, CallbackInfo callback) { if (entity instanceof Entity nativeEntity && !CubeItemRuntime.track(nativeEntity, false, true)) { callback.cancel(); } }
    @Inject(method = "unload(Lnet/minecraft/world/entity/EntityLike;)V", at = @At("HEAD"), cancellable = true)
    private void neptune$retainIndependentItems(EntityLike entity, CallbackInfo callback) { if (entity instanceof Entity nativeEntity && CubeItemRuntime.retain(nativeEntity)) { callback.cancel(); } }
}
