package dev.neptune.world.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.*;
import dev.neptune.network.cubic.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.block.*;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.GameMode;
import java.util.*;

/** Owner-thread, tick-paced native mining progress; only its completed intent can reserve resources. */
public final class ServerCubeMining {
    private static final Map<net.minecraft.server.MinecraftServer, Progress> active = new java.util.concurrent.ConcurrentHashMap<>();
    private static final class Progress {
        final ServerPlayerEntity player;
        final BlockState block;
        final int slot;
        final ItemStack tool;
        CubeBlockActionPayload target;
        long tick = Long.MIN_VALUE, heard;
        float amount;
        Progress(ServerPlayerEntity player, CubeBlockActionPayload target) {
            this.player = player; this.target = target; block = player.getEntityWorld().getBlockState(target.position());
            slot = player.getInventory().getSelectedSlot(); tool = player.getMainHandStack().copy();
        }
    }
    public static void initialize() {
        PayloadTypeRegistry.playC2S().register(CubeMiningActionPayload.ID, CubeMiningActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(CubeMiningActionPayload.ID, (payload, context) -> handle(context.player(), payload));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var value = active.get(server);
            if (value != null && (!valid(value, true) || server.getTicks() - value.heard > 2)) { active.remove(server); }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(active::remove);
    }
    private static boolean valid(Progress value, boolean checkTool) {
        var player = value.player; var server = player.getEntityWorld().getServer();
        var scene = CubeSavedBootstrap.session(server).orElse(null);
        return server.getPlayerManager().getPlayer(player.getUuid()) == player && scene != null && scene.interest().player() == player
            && scene.interest().sessionId() == value.target.session() && scene.phase() == CubeActorTransition.Phase.LIVE
            && player.interactionManager.getGameMode() == GameMode.SURVIVAL && !CubeActorHolds.held(player)
            && player.getInventory().getSelectedSlot() == value.slot && (!checkTool || ItemStack.areEqual(player.getMainHandStack(), value.tool))
            && ServerCubeBlockActions.reachable(player, value.target)
            && player.getEntityWorld().getBlockState(value.target.position()).equals(value.block);
    }
    private static void handle(ServerPlayerEntity player, CubeMiningActionPayload payload) {
        var server = player.getEntityWorld().getServer();
        if (!server.isOnThread()) { throw new IllegalStateException("Mining progress belongs to the server owner"); }
        var current = active.get(server); var action = payload.target();
        if (payload.action() == CubeMiningActionPayload.Action.CANCEL) {
            if (current != null && current.player == player && current.target.session() == action.session()) { active.remove(server); }
            return;
        }
        var items = CubeItemRuntime.of(server).orElse(null);
        if (items == null || !items.supportsMining()) { active.remove(server); return; }
        var scene = CubeSavedBootstrap.session(server).orElse(null);
        if (scene == null || scene.interest().player() != player || scene.interest().sessionId() != action.session()
            || scene.phase() != CubeActorTransition.Phase.LIVE || player.interactionManager.getGameMode() != GameMode.SURVIVAL
            || !ServerCubeBlockActions.reachable(player, action)) { active.remove(server); return; }
        if (payload.action() == CubeMiningActionPayload.Action.START) {
            if (current == null || !current.target.position().equals(action.position()) || !valid(current, true)) { current = new Progress(player, action); active.put(server, current); }
        } else if (current == null || !current.target.position().equals(action.position())) { return; }
        if (current == null) { return; }
        current.target = action;
        if (!valid(current, true) || current.block.isAir() || !items.supportsMiningBlock(current.block) || current.block.hasBlockEntity()
            || !current.block.getFluidState().isEmpty() || !current.block.isFullCube(player.getEntityWorld(), action.position())
            || !player.getMainHandStack().canMine(current.block, player.getEntityWorld(), action.position(), player)) { active.remove(server); return; }
        long tick = server.getTicks(); current.heard = tick;
        if (items.transferBusy() || CubeSurvivalEdits.of(server).orElseThrow().busy()) { return; }
        if (current.tick != tick) {
            float delta = current.block.calcBlockBreakingDelta(player, player.getEntityWorld(), action.position());
            if (!Float.isFinite(delta) || delta <= 0) { active.remove(server); return; }
            current.amount += delta; current.tick = tick;
        }
        if (current.amount < 1) { return; }
        try {
            var completed = current;
            items.mine(player, action.position(), current.block, () -> valid(completed, false)); active.remove(server);
        } catch (CubeResidency.CapacityException pressure) { /* Completed progress waits for bounded admission while input remains held. */ }
        catch (java.io.IOException failure) {
            active.remove(server); NeptuneMod.LOGGER.warn("Cannot prepare mining; block and tool retained", failure);
            player.sendMessage(net.minecraft.text.Text.literal("Neptune cannot prepare this block's mining outcome yet. See the game log."), true);
        }
    }
}
