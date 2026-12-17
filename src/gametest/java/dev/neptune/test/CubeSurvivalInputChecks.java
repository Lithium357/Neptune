package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.item.*;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.*;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.GameMode;

import java.nio.file.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

final class CubeSurvivalInputChecks {
    record Recovery(BlockPos target) { }
    static Recovery beforeQuit(ClientGameTestContext context, TestSingleplayerContext game, BlockPos support) {
        var target = support.west();
        clear(context, game, target);
        game.getServer().runOnServer(server -> {
            var player = player(server); player.getInventory().setStack(1, new ItemStack(Items.STONE, 5)); sync(player);
        });
        context.waitFor(client -> client.player.getInventory().getStack(1).getCount() == 5, 600);
        place(context, game, support, 1);
        await(context, game, server -> !edits(server).busy() && server.getOverworld().getBlockState(target).isOf(Blocks.STONE));
        game.getServer().runOnServer(server -> {
            require(player(server).getInventory().getStack(1).getCount() == 4, "One successful survival placement costs exactly one item");
            require(!((CubePlayerEditMetadata) player(server)).neptune$inventoryEditPending(), "Successful survival cost has a settled native receipt");
        });
        context.waitFor(client -> client.player.getInventory().getStack(1).getCount() == 4, 600);
        clear(context, game, target);
        try (var gate = gate(game, target, true)) {
            place(context, game, support, 1); entered(context, game, gate);
            game.getServer().runOnServer(server -> {
                var player = player(server);
                require(player.getInventory().getStack(1).getCount() == 3, "The item is reserved before physical cube IO");
                var remaining = player.getInventory().getStack(1);
                player.getInventory().setStack(5, remaining); player.getInventory().setStack(1, new ItemStack(Items.DIRT, 64)); sync(player);
            });
        }
        await(context, game, server -> !edits(server).busy());
        game.getServer().runOnServer(server -> {
            require(stones(player(server)) == 4 && player(server).getInventory().getStack(1).isOf(Items.DIRT)
                && player(server).getInventory().getStack(1).getCount() == 64, "Failed IO refunds the original item, preserving moved stacks and a different held item");
            require(server.getOverworld().getBlockState(target).isAir(), "Failed survival write leaves terrain unchanged");
            player(server).getInventory().setStack(1, new ItemStack(Items.STONE, 4));
            for (int slot = 0; slot < 36; slot++) { if (slot != 1 && player(server).getInventory().getStack(slot).isOf(Items.STONE)) { player(server).getInventory().setStack(slot, ItemStack.EMPTY); } }
            sync(player(server));
        });
        place(context, game, support, 1);
        await(context, game, server -> !edits(server).busy() && server.getOverworld().getBlockState(target).isOf(Blocks.STONE));

        var second = support.add(0, 0, 2);
        var setup = new AtomicReference<ServerCubeInterest.Edit>();
        game.getServer().runOnServer(server -> {
            require(server.getOverworld().getBlockState(second).isAir() && server.getOverworld().getBlockState(second.west()).isAir(), "Second transaction fixture uses available source air");
        });
        setup.set(CubeLiveEditChecks.admit(context, game, cube(second), second, Blocks.GLOWSTONE.getDefaultState()));
        context.waitFor(client -> setup.get().applied().isDone(), 2400); setup.get().applied().join();
        game.getServer().runOnServer(server -> {
            var player = player(server);
            for (int slot = 0; slot < 36; slot++) { player.getInventory().setStack(slot, new ItemStack(Items.DIRT, 64)); }
            player.setStackInHand(Hand.OFF_HAND, new ItemStack(Items.DIRT, 64));
            var reserved = new ItemStack(Items.STONE, 1);
            reserved.set(net.minecraft.component.DataComponentTypes.CUSTOM_NAME, net.minecraft.text.Text.literal("Neptune escrow"));
            player.getInventory().setStack(0, reserved); sync(player);
        });
        context.waitFor(client -> client.player.getInventory().getStack(0).isOf(Items.STONE), 600);
        try (var gate = gate(game, second.west(), true)) {
            place(context, game, second, 0); entered(context, game, gate);
            game.getServer().runOnServer(server -> {
                require(stones(player(server)) == 0 && ((CubePlayerEditMetadata) player(server)).neptune$inventoryEditPending(), "Last held item is durably reserved before IO");
                player(server).getInventory().setStack(0, new ItemStack(Items.DIRT, 64)); sync(player(server));
            });
        }
        await(context, game, server -> edits(server).waitingForSpace());
        game.getServer().runOnServer(server -> {
            require(stones(player(server)) == 0 && server.getOverworld().getBlockState(second.west()).isAir(), "A full inventory retains owed escrow without creating a block or deleting it");
            boolean fenced = false;
            try { CubeSavedBootstrap.session(server).orElseThrow().interest().edit(cube(second), java.util.List.of(new NativeCubeRepository.BlockEdit(
                Math.floorMod(second.getX(), 16), Math.floorMod(second.getY(), 16), Math.floorMod(second.getZ(), 16), Blocks.STONE.getDefaultState()))); }
            catch (CubeResidency.CapacityException expected) { fenced = true; }
            require(fenced, "All later palette mutations remain fenced while a journal outcome is unresolved");
            NeptuneMod.LOGGER.info("SURVIVAL INVENTORY/FULL REFUND PASS: high target={} one-item cost, moved-stack failed-IO refund, final named item retained in full-inventory escrow; journal must survive quit", second.west());
        });
        return new Recovery(second.west());
    }
    static void recover(ClientGameTestContext context, TestSingleplayerContext game, Recovery recovery) {
        game.getServer().runOnServer(server -> {
            require(edits(server).waitingForSpace() && stones(player(server)) == 0 && ((CubePlayerEditMetadata) player(server)).neptune$inventoryEditPending(), "Actual reopen restores full inventory plus its owed item record");
            player(server).getInventory().setStack(7, ItemStack.EMPTY); sync(player(server));
        });
        await(context, game, server -> !edits(server).busy());
        game.getServer().runOnServer(server -> {
            var player = player(server); var refunded = player.getInventory().getStack(7);
            require(stones(player) == 1 && refunded.isOf(Items.STONE) && "Neptune escrow".equals(refunded.getName().getString()), "Recovered item retains its full native components and appears exactly once");
            require(!((CubePlayerEditMetadata) player).neptune$inventoryEditPending(), "Recovery clears the saved receipt after the refund");
            NeptuneMod.LOGGER.info("SURVIVAL REFUND REOPEN PASS: {} one named item recovered into freed slot7, journal/fence cleared", recovery.target());
        });
    }
    static void place(ClientGameTestContext context, TestSingleplayerContext game, BlockPos support, int slot) {
        CubeLiveEditChecks.awaitSettled(context, game);
        context.runOnClient(client -> { client.player.getInventory().setSelectedSlot(slot); client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND, hit(support)); });
    }
    static BlockHitResult hit(BlockPos support) { return new BlockHitResult(new Vec3d(support.getX(), support.getY() + 0.5, support.getZ() + 0.5), Direction.WEST, support, false); }
    static CubeSkyWriteGate.Hold gate(TestSingleplayerContext game, BlockPos target, boolean failure) {
        var root = new AtomicReference<Path>();
        game.getServer().runOnServer(server -> root.set(CubeBootstrapSelection.directory(server.getSavePath(WorldSavePath.ROOT))));
        return CubeSkyWriteGate.arm(root.get(), cube(target), failure);
    }
    static void entered(ClientGameTestContext context, TestSingleplayerContext game, CubeSkyWriteGate.Hold gate) {
        for (int tick = 0; tick < 1200 && !gate.entered(); tick++) { context.waitTicks(1); }
        require(gate.entered(), "The survival intent reaches its actual physical cube write");
    }
    static void await(ClientGameTestContext context, TestSingleplayerContext game, java.util.function.Predicate<net.minecraft.server.MinecraftServer> condition) {
        var done = new AtomicBoolean();
        for (int tick = 0; tick < 2400 && !done.get(); tick++) {
            game.getServer().runOnServer(server -> done.set(condition.test(server)));
            if (!done.get()) { context.waitTicks(1); }
        }
        require(done.get(), "World-owned survival transaction reaches its expected state");
    }
    private static void clear(ClientGameTestContext context, TestSingleplayerContext game, BlockPos target) {
        game.getServer().runOnServer(server -> player(server).changeGameMode(GameMode.CREATIVE));
        context.waitFor(client -> client.player.isCreative(), 600); CubeLiveEditChecks.awaitSettled(context, game);
        context.runOnClient(client -> client.interactionManager.attackBlock(target, Direction.WEST));
        await(context, game, server -> !CubeSavedBootstrap.session(server).orElseThrow().interest().editing() && server.getOverworld().getBlockState(target).isAir());
        game.getServer().runOnServer(server -> player(server).changeGameMode(GameMode.SURVIVAL));
        context.waitFor(client -> !client.player.isCreative(), 600);
    }
    static CubeSurvivalEdits edits(net.minecraft.server.MinecraftServer server) { return CubeSurvivalEdits.of(server).orElseThrow(); }
    static ServerPlayerEntity player(net.minecraft.server.MinecraftServer server) { return server.getPlayerManager().getPlayerList().getFirst(); }
    static int stones(ServerPlayerEntity player) { int count = 0; for (int slot = 0; slot < player.getInventory().size(); slot++) { var stack = player.getInventory().getStack(slot); if (stack.isOf(Items.STONE)) { count += stack.getCount(); } } return count; }
    static void sync(ServerPlayerEntity player) { player.getInventory().markDirty(); player.currentScreenHandler.sendContentUpdates(); }
    static CubePosition cube(BlockPos position) { return CubePosition.fromBlock(position.getX(), position.getY(), position.getZ()); }
    static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
