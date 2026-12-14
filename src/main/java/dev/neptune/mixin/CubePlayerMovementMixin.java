package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeWorldAuthority;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayNetworkHandler.class)
public abstract class CubePlayerMovementMixin {
    @Shadow public ServerPlayerEntity player;
    @Shadow public abstract void requestTeleport(double x, double y, double z, float yaw, float pitch);
    @Inject(method = "canInteractWithGame", at = @At("HEAD"), cancellable = true)
    private void neptune$holdGameActions(CallbackInfoReturnable<Boolean> result) {
        if (dev.neptune.world.cubic.CubeActorHolds.held(player)) { result.setReturnValue(false); }
    }

    // After native thread/invalid-value/pending-teleport checks; before collision or movement bookkeeping.
    @Inject(method = "onPlayerMove", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/network/ServerPlayNetworkHandler;clampHorizontal(D)D", ordinal = 0), cancellable = true)
    private void neptune$readyPacket(PlayerMoveC2SPacket packet, CallbackInfo callback) {
        var authority = CubeWorldAuthority.of(player.getEntityWorld());
        if (authority == null || !authority.participates(player) || player.hasVehicle()) { return; }
        var target = new Vec3d(MathHelper.clamp(packet.getX(player.getX()), -30000000, 30000000),
            MathHelper.clamp(packet.getY(player.getY()), -20000000, 20000000),
            MathHelper.clamp(packet.getZ(player.getZ()), -30000000, 30000000));
        var movement = target.subtract(player.getEntityPos());
        if (authority.touches(player.getBoundingBox(), movement) && !authority.ready(player.getBoundingBox(), movement, player.getStepHeight())) {
            authority.networkHold(); player.setVelocity(Vec3d.ZERO);
            requestTeleport(player.getX(), player.getY(), player.getZ(), player.getYaw(), player.getPitch());
            callback.cancel();
        }
    }
}
