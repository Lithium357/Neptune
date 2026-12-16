package dev.neptune.client.mixin;

import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.network.cubic.CubeBlockActionPayload;
import dev.neptune.world.cubic.CubeActorHolds;
import dev.neptune.world.cubic.CubeWorldAuthority;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientPlayerInteractionManager.class)
public abstract class CubeClientBlockActionsMixin {
    @Shadow private int blockBreakingCooldown;

    @Unique private static boolean neptune$cubic() {
        var client = MinecraftClient.getInstance();
        var authority = client.world == null ? null : CubeWorldAuthority.of(client.world);
        return authority != null && client.player != null && authority.participates(client.player);
    }
    @Unique private static boolean neptune$canEdit() {
        var player = MinecraftClient.getInstance().player;
        if (CubeActorHolds.held(player) || !ClientCubeStreams.state().active()) { return false; }
        if (!player.isCreative()) {
            player.sendMessage(Text.literal("Cubic survival block interactions are still in development."), true); return false;
        }
        return true;
    }
    @Unique private static void neptune$send(boolean placing, Hand hand, BlockPos position, Direction side, Vec3d hit) {
        ClientPlayNetworking.send(new CubeBlockActionPayload(ClientCubeStreams.state().session(), placing, hand, position, side,
            Math.clamp(hit.x - position.getX(), 0, 1), Math.clamp(hit.y - position.getY(), 0, 1), Math.clamp(hit.z - position.getZ(), 0, 1)));
    }
    @Inject(method = "interactBlock", at = @At("HEAD"), cancellable = true)
    private void neptune$place(ClientPlayerEntity player, Hand hand, BlockHitResult hit, CallbackInfoReturnable<ActionResult> callback) {
        if (!neptune$cubic()) { return; }
        if (neptune$canEdit()) { neptune$send(true, hand, hit.getBlockPos(), hit.getSide(), hit.getPos()); callback.setReturnValue(ActionResult.SUCCESS); }
        else { callback.setReturnValue(ActionResult.FAIL); }
    }
    @Inject(method = {"attackBlock", "updateBlockBreakingProgress"}, at = @At("HEAD"), cancellable = true)
    private void neptune$break(BlockPos position, Direction side, CallbackInfoReturnable<Boolean> callback) {
        if (!neptune$cubic()) { return; }
        if (blockBreakingCooldown > 0) { blockBreakingCooldown--; callback.setReturnValue(true); return; }
        if (neptune$canEdit()) {
            var hit = Vec3d.ofCenter(position).add(Vec3d.of(side.getVector()).multiply(0.5));
            neptune$send(false, Hand.MAIN_HAND, position, side, hit); blockBreakingCooldown = 5;
        }
        callback.setReturnValue(true);
    }
}
