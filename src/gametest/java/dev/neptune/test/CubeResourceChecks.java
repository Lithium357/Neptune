package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.block.*;
import net.minecraft.item.*;
import net.minecraft.util.math.*;
import net.minecraft.util.hit.BlockHitResult;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

final class CubeResourceChecks {
    static void atSpawn(ClientGameTestContext context, TestSingleplayerContext game) {
        var selected = new AtomicReference<BlockPos>(); var original = new double[3];
        var standing = new AtomicReference<BlockPos>();
        game.getServer().runOnServer(server -> {
            var player = CubeSurvivalInputChecks.player(server); original[0] = player.getX(); original[1] = player.getY(); original[2] = player.getZ();
            if (server.getOverworld().getBlockState(player.getBlockPos().down()).isOf(Blocks.GRASS_BLOCK)) { return; }
            var repository = CubeSavedBootstrap.repository(server).orElseThrow(); var center = player.getBlockPos();
            for (int radius = 1; radius <= 32 && standing.get() == null; radius++) {
                for (int dz = -radius; dz <= radius && standing.get() == null; dz++) { for (int dx = -radius; dx <= radius && standing.get() == null; dx++) {
                    if (Math.abs(dx) != radius && Math.abs(dz) != radius) { continue; }
                    for (int dy = -16; dy <= 4; dy++) {
                        var ground = center.add(dx, dy, dz); var target = ground.east();
                        if (resident(repository, ground, Blocks.GRASS_BLOCK) && resident(repository, target, Blocks.GRASS_BLOCK)
                            && clear(repository, ground.up()) && clear(repository, ground.up(2)) && clear(repository, target.up()) && clear(repository, target.up(2))) {
                            standing.set(ground.up()); break;
                        }
                    }
                } }
            }
            require(standing.get() != null, "A canopy spawn has a bounded naturally exposed grass clearing; no fixture terrain is placed");
        });
        if (standing.get() != null) {
            var travel = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>(); var position = standing.get();
            game.getServer().runOnServer(server -> travel.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(new CubeWorldSession.Target(position.getX() + 0.5, position.getY() + 0.01, position.getZ() + 0.5, 0, 0))));
            context.waitFor(client -> travel.get().isDone(), 6000); travel.get().join(); context.waitFor(client -> client.player.isOnGround(), 6000);
        }
        game.getServer().runOnServer(server -> {
            var rules = new CubeResourceRules(true); var legacy = new CubeResourceRules(false);
            for (var block : new Block[]{Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.OAK_LOG}) {
                require(rules.block(block.getDefaultState(), false) && rules.block(block.getDefaultState(), true), "Inherited native defaults support " + block);
            }
            for (var block : new Block[]{Blocks.ICE, Blocks.COAL_ORE, Blocks.CHEST}) { require(!rules.block(block.getDefaultState(), false), "Specialized native callbacks remain explicit: " + block); }
            for (var item : new Item[]{Items.IRON_PICKAXE, Items.IRON_AXE, Items.IRON_SHOVEL, Items.IRON_HOE, Items.DIRT, Items.WRITTEN_BOOK}) {
                require(rules.tool(new ItemStack(item)), "Inherited native mining item method supports " + item);
            }
            require(!rules.tool(new ItemStack(Items.SHEARS)), "Specialized shears callback is not silently skipped");
            require(!legacy.block(Blocks.GRASS_BLOCK.getDefaultState(), false) && !legacy.block(Blocks.OAK_LOG.getDefaultState(), true)
                && !legacy.tool(new ItemStack(Items.IRON_SHOVEL)) && legacy.block(Blocks.STONE.getDefaultState(), true), "Old saved resource policy is unchanged");
            var player = CubeSurvivalInputChecks.player(server);
            for (var offset : new int[][]{{1,0}, {-1,0}, {0,1}, {0,-1}}) {
                var position = player.getBlockPos().down().add(offset[0], 0, offset[1]); var world = server.getOverworld();
                var hit = Vec3d.ofCenter(position).add(0, 0.5, 0); var origin = player.getEyePos();
                var ray = world.raycast(new net.minecraft.world.RaycastContext(origin, hit.add(hit.subtract(origin).normalize().multiply(0.01)),
                    net.minecraft.world.RaycastContext.ShapeType.OUTLINE, net.minecraft.world.RaycastContext.FluidHandling.NONE, player));
                if (world.getBlockState(position).isOf(Blocks.GRASS_BLOCK) && ray.getBlockPos().equals(position) && ray.getSide() == Direction.UP) { selected.set(position); break; }
            }
            require(selected.get() != null, "Actual born-world geography exposes visible natural grass beside spawn");
            player.getInventory().setStack(0, new ItemStack(Items.IRON_SHOVEL)); player.getInventory().setSelectedSlot(0); player.currentScreenHandler.syncState();
            NeptuneMod.LOGGER.info("CUBE RESOURCE CONTRACT PASS: named-runtime inherited tool/block callbacks, grass/log acceptance, ice/XP/container/shears rejection, legacy policy unchanged");
        });
        context.waitTicks(3); var position = selected.get();
        context.runOnClient(client -> {
            client.player.getInventory().setSelectedSlot(0); var hit = Vec3d.ofCenter(position).add(0, 0.5, 0);
            var delta = hit.subtract(client.player.getEyePos()); client.player.setYaw((float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90));
            client.player.setPitch((float) -Math.toDegrees(Math.atan2(delta.y, Math.hypot(delta.x, delta.z))));
            client.crosshairTarget = new BlockHitResult(hit, Direction.UP, position, false); client.options.attackKey.setPressed(true);
            require(client.interactionManager.attackBlock(position, Direction.UP), "Native shovel attack begins natural grass mining");
        });
        var removed = new AtomicBoolean();
        try {
            for (int tick = 0; tick < 1200 && !removed.get(); tick++) {
                context.waitTicks(1); game.getServer().runOnServer(server -> removed.set(server.getOverworld().getBlockState(position).isAir()));
            }
        } finally { context.runOnClient(client -> { client.options.attackKey.setPressed(false); if (client.interactionManager != null) { client.interactionManager.cancelBlockBreaking(); } }); }
        require(removed.get(), "Held native input mines the natural spawn grass");
        CubeSurvivalInputChecks.await(context, game, server -> !CubeItemRuntime.of(server).orElseThrow().transferBusy()
            && !CubeSavedBootstrap.session(server).orElseThrow().interest().editing());
        var travel = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        game.getServer().runOnServer(server -> travel.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(
            new CubeWorldSession.Target(position.getX() + 0.5, position.getY() + 0.2, position.getZ() + 0.5, 0, 0))));
        context.waitFor(client -> travel.get().isDone(), 6000); travel.get().join();
        CubeSurvivalInputChecks.await(context, game, server -> dirt(CubeSurvivalInputChecks.player(server)) == 1 && !CubeItemRuntime.of(server).orElseThrow().transferBusy());
        game.getServer().runOnServer(server -> {
            var player = CubeSurvivalInputChecks.player(server);
            require(player.getInventory().getStack(0).isOf(Items.IRON_SHOVEL) && player.getInventory().getStack(0).getDamage() == 1, "Native shovel wears once and returns to its original slot");
            travel.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(new CubeWorldSession.Target(original[0], original[1], original[2], 0, 0)));
        });
        context.waitFor(client -> travel.get().isDone(), 6000); travel.get().join();
        NeptuneMod.LOGGER.info("CUBE NATURAL SOIL RESOURCE PASS: actual grass{} -> AIR, native shovel wear1, native dirt pickup1, original safe spawn restored", position);
    }
    private static int dirt(net.minecraft.server.network.ServerPlayerEntity player) { int count = 0; for (int slot = 0; slot < player.getInventory().size(); slot++) { var stack = player.getInventory().getStack(slot); if (stack.isOf(Items.DIRT)) { count += stack.getCount(); } } return count; }
    private static BlockState state(NativeCubeRepository repository, BlockPos position) { return repository.resident(dev.neptune.cubic.CubePosition.fromBlock(position.getX(), position.getY(), position.getZ())).map(value -> value.blockState(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16))).orElse(null); }
    private static boolean clear(NativeCubeRepository repository, BlockPos position) { var value = state(repository, position); return value != null && value.isAir(); }
    private static boolean resident(NativeCubeRepository repository, BlockPos position, Block block) { var value = state(repository, position); return value != null && value.isOf(block); }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
