package dev.neptune.test.mixin;

import dev.neptune.cubic.CubeFileStore;
import dev.neptune.cubic.CubePosition;
import dev.neptune.test.CubeBootstrapReadGate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.nio.file.Path;
import java.util.Optional;

@Mixin(value = CubeFileStore.class, remap = false)
public abstract class CubeBootstrapReadMixin {
    @Shadow @Final private Path directory;
    @Inject(method = "read", at = @At("HEAD"), remap = false)
    private void neptune$gateSavedCubeRead(CubePosition position, CallbackInfoReturnable<Optional<byte[]>> cir) throws java.io.IOException {
        dev.neptune.test.CubeBootstrapFailureProbe.beforeRead(directory, position);
        CubeBootstrapReadGate.beforeRead(directory, position);
    }
    @Inject(method = "write", at = @At("HEAD"), remap = false)
    private void neptune$gateSkyCubeWrite(CubePosition position, byte[] payload, CallbackInfo ci) throws java.io.IOException {
        dev.neptune.test.CubeSkyWriteGate.beforeWrite(directory, position);
    }
}
