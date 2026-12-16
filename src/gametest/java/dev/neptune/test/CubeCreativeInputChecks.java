package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.world.cubic.CubeSavedBootstrap;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.concurrent.atomic.AtomicBoolean;

/** Calls native client interaction methods; does not invoke the server edit API or send a test-only packet. */
final class CubeCreativeInputChecks {
    static BlockPos verify(ClientGameTestContext context, TestSingleplayerContext game, BlockPos support) {
        game.getServer().runOnServer(server -> {
            codec(server.getOverworld().getRegistryManager());
            var player = server.getPlayerManager().getPlayerList().getFirst();
            player.changeGameMode(GameMode.CREATIVE); player.setStackInHand(Hand.MAIN_HAND, new ItemStack(Items.DIRT, 64));
            player.getInventory().setStack(1, new ItemStack(Items.STONE, 64));
            player.getInventory().setStack(2, new ItemStack(Items.DIAMOND_SWORD));
            player.setStackInHand(Hand.OFF_HAND, new ItemStack(Items.BEDROCK, 64));
            player.currentScreenHandler.sendContentUpdates();
        });
        context.waitFor(client -> client.player.isCreative() && client.player.getMainHandStack().isOf(Items.DIRT)
            && client.player.getInventory().getStack(1).isOf(Items.STONE) && client.player.getOffHandStack().isOf(Items.BEDROCK), 600);
        var target = support.west();
        var hit = new BlockHitResult(new Vec3d(support.getX(), support.getY() + 0.5, support.getZ() + 0.5), Direction.WEST, support, false);
        perform(context, game, target, Blocks.STONE, () -> context.runOnClient(client -> {
            client.player.getInventory().setSelectedSlot(1);
            client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND, hit);
        }));
        perform(context, game, target, Blocks.AIR, () -> context.runOnClient(client -> client.interactionManager.attackBlock(target, Direction.WEST)));
        perform(context, game, target, Blocks.BEDROCK, () -> context.runOnClient(client -> client.interactionManager.interactBlock(client.player, Hand.OFF_HAND, hit)));
        context.runOnClient(client -> {
            client.player.getInventory().setSelectedSlot(2);
            require(!client.interactionManager.attackBlock(target, Direction.WEST), "Native held-sword restriction applies to fresh creative clicks");
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.neptune.network.cubic.CubeBlockActionPayload(
                dev.neptune.client.cubic.ClientCubeStreams.state().session(), false, Hand.MAIN_HAND, target, Direction.WEST, 0, 0.5, 0.5));
        });
        context.waitTicks(10);
        game.getServer().runOnServer(server -> {
            var player = server.getPlayerManager().getPlayerList().getFirst();
            require(player.getMainHandStack().isOf(Items.DIAMOND_SWORD), "Same-frame selection reaches server before the custom action");
            require(CubeSavedBootstrap.session(server).orElseThrow().interest().completedEdits() == 6
                && server.getOverworld().getBlockState(target).isOf(Blocks.BEDROCK), "Server also rejects a forged break while holding the prohibited item");
        });
        context.runOnClient(client -> {
            client.player.getInventory().setSelectedSlot(1);
            for (int update = 0; update < 5; update++) { client.interactionManager.updateBlockBreakingProgress(target, Direction.WEST); }
        });
        context.waitTicks(10);
        game.getServer().runOnServer(server -> require(CubeSavedBootstrap.session(server).orElseThrow().interest().completedEdits() == 6
            && server.getOverworld().getBlockState(target).isOf(Blocks.BEDROCK), "The first five held updates only consume the native creative repeat cooldown"));
        perform(context, game, target, Blocks.AIR, () -> context.runOnClient(client -> client.interactionManager.updateBlockBreakingProgress(target, Direction.WEST)));
        perform(context, game, target, Blocks.STONE, () -> context.runOnClient(client -> client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND, hit)));
        perform(context, game, target, Blocks.AIR, () -> context.runOnClient(client -> client.interactionManager.attackBlock(target, Direction.WEST)));
        perform(context, game, target, Blocks.STONE, () -> context.runOnClient(client -> client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND, hit)));
        game.getServer().runOnServer(server -> {
            var player = server.getPlayerManager().getPlayerList().getFirst();
            require(CubeSavedBootstrap.session(server).orElseThrow().interest().completedEdits() == 10, "Seven native client interactions produce exactly seven additional committed/applied edits");
            require(player.getMainHandStack().getCount() == 64, "Creative interaction preserves inventory count");
            require(server.getOverworld().getChunk(target).getBlockState(target).isAir(), "Client input never writes the native host or an aliased Y");
            player.changeGameMode(GameMode.SURVIVAL);
            require(player.getOffHandStack().isOf(Items.BEDROCK) && player.getOffHandStack().getCount() == 64, "Offhand creative placement preserves its actual stack");
            NeptuneMod.LOGGER.info("CUBIC CREATIVE INPUT PASS: same-frame slot switch, offhand bedrock, five held cooldown updates then sixth breaks, fresh click bypasses repeat cooldown; seven successful edits at {}; native held-sword rejection on client/server, host air, both stacks64", target);
        });
        context.waitFor(client -> !client.player.isCreative(), 600);
        context.runOnClient(client -> {
            client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND, hit);
            var stale = new dev.neptune.network.cubic.CubeBlockActionPayload(dev.neptune.client.cubic.ClientCubeStreams.state().session() + 1,
                false, Hand.MAIN_HAND, target, Direction.WEST, 0, 0.5, 0.5);
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(stale);
        });
        context.waitTicks(10);
        game.getServer().runOnServer(server -> require(CubeSavedBootstrap.session(server).orElseThrow().interest().completedEdits() == 10
            && server.getOverworld().getBlockState(target).isOf(Blocks.STONE), "Survival input and stale-session packet cannot mutate this creative-only checkpoint"));
        return target;
    }
    private static void codec(net.minecraft.registry.DynamicRegistryManager registries) {
        for (int y : new int[]{-12288, -10952, -2049, 0, 2048, 9048, 12287}) {
            var message = new dev.neptune.network.cubic.CubeBlockActionPayload(7, true, Hand.OFF_HAND,
                new BlockPos(-125000, y, 124999), Direction.WEST, 0, 0.75, 0.5);
            var bytes = new net.minecraft.network.RegistryByteBuf(io.netty.buffer.Unpooled.buffer(), registries);
            try {
                dev.neptune.network.cubic.CubeBlockActionPayload.CODEC.encode(bytes, message);
                require(bytes.readableBytes() <= 64, "Block intents have a bounded fixed-size body");
                require(dev.neptune.network.cubic.CubeBlockActionPayload.CODEC.decode(bytes).equals(message) && !bytes.isReadable(), "Full signed action coordinates and hit survive exact codec roundtrip");
                bytes.readerIndex(0); bytes.writerIndex(bytes.writerIndex() - 1);
                boolean refused = false;
                try { dev.neptune.network.cubic.CubeBlockActionPayload.CODEC.decode(bytes); }
                catch (IndexOutOfBoundsException expected) { refused = true; }
                require(refused, "Truncated action payload is rejected");
            } finally { bytes.release(); }
        }
        for (double bad : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -0.01, 1.01}) {
            boolean refused = false;
            try { new dev.neptune.network.cubic.CubeBlockActionPayload(1, true, Hand.MAIN_HAND, BlockPos.ORIGIN, Direction.UP, bad, 0.5, 0.5); }
            catch (IllegalArgumentException expected) { refused = true; }
            require(refused, "Nonfinite and outside-block hit coordinates are rejected");
        }
        NeptuneMod.LOGGER.info("CUBIC BLOCK ACTION CODEC PASS: seven full signed elevations -12288..12287, horizontal extremes, offhand and hit fields; truncated/nonfinite/outside-hit rejection");
    }
    private static void perform(ClientGameTestContext context, TestSingleplayerContext game, BlockPos position, net.minecraft.block.Block expected, Runnable action) {
        CubeLiveEditChecks.awaitSettled(context, game);
        action.run();
        var done = new AtomicBoolean();
        for (int tick = 0; tick < 2400 && !done.get(); tick++) {
            context.waitTicks(1);
            context.runOnClient(client -> done.set(client.world.getBlockState(position).isOf(expected)));
            if (done.get()) {
                game.getServer().runOnServer(server -> done.set(!CubeSavedBootstrap.session(server).orElseThrow().interest().editing()
                    && server.getOverworld().getBlockState(position).isOf(expected)));
            }
        }
        require(done.get(), "One native client input commits and publishes the requested creative block change without retries");
        var cube = dev.neptune.cubic.CubePosition.fromBlock(position.getX(), position.getY(), position.getZ());
        context.waitFor(client -> dev.neptune.client.cubic.CubeSceneRenderer.hasMesh(cube), 2400);
    }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
