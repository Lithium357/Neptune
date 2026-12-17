package dev.neptune.test.mixin;

import dev.neptune.NeptuneMod;
import dev.neptune.world.cubic.*;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = CubeItemRuntime.class, remap = false)
public abstract class CubeItemInputTraceMixin {
    @Inject(method = "dropSelected", at = @At("HEAD"), remap = false)
    private static void neptune$traceNativeDrop(ServerPlayerEntity player, boolean all, CallbackInfoReturnable<Boolean> callback) {
        if (!Boolean.getBoolean("neptune.test.cubeItemSmoke")) { return; }
        CubeItemRuntime.of(player.getEntityWorld().getServer()).ifPresent(runtime -> NeptuneMod.LOGGER.info(
            "ITEM INPUT TRACE: all={} transfer={} writing={} scene={} selected={} held={}", all, runtime.transferBusy(), runtime.metrics().writing(),
            CubeSavedBootstrap.session(player.getEntityWorld().getServer()).map(CubeWorldSession::phase).orElse(null),
            player.getInventory().getSelectedSlot(), player.getInventory().getSelectedStack()));
    }
}
