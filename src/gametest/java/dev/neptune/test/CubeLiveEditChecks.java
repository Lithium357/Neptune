package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.*;

/** Production edit coordinator against the automatically born world, including real paused/failing durable writes. */
final class CubeLiveEditChecks {
    static void awaitSettled(ClientGameTestContext context, TestSingleplayerContext game) {
        var settled = new AtomicBoolean();
        for (int tick = 0; tick < 6000 && !settled.get(); tick++) {
            game.getServer().runOnServer(server -> {
                var interest = CubeSavedBootstrap.session(server).orElseThrow().interest(); var visual = interest.metrics(); var physics = interest.physicsMetrics();
                settled.set(!interest.editing() && visual.visibleDesiredCubes() == visual.desiredCubes() && visual.pendingLoads() == 0 && visual.pendingTransfers() == 0
                    && physics.pendingLoads() == 0 && physics.pendingTransfers() == 0 && physics.visibleDesiredCubes() == physics.desiredCubes());
            });
            if (!settled.get()) { context.waitTicks(1); }
        }
        require(settled.get(), "Terrain source roles settle before the next directed input");
    }
    static BlockPos verify(ClientGameTestContext context, TestSingleplayerContext game) {
        awaitSettled(context, game);
        var target = new AtomicReference<BlockPos>(); var directory = new AtomicReference<java.nio.file.Path>();
        var operation = new AtomicReference<ServerCubeInterest.Edit>(); var beforeAge = new AtomicInteger();
        game.getServer().runOnServer(server -> {
            var player = server.getPlayerManager().getPlayerList().getFirst();
            target.set(player.getBlockPos().add(2, 1, 0)); directory.set(CubeBootstrapSelection.directory(server.getSavePath(WorldSavePath.ROOT)));
            require(player.getY() > 8000 && server.getOverworld().getBlockState(target.get()).isAir(), "Edit target is air in actual high source");
        });
        var position = target.get(); var cube = CubePosition.fromBlock(position.getX(), position.getY(), position.getZ());
        try (var gate = CubeSkyWriteGate.arm(directory.get(), cube, false)) {
            game.getServer().runOnServer(server -> {
                var interest = CubeSavedBootstrap.session(server).orElseThrow().interest();
                operation.set(interest.edit(cube, changes(position, Blocks.GLOWSTONE.getDefaultState())));
                beforeAge.set(server.getPlayerManager().getPlayerList().getFirst().age);
                boolean refused = false;
                try { interest.edit(cube, changes(position, Blocks.STONE.getDefaultState())); }
                catch (CubeResidency.CapacityException expected) { refused = true; }
                require(refused, "One active edit bounds pending transaction ownership");
            });
            context.waitFor(client -> gate.entered() || operation.get().applied().isDone(), 1200);
            if (!gate.entered()) { operation.get().applied().join(); throw new AssertionError("Edit completed without reaching its actual disk-write gate"); }
            context.waitTicks(4);
            require(!operation.get().committed().isDone() && !operation.get().applied().isDone(), "Physical pause retains unresolved commit/application truth");
            context.runOnClient(client -> require(client.world.getBlockState(position).isAir() && client.player.isOnGround(), "Old client physics/query support stays resident while disk is paused"));
            game.getServer().runOnServer(server -> {
                var interest = CubeSavedBootstrap.session(server).orElseThrow().interest();
                var player = server.getPlayerManager().getPlayerList().getFirst();
                require(player.age > beforeAge.get() && player.isOnGround() && !CubeActorHolds.held(player), "Native actor/server ticks continue without main-thread edit wait");
                require(server.getOverworld().getBlockState(position).isAir() && interest.physicsValue(cube).isPresent(), "Old server support remains queryable during durable mutation");
                require(CubeSavedBootstrap.repository(server).orElseThrow().residencyMetrics().pendingWrites() > 0, "Physical mutation still owns its write claim");
            });
        }
        await(context, operation.get().applied()); operation.get().committed().join();
        assertState(context, game, position, Blocks.GLOWSTONE.getDefaultState());
        operation.set(admit(context, game, cube, position, Blocks.AIR.getDefaultState()));
        await(context, operation.get().applied()); assertState(context, game, position, Blocks.AIR.getDefaultState());
        try (var fault = CubeSkyWriteGate.arm(directory.get(), cube, true)) {
            operation.set(admit(context, game, cube, position, Blocks.STONE.getDefaultState()));
            context.waitFor(client -> fault.entered(), 1200);
        }
        context.waitFor(client -> operation.get().applied().isDone(), 1200);
        require(operation.get().committed().isCompletedExceptionally() && operation.get().applied().isCompletedExceptionally(), "IO failure is distinct from a committed block change");
        try { operation.get().committed().join(); throw new AssertionError("Injected write failure disappeared"); }
        catch (CompletionException expected) { require(expected.getCause() instanceof java.io.IOException, "Actual commit IO reaches caller"); }
        assertState(context, game, position, Blocks.AIR.getDefaultState());
        operation.set(admit(context, game, cube, position, Blocks.GLOWSTONE.getDefaultState()));
        await(context, operation.get().applied()); assertState(context, game, position, Blocks.GLOWSTONE.getDefaultState());
        game.getServer().runOnServer(server -> {
            var interest = CubeSavedBootstrap.session(server).orElseThrow().interest();
            require(interest.completedEdits() == 3 && !interest.editing(), "Three edits applied and failed write did not count as commit");
            require(CubeSavedBootstrap.repository(server).orElseThrow().residencyMetrics().pendingWrites() == 0, "All physical edit writes drain");
            require(server.getOverworld().getChunk(position).getBlockState(position).isAir(), "No alias/native host block receives the high edit");
            NeptuneMod.LOGGER.info("CUBIC DURABLE EDIT PASS: position={} successful=3 injectedFailure=1 old support retained, actor ticks continue, source/server/client/lighting ACK and write drain; physics={} sky={}",
                position, interest.physicsMetrics(), interest.skyMetrics().orElseThrow());
        });
        return position;
    }
    static ServerCubeInterest.Edit admit(ClientGameTestContext context, TestSingleplayerContext game, CubePosition cube,
                                                 BlockPos position, net.minecraft.block.BlockState state) {
        var admitted = new AtomicReference<ServerCubeInterest.Edit>();
        for (int tick = 0; tick < 6000 && admitted.get() == null; tick++) {
            game.getServer().runOnServer(server -> {
                try { admitted.set(CubeSavedBootstrap.session(server).orElseThrow().interest().edit(cube, changes(position, state))); }
                catch (CubeResidency.CapacityException transientPressure) { }
            });
            if (admitted.get() == null) { context.waitTicks(1); }
        }
        require(admitted.get() != null, "Edit eventually admits after following/stream backpressure settles");
        return admitted.get();
    }
    private static List<NativeCubeRepository.BlockEdit> changes(BlockPos pos, net.minecraft.block.BlockState state) {
        return List.of(new NativeCubeRepository.BlockEdit(Math.floorMod(pos.getX(), 16), Math.floorMod(pos.getY(), 16), Math.floorMod(pos.getZ(), 16), state));
    }
    private static void assertState(ClientGameTestContext context, TestSingleplayerContext game, BlockPos pos, net.minecraft.block.BlockState state) {
        context.runOnClient(client -> require(client.world.getBlockState(pos).equals(state), "Client physics view agrees with acknowledged edit"));
        game.getServer().runOnServer(server -> require(server.getOverworld().getBlockState(pos).equals(state), "Server physics view agrees with acknowledged edit"));
    }
    private static void await(ClientGameTestContext context, CompletableFuture<?> future) { context.waitFor(client -> future.isDone(), 2400); future.join(); }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
