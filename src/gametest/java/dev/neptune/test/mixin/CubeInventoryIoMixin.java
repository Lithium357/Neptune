package dev.neptune.test.mixin;

import dev.neptune.storage.AtomicGzipSave;
import dev.neptune.test.CubeInventoryIoGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

@Mixin(value = AtomicGzipSave.class, remap = false)
public abstract class CubeInventoryIoMixin {
    @Inject(method = "write", at = @At("HEAD"), remap = false)
    private static void neptune$pauseNativeInventory(Path directory, UUID player, byte[] payload, long maximumBytes, AtomicGzipSave.Verify verify, CallbackInfo callback) throws IOException {
        CubeInventoryIoGate.beforeWrite(directory, player, payload);
    }
}
