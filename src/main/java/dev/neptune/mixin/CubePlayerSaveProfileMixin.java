package dev.neptune.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.neptune.world.cubic.CubeInventorySaveProfile;
import net.minecraft.advancement.PlayerAdvancementTracker;
import net.minecraft.server.PlayerManager;
import net.minecraft.stat.ServerStatHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerManager.class)
public abstract class CubePlayerSaveProfileMixin {
    @WrapOperation(method = "savePlayerData", at = @At(value = "INVOKE", target = "Lnet/minecraft/stat/ServerStatHandler;save()V"))
    private void neptune$profileStatistics(ServerStatHandler handler, Operation<Void> original) {
        long started = CubeInventorySaveProfile.startStage();
        try { original.call(handler); }
        finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.STATISTICS, started); }
    }

    @WrapOperation(method = "savePlayerData", at = @At(value = "INVOKE", target = "Lnet/minecraft/advancement/PlayerAdvancementTracker;save()V"))
    private void neptune$profileAdvancements(PlayerAdvancementTracker handler, Operation<Void> original) {
        long started = CubeInventorySaveProfile.startStage();
        try { original.call(handler); }
        finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.ADVANCEMENTS, started); }
    }
}
