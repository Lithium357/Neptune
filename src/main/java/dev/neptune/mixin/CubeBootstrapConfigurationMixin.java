package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeSavedBootstrap;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerConfigEntry;
import net.minecraft.server.network.PrepareSpawnTask;
import net.minecraft.server.network.ServerConfigurationNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerConfigurationNetworkHandler.class)
public abstract class CubeBootstrapConfigurationMixin {
    @WrapOperation(method = "endConfiguration", at = @At(value = "NEW", target = "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/PlayerConfigEntry;)Lnet/minecraft/server/network/PrepareSpawnTask;"))
    private PrepareSpawnTask neptune$bindSavedTask(MinecraftServer server, PlayerConfigEntry player, Operation<PrepareSpawnTask> original) {
        var task = original.call(server, player);
        CubeSavedBootstrap.bindSpawnTask(task, server, player, ((CubeBootstrapConnectionAccess) this).neptune$bootstrapConnection());
        return task;
    }
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void neptune$boundConfigurationWait(CallbackInfo ci) {
        if (CubeSavedBootstrap.tickConfiguration((ServerConfigurationNetworkHandler) (Object) this)) { ci.cancel(); }
    }
}
