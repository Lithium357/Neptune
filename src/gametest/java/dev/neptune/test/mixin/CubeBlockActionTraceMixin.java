package dev.neptune.test.mixin;

import dev.neptune.NeptuneMod;
import dev.neptune.network.cubic.CubeBlockActionPayload;
import dev.neptune.world.cubic.*;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ServerCubeBlockActions.class, remap = false)
public abstract class CubeBlockActionTraceMixin {
    @Inject(method = "handle", at = @At("HEAD"), remap = false)
    private static void neptune$traceIntent(ServerPlayerEntity player, CubeBlockActionPayload action, CallbackInfo callback) {
        if (!Boolean.getBoolean("neptune.test.cubeSurvivalSmoke")) { return; }
        var world = player.getEntityWorld(); var scene = CubeSavedBootstrap.session(world.getServer());
        var origin = player.getEyePos(); var hit = action.hit();
        var ray = world.raycast(new net.minecraft.world.RaycastContext(origin, hit.add(hit.subtract(origin).normalize().multiply(0.01)),
            net.minecraft.world.RaycastContext.ShapeType.OUTLINE, net.minecraft.world.RaycastContext.FluidHandling.NONE, player));
        NeptuneMod.LOGGER.info("BLOCK INTENT TRACE: placing={} hand={} held={} mode={} actor={} hit={} side={} ray={}/{} ready={} target={} physics={} visual={}",
            action.placing(), action.hand(), player.getStackInHand(action.hand()), player.interactionManager.getGameMode(), player.getEntityPos(),
            action.position(), action.side(), ray.getBlockPos(), ray.getSide(), scene.map(s -> s.interest().editReady()).orElse(false),
            world.getBlockState(action.position().offset(action.side())), scene.map(s -> s.interest().physicsMetrics()).orElse(null), scene.map(s -> s.interest().metrics()).orElse(null));
    }
    @Inject(method = "feedback", at = @At("HEAD"), remap = false)
    private static void neptune$traceRejection(ServerPlayerEntity player, String message, CallbackInfo callback) {
        if (Boolean.getBoolean("neptune.test.cubeSurvivalSmoke")) { NeptuneMod.LOGGER.info("BLOCK FEEDBACK TRACE: {}", message); }
    }
}
