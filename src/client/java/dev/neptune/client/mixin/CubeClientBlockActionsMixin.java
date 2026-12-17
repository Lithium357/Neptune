package dev.neptune.client.mixin;

import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.network.cubic.CubeBlockActionPayload;
import dev.neptune.network.cubic.CubeMiningActionPayload;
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
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayerInteractionManager.class)
public abstract class CubeClientBlockActionsMixin {
    @Shadow private int blockBreakingCooldown;
    @Invoker("syncSelectedSlot") protected abstract void neptune$syncSelectedSlot();
    @Unique private CubeBlockActionPayload neptune$miningTarget;
    @Unique private net.minecraft.item.ItemStack neptune$miningTool = net.minecraft.item.ItemStack.EMPTY;
    @Unique private float neptune$miningProgress;
    @Unique private int neptune$miningDisplay = -1;
    @Unique private int neptune$miningTick = Integer.MIN_VALUE;

    @Unique private static boolean neptune$cubic() {
        var client = MinecraftClient.getInstance();
        var authority = client.world == null ? null : CubeWorldAuthority.of(client.world);
        return authority != null && client.player != null && authority.participates(client.player);
    }
    @Unique private static boolean neptune$canEdit(boolean placing) {
        var player = MinecraftClient.getInstance().player;
        if (CubeActorHolds.held(player) || !ClientCubeStreams.state().active()) { return false; }
        if (!player.isCreative() && (player.isSpectator() || !player.getAbilities().allowModifyWorld)) { return false; }
        return true;
    }
    @Unique private static void neptune$send(boolean placing, Hand hand, BlockPos position, Direction side, Vec3d hit) {
        ClientPlayNetworking.send(new CubeBlockActionPayload(ClientCubeStreams.state().session(), placing, hand, position, side,
            Math.clamp(hit.x - position.getX(), 0, 1), Math.clamp(hit.y - position.getY(), 0, 1), Math.clamp(hit.z - position.getZ(), 0, 1)));
    }
    @Inject(method = "interactBlock", at = @At("HEAD"), cancellable = true)
    private void neptune$place(ClientPlayerEntity player, Hand hand, BlockHitResult hit, CallbackInfoReturnable<ActionResult> callback) {
        if (!neptune$cubic()) { return; }
        neptune$syncSelectedSlot();
        if (neptune$canEdit(true)) { neptune$send(true, hand, hit.getBlockPos(), hit.getSide(), hit.getPos()); callback.setReturnValue(ActionResult.SUCCESS); }
        else { callback.setReturnValue(ActionResult.FAIL); }
    }
    @Inject(method = "attackBlock", at = @At("HEAD"), cancellable = true)
    private void neptune$break(BlockPos position, Direction side, CallbackInfoReturnable<Boolean> callback) {
        if (!neptune$cubic()) { return; }
        neptune$syncSelectedSlot();
        callback.setReturnValue(MinecraftClient.getInstance().player.isCreative() ? neptune$breakNow(position, side) : neptune$mine(position, side, true));
    }
    @Inject(method = "updateBlockBreakingProgress", at = @At("HEAD"), cancellable = true)
    private void neptune$continueBreaking(BlockPos position, Direction side, CallbackInfoReturnable<Boolean> callback) {
        if (!neptune$cubic()) { return; }
        neptune$syncSelectedSlot();
        if (!MinecraftClient.getInstance().player.isCreative()) { callback.setReturnValue(neptune$mine(position, side, false)); return; }
        if (blockBreakingCooldown > 0) { blockBreakingCooldown--; callback.setReturnValue(true); return; }
        callback.setReturnValue(neptune$breakNow(position, side));
    }
    @Unique private boolean neptune$breakNow(BlockPos position, Direction side) {
        if (neptune$canEdit(false)) {
            var client = MinecraftClient.getInstance();
            if (!client.world.getWorldBorder().contains(position)
                || !client.player.getMainHandStack().canMine(client.world.getBlockState(position), client.world, position, client.player)) { return false; }
            var hit = Vec3d.ofCenter(position).add(Vec3d.of(side.getVector()).multiply(0.5));
            neptune$send(false, Hand.MAIN_HAND, position, side, hit); blockBreakingCooldown = 5;
        }
        return true;
    }
    @Inject(method = "cancelBlockBreaking", at = @At("HEAD"), cancellable = true)
    private void neptune$cancelMining(CallbackInfo callback) {
        if (!neptune$cubic()) { neptune$miningTarget = null; return; }
        if (neptune$miningTarget != null && ClientCubeStreams.state().active()) {
            ClientPlayNetworking.send(new CubeMiningActionPayload(CubeMiningActionPayload.Action.CANCEL, neptune$miningTarget));
            MinecraftClient.getInstance().player.sendMessage(Text.empty(), true);
        }
        neptune$miningTarget = null; neptune$miningProgress = 0; neptune$miningDisplay = -1; callback.cancel();
    }
    @Unique private boolean neptune$mine(BlockPos position, Direction side, boolean starting) {
        var client = MinecraftClient.getInstance();
        if (!neptune$canEdit(false) || !client.world.getWorldBorder().contains(position)) { return false; }
        var state = client.world.getBlockState(position);
        if (state.isAir() || !client.player.getMainHandStack().canMine(state, client.world, position, client.player)) { return false; }
        boolean fresh = starting || neptune$miningTarget == null || !neptune$miningTarget.position().equals(position)
            || neptune$miningTarget.session() != ClientCubeStreams.state().session() || !net.minecraft.item.ItemStack.areEqual(neptune$miningTool, client.player.getMainHandStack());
        var hit = client.crosshairTarget instanceof BlockHitResult ray && ray.getBlockPos().equals(position) ? ray.getPos()
            : Vec3d.ofCenter(position).add(Vec3d.of(side.getVector()).multiply(0.5));
        neptune$miningTarget = new CubeBlockActionPayload(ClientCubeStreams.state().session(), false, Hand.MAIN_HAND, position, side,
            Math.clamp(hit.x - position.getX(), 0, 1), Math.clamp(hit.y - position.getY(), 0, 1), Math.clamp(hit.z - position.getZ(), 0, 1));
        if (fresh) { neptune$miningProgress = 0; neptune$miningDisplay = -1; neptune$miningTick = Integer.MIN_VALUE; neptune$miningTool = client.player.getMainHandStack().copy(); }
        ClientPlayNetworking.send(new CubeMiningActionPayload(fresh ? CubeMiningActionPayload.Action.START : CubeMiningActionPayload.Action.CONTINUE, neptune$miningTarget));
        float delta = state.calcBlockBreakingDelta(client.player, client.world, position);
        if (neptune$miningTick != client.player.age && Float.isFinite(delta) && delta > 0) {
            neptune$miningProgress = Math.min(1, neptune$miningProgress + delta); neptune$miningTick = client.player.age;
        }
        int display = (int) (neptune$miningProgress * 20);
        if (display != neptune$miningDisplay) { client.player.sendMessage(Text.literal("Mining: " + display * 5 + "%"), true); neptune$miningDisplay = display; }
        return true;
    }
}
