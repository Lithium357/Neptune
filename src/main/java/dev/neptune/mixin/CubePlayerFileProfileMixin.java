package dev.neptune.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.neptune.world.cubic.CubeInventorySaveProfile;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.storage.WriteView;
import net.minecraft.world.PlayerSaveHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.io.IOException;
import java.nio.file.Path;

@Mixin(PlayerSaveHandler.class)
public abstract class CubePlayerFileProfileMixin {
    @WrapOperation(method = "savePlayerData", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/player/PlayerEntity;writeData(Lnet/minecraft/storage/WriteView;)V"))
    private void neptune$profileCapture(PlayerEntity player, WriteView view, Operation<Void> original) {
        long started = CubeInventorySaveProfile.startStage();
        try { original.call(player, view); }
        finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.CAPTURE, started); }
    }

    @WrapOperation(method = "savePlayerData", at = @At(value = "INVOKE", target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/NbtCompound;Ljava/nio/file/Path;)V"))
    private void neptune$profileCompression(NbtCompound data, Path path, Operation<Void> original) throws IOException {
        long started = CubeInventorySaveProfile.startStage();
        try { original.call(data, path); }
        finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.COMPRESS, started); }
    }

    @WrapOperation(method = "savePlayerData", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Util;backupAndReplace(Ljava/nio/file/Path;Ljava/nio/file/Path;Ljava/nio/file/Path;)V"))
    private void neptune$profileReplace(Path primary, Path temporary, Path backup, Operation<Void> original) {
        long started = CubeInventorySaveProfile.startStage();
        try { original.call(primary, temporary, backup); }
        finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.REPLACE, started); }
    }
}
