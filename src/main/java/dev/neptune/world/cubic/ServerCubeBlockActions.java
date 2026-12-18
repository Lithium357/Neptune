package dev.neptune.world.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubeActorTransition;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.network.cubic.CubeBlockActionPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.world.RaycastContext;

import java.util.List;

/** Native block intent/table interaction; durable survival edits retain their versioned journal ownership. */
public final class ServerCubeBlockActions {
    private record Deferred(ServerPlayerEntity player, CubeBlockActionPayload action, String item, int slot, boolean creative, long deadline) { }
    private static final java.util.Map<net.minecraft.server.MinecraftServer, Deferred> deferred = new java.util.concurrent.ConcurrentHashMap<>();
    private ServerCubeBlockActions() { }
    public static void initialize() {
        PayloadTypeRegistry.playC2S().register(CubeBlockActionPayload.ID, CubeBlockActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(CubeBlockActionPayload.ID, (action, context) -> handle(context.player(), action));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(ServerCubeBlockActions::processDeferred);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> deferred.remove(server));
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            var queued = deferred.get(server); if (queued != null && queued.player() == handler.player) { deferred.remove(server); }
        });
    }
    private static void handle(ServerPlayerEntity player, CubeBlockActionPayload action) {
        var server = player.getEntityWorld().getServer();
        if (!server.isOnThread()) { throw new IllegalStateException("Block intent admission belongs to its server"); }
        if (deferred.containsKey(server)) { feedback(player, "A previous block intent is waiting for terrain; try again shortly."); return; }
        if (attempt(player, action)) { return; }
        var layer = CubeSurvivalEdits.of(server);
        if (layer.isEmpty() || deferred.size() >= 16) { feedback(player, "Terrain is still streaming or saving an edit; try again shortly."); return; }
        try {
            int slot = action.hand() == net.minecraft.util.Hand.MAIN_HAND ? player.getInventory().getSelectedSlot() : 40;
            deferred.put(server, new Deferred(player, action, layer.orElseThrow().captureIntentItem(player.getStackInHand(action.hand())), slot,
                player.isCreative(), System.nanoTime() + layer.orElseThrow().intentTimeoutNanos()));
            feedback(player, "Waiting for nearby terrain before applying the block intent.");
        } catch (java.io.IOException failure) { NeptuneMod.LOGGER.warn("Cannot retain bounded block intent", failure); feedback(player, "This item exceeds the configured block-intent budget."); }
    }
    private static void processDeferred(net.minecraft.server.MinecraftServer server) {
        var queued = deferred.get(server); if (queued == null) { return; }
        var player = queued.player(); var layer = CubeSurvivalEdits.of(server);
        try {
            if (layer.isEmpty() || server.getPlayerManager().getPlayer(player.getUuid()) != player || player.isCreative() != queued.creative()
                || System.nanoTime() >= queued.deadline() || queued.action().hand() == net.minecraft.util.Hand.MAIN_HAND && player.getInventory().getSelectedSlot() != queued.slot()
                || !layer.orElseThrow().matchesIntentItem(queued.item(), player.getStackInHand(queued.action().hand()))) {
                deferred.remove(server); feedback(player, "The waiting block intent expired or its held item changed; no item was consumed."); return;
            }
            if (attempt(player, queued.action())) { deferred.remove(server); }
        } catch (java.io.IOException failure) {
            deferred.remove(server); NeptuneMod.LOGGER.warn("Cannot decode retained block intent", failure); feedback(player, "Neptune could not restore the waiting block intent.");
        }
    }
    private static boolean attempt(ServerPlayerEntity player, CubeBlockActionPayload action) {
        var world = player.getEntityWorld(); var server = world.getServer();
        if (!server.isOnThread()) { throw new IllegalStateException("Cubic block action belongs to the server thread"); }
        var scene = CubeSavedBootstrap.session(server).orElse(null);
        if (scene == null || scene.interest().player() != player || scene.interest().sessionId() != action.session()
            || scene.phase() != CubeActorTransition.Phase.LIVE || CubeActorHolds.held(player)) { return true; }
        var authority = CubeWorldAuthority.of(world);
        if (authority == null || !authority.participates(player) || !player.isAlive()) { return true; }
        boolean survival = !player.isCreative();
        var inventory = CubeSurvivalEdits.of(server);
        if (survival && (!action.placing() || player.interactionManager.getGameMode() != net.minecraft.world.GameMode.SURVIVAL || inventory.isEmpty())) {
            feedback(player, "This saved source does not support this survival interaction yet."); return true;
        }
        if (!reachable(player, action)) { return true; }
        if (action.placing() && action.hand() == net.minecraft.util.Hand.MAIN_HAND
            && inventory.map(CubeSurvivalEdits::requiresNeighborReadiness).orElse(false)
            && world.getBlockState(action.position()).isOf(Blocks.CRAFTING_TABLE)
            && !(player.shouldCancelInteraction() && (!player.getMainHandStack().isEmpty() || !player.getOffHandStack().isEmpty()))) {
            if (!scene.interest().editReady() || inventory.orElseThrow().busy()
                || CubeItemRuntime.of(server).map(CubeItemRuntime::transferBusy).orElse(false)) { return false; }
            var state = world.getBlockState(action.position());
            if (!state.getBlock().isEnabled(world.getEnabledFeatures())) { return true; }
            var hit = new BlockHitResult(action.hit(), action.side(), action.position(), false);
            var held = player.getStackInHand(action.hand()); var original = held.copy();
            var result = state.onUseWithItem(held, world, player, action.hand(), hit);
            if (result.isAccepted()) {
                net.minecraft.advancement.criterion.Criteria.ITEM_USED_ON_BLOCK.trigger(player, action.position(), original);
            } else if (result instanceof net.minecraft.util.ActionResult.PassToDefaultBlockAction
                && state.onUse(world, player, hit).isAccepted()) {
                net.minecraft.advancement.criterion.Criteria.DEFAULT_BLOCK_USE.trigger(player, action.position());
            }
            return true;
        }
        var hit = action.hit();
        var repository = CubeSavedBootstrap.repository(server).orElseThrow();
        var target = action.position(); BlockState replacement;
        if (action.placing()) {
            var stack = player.getStackInHand(action.hand());
            if (stack.isEmpty()) { return true; }
            if (!(stack.getItem() instanceof BlockItem item) || !inventory.map(layer -> layer.supportsPlacement(item.getBlock().getDefaultState()))
                .orElse(item.getBlock().getClass() == Block.class)) {
                feedback(player, "This block's placement behavior is not integrated yet."); return true;
            }
            var placement = new ItemPlacementContext(player, action.hand(), stack, new BlockHitResult(hit, action.side(), target, false));
            target = placement.getBlockPos();
            if (!authority.contains(target) || !world.getWorldBorder().contains(target)) { return true; }
            if (inventory.map(CubeSurvivalEdits::requiresNeighborReadiness).orElse(false) && !placementNeighborsReady(authority, repository.definition(), target)) { return false; }
            replacement = item.getBlock().getPlacementState(placement);
            if (replacement == null || !world.getBlockState(target).isAir() || !replacement.canPlaceAt(world, target)
                || new Box(target).intersects(player.getBoundingBox())) { return true; }
        } else {
            var old = world.getBlockState(target);
            if (old.isAir() || !inert(world, target, old)) {
                feedback(player, "This cubic checkpoint supports creative breaking of inert full blocks."); return true;
            }
            if (!player.getMainHandStack().canMine(old, world, target, player)) { return true; }
            replacement = Blocks.AIR.getDefaultState();
        }
        if (!repository.definition().containsBlock(target.getX(), target.getY(), target.getZ()) || !authority.contains(target) || !world.getWorldBorder().contains(target)
            || action.placing() && !inert(world, target, replacement)) { return true; }
        var cube = CubePosition.fromBlock(target.getX(), target.getY(), target.getZ());
        try {
            if (survival) {
                final var position = target; final var state = replacement;
                int slot = action.hand() == net.minecraft.util.Hand.MAIN_HAND ? player.getInventory().getSelectedSlot() : 40;
                inventory.orElseThrow().begin(player, slot, position, world.getBlockState(position), state, () ->
                    CubeSavedBootstrap.session(server).orElseThrow() == scene && scene.interest().player() == player
                    && scene.phase() == CubeActorTransition.Phase.LIVE && player.interactionManager.getGameMode() == net.minecraft.world.GameMode.SURVIVAL
                    && (action.hand() != net.minecraft.util.Hand.MAIN_HAND || player.getInventory().getSelectedSlot() == slot)
                    && reachable(player, action) && authority.contains(position) && world.getWorldBorder().contains(position)
                    && world.getBlockState(position).isAir() && !new Box(position).intersects(player.getBoundingBox()));
                return true;
            }
            var operation = scene.interest().edit(cube, List.of(new NativeCubeRepository.BlockEdit(
                Math.floorMod(target.getX(), 16), Math.floorMod(target.getY(), 16), Math.floorMod(target.getZ(), 16), replacement)));
            operation.applied().whenComplete((ignored, failure) -> {
                if (failure != null) {
                    NeptuneMod.LOGGER.error("Creative cubic block action failed", failure);
                    server.execute(() -> feedback(player, "Neptune could not apply this block edit. See the game log."));
                }
            });
        } catch (CubeResidency.CapacityException busy) { return false; }
        catch (java.io.IOException failure) { NeptuneMod.LOGGER.error("Survival edit could not be prepared", failure); feedback(player, "Neptune could not prepare this edit; no item was consumed."); }
        return true;
    }
    static boolean reachable(ServerPlayerEntity player, CubeBlockActionPayload action) {
        var world = player.getEntityWorld(); var authority = CubeWorldAuthority.of(world);
        if (authority == null || !authority.participates(player) || !player.isAlive() || CubeActorHolds.held(player)
            || !authority.contains(action.position()) || !world.getWorldBorder().contains(action.position())
            || !player.canInteractWithBlockAt(action.position(), 0)) { return false; }
        var origin = player.getEyePos(); var hit = action.hit();
        if (origin.squaredDistanceTo(hit) > player.getBlockInteractionRange() * player.getBlockInteractionRange()) { return false; }
        var ray = world.raycast(new RaycastContext(origin, hit.add(hit.subtract(origin).normalize().multiply(0.01)),
            RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
        return ray.getType() == HitResult.Type.BLOCK && ray.getBlockPos().equals(action.position()) && ray.getSide() == action.side();
    }
    private static boolean placementNeighborsReady(CubeWorldAuthority authority, dev.neptune.cubic.CubeWorldDefinition definition, net.minecraft.util.math.BlockPos position) {
        long minimumX = -(long) definition.width() / 2, minimumZ = -(long) definition.length() / 2;
        var box = new Box(Math.max(position.getX() - 1L, minimumX), Math.max(position.getY() - 1L, definition.minimumY()), Math.max(position.getZ() - 1L, minimumZ),
            Math.min(position.getX() + 2L, minimumX + definition.width()), Math.min(position.getY() + 2L, (long) definition.maxYInclusive() + 1), Math.min(position.getZ() + 2L, minimumZ + definition.length()));
        return authority.ready(box, net.minecraft.util.math.Vec3d.ZERO, 0);
    }
    private static boolean inert(net.minecraft.world.World world, net.minecraft.util.math.BlockPos position, BlockState state) {
        boolean supported = CubeSurvivalEdits.of(world.getServer()).map(layer -> layer.supportsPlacement(state)).orElse(state.getBlock().getClass() == Block.class);
        return supported && !state.hasBlockEntity() && state.getFluidState().isEmpty() && state.isFullCube(world, position);
    }
    private static void feedback(ServerPlayerEntity player, String message) { player.sendMessage(Text.literal(message), true); }
}
