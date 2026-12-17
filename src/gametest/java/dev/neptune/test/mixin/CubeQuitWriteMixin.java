package dev.neptune.test.mixin;

import dev.neptune.world.cubic.CubeWorldSession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CubeWorldSession.class, remap = false)
public abstract class CubeQuitWriteMixin {
    @Inject(method = "stop", at = @At("HEAD"), remap = false)
    private void neptune$releaseActualQuitWrite(Throwable reason, boolean disconnect, CallbackInfo callback) {
        dev.neptune.test.CubeQuitWriteChecks.actorStopping((CubeWorldSession) (Object) this);
        dev.neptune.test.CubeSurvivalQuitChecks.actorStopping((CubeWorldSession) (Object) this);
        dev.neptune.test.CubeInventoryIoGate.actorStopping((CubeWorldSession) (Object) this);
    }
}
