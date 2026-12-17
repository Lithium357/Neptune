package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeItemRuntime;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayerEntity.class)
public abstract class CubePlayerDropMixin {
    @Inject(method = "dropSelectedItem", at = @At("HEAD"), cancellable = true)
    private void neptune$durableDrop(boolean all, CallbackInfo callback) {
        if (CubeItemRuntime.dropSelected((ServerPlayerEntity) (Object) this, all)) { callback.cancel(); }
    }
}
