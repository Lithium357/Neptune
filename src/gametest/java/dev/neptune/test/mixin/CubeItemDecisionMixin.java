package dev.neptune.test.mixin;

import dev.neptune.cubic.CubeBatchStore;
import dev.neptune.cubic.CubePosition;
import dev.neptune.test.CubeSkyWriteGate;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.nio.file.Path;
import java.util.Map;

/** Workspace-only pre-decision fault, distinct from a record failure after the redo decision. */
@Mixin(value = CubeBatchStore.class, remap = false)
public abstract class CubeItemDecisionMixin {
    @Shadow @Final private Path journal;
    @Inject(method = "write", at = @At("HEAD"), remap = false)
    private void neptune$beforeItemDecision(Map<CubePosition, byte[]> changes, CallbackInfo callback) throws java.io.IOException {
        for (var cube : changes.keySet()) { CubeSkyWriteGate.beforeWrite(journal.getParent(), cube); }
    }
}
