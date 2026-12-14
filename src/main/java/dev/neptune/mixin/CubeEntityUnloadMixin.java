package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeEntityStoragePins;
import net.minecraft.server.world.ServerEntityManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerEntityManager.class)
public abstract class CubeEntityUnloadMixin {
    @Inject(method = "unload(J)Z", at = @At("HEAD"), cancellable = true)
    private void neptune$retainPinnedEntityStorage(long position, CallbackInfoReturnable<Boolean> result) {
        if (CubeEntityStoragePins.pinned((ServerEntityManager<?>) (Object) this, position)) { result.setReturnValue(false); }
    }
}
