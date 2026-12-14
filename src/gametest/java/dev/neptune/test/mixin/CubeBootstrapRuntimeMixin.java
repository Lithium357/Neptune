package dev.neptune.test.mixin;

import dev.neptune.test.CubeBootstrapReadGate;
import dev.neptune.world.cubic.CubeSavedBootstrap;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Delays only the test's post-admission coordinator pump; configuration IO and native ticks continue. */
@Mixin(CubeSavedBootstrap.class)
public abstract class CubeBootstrapRuntimeMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true, remap = false)
    private static void neptune$delayRuntimeHandoff(MinecraftServer server, CallbackInfo ci) {
        if (CubeBootstrapReadGate.runtimeHeld()) { ci.cancel(); }
    }
    @Inject(method = "prepareSpawn", at = @At("HEAD"), remap = false)
    private static void neptune$captureSelectedTask(net.minecraft.server.network.PrepareSpawnTask task,
        net.minecraft.server.world.ServerWorld world, net.minecraft.util.math.Vec3d position,
        CallbackInfoReturnable<dev.neptune.world.cubic.CubeSpawnPreparation> ci) {
        CubeBootstrapReadGate.task(task);
    }
}
