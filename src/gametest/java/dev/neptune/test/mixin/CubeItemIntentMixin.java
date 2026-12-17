package dev.neptune.test.mixin;

import dev.neptune.cubic.CubeItemTransferJournal;
import dev.neptune.test.CubeSkyWriteGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CubeItemTransferJournal.class, remap = false)
public abstract class CubeItemIntentMixin {
    @Inject(method = "prepare", at = @At("RETURN"), remap = false)
    private void neptune$preparedItemIntent(CubeItemTransferJournal.Intent intent, CallbackInfo callback) { CubeSkyWriteGate.transferIntentPrepared(); }
}
