package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeInventoryPersistence;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.PlayerSaveHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerSaveHandler.class)
public abstract class CubeNativePlayerSaveMixin {
    @Inject(method = "savePlayerData", at = @At("HEAD"), cancellable = true)
    private void neptune$orderedUuidSave(PlayerEntity player, CallbackInfo callback) {
        if (player instanceof ServerPlayerEntity serverPlayer && CubeInventoryPersistence.enqueueNative(serverPlayer)) { callback.cancel(); }
    }
}
