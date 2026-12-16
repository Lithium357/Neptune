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

/** First native input slice: creative inert full blocks. Survival and block events remain explicit release gates. */
public final class ServerCubeBlockActions {
    private ServerCubeBlockActions() { }
    public static void initialize() {
        PayloadTypeRegistry.playC2S().register(CubeBlockActionPayload.ID, CubeBlockActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(CubeBlockActionPayload.ID, (action, context) -> handle(context.player(), action));
    }
    private static void handle(ServerPlayerEntity player, CubeBlockActionPayload action) {
        var world = player.getEntityWorld(); var server = world.getServer();
        if (!server.isOnThread()) { throw new IllegalStateException("Cubic block action belongs to the server thread"); }
        var scene = CubeSavedBootstrap.session(server).orElse(null);
        if (scene == null || scene.interest().player() != player || scene.interest().sessionId() != action.session()
            || scene.phase() != CubeActorTransition.Phase.LIVE || CubeActorHolds.held(player)) { return; }
        var authority = CubeWorldAuthority.of(world);
        if (authority == null || !authority.participates(player) || !player.isAlive()) { return; }
        if (!player.isCreative()) { feedback(player, "Cubic survival block interactions are still in development."); return; }
        if (!authority.contains(action.position()) || !world.getWorldBorder().contains(action.position())) { return; }
        if (!player.canInteractWithBlockAt(action.position(), 0)) { return; }
        var origin = player.getEyePos(); var hit = action.hit();
        if (origin.squaredDistanceTo(hit) > player.getBlockInteractionRange() * player.getBlockInteractionRange()) { return; }
        var direction = hit.subtract(origin).normalize();
        var ray = world.raycast(new RaycastContext(origin, hit.add(direction.multiply(0.01)), RaycastContext.ShapeType.OUTLINE,
            RaycastContext.FluidHandling.NONE, player));
        if (ray.getType() != HitResult.Type.BLOCK || !ray.getBlockPos().equals(action.position()) || ray.getSide() != action.side()) { return; }
        var repository = CubeSavedBootstrap.repository(server).orElseThrow();
        var target = action.position(); BlockState replacement;
        if (action.placing()) {
            var stack = player.getStackInHand(action.hand());
            if (!(stack.getItem() instanceof BlockItem item) || item.getBlock().getClass() != Block.class) {
                feedback(player, "This cubic checkpoint supports creative placement of inert full blocks."); return;
            }
            var placement = new ItemPlacementContext(player, action.hand(), stack, new BlockHitResult(hit, action.side(), target, false));
            target = placement.getBlockPos(); replacement = item.getBlock().getPlacementState(placement);
            if (replacement == null || !world.getBlockState(target).isAir() || !replacement.canPlaceAt(world, target)
                || new Box(target).intersects(player.getBoundingBox())) { return; }
        } else {
            var old = world.getBlockState(target);
            if (old.isAir() || !inert(world, target, old)) {
                feedback(player, "This cubic checkpoint supports creative breaking of inert full blocks."); return;
            }
            if (!player.getMainHandStack().canMine(old, world, target, player)) { return; }
            replacement = Blocks.AIR.getDefaultState();
        }
        if (!repository.definition().containsBlock(target.getX(), target.getY(), target.getZ()) || !authority.contains(target) || !world.getWorldBorder().contains(target)
            || action.placing() && !inert(world, target, replacement)) { return; }
        var cube = CubePosition.fromBlock(target.getX(), target.getY(), target.getZ());
        try {
            var operation = scene.interest().edit(cube, List.of(new NativeCubeRepository.BlockEdit(
                Math.floorMod(target.getX(), 16), Math.floorMod(target.getY(), 16), Math.floorMod(target.getZ(), 16), replacement)));
            operation.applied().whenComplete((ignored, failure) -> {
                if (failure != null) {
                    NeptuneMod.LOGGER.error("Creative cubic block action failed", failure);
                    server.execute(() -> feedback(player, "Neptune could not apply this block edit. See the game log."));
                }
            });
        } catch (CubeResidency.CapacityException busy) { feedback(player, "Terrain is still streaming or saving an edit; try again shortly."); }
    }
    private static boolean inert(net.minecraft.world.World world, net.minecraft.util.math.BlockPos position, BlockState state) {
        return state.getBlock().getClass() == Block.class && !state.hasBlockEntity() && state.getFluidState().isEmpty() && state.isFullCube(world, position);
    }
    private static void feedback(ServerPlayerEntity player, String message) { player.sendMessage(Text.literal(message), true); }
}
