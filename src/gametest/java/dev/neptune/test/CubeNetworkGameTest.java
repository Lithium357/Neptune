package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.CubeStreamPayload;
import dev.neptune.network.cubic.ServerCubeStreams;
import dev.neptune.world.cubic.CubePaletteView;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PillarBlock;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettesFactory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Real Fabric transport into a separate client palette scene, not a gameplay height extension. */
public final class CubeNetworkGameTest implements FabricClientGameTest {
    private static final CubePosition HIGH = CubePosition.fromBlock(-17, 9048, -1);
    private static final CubePosition LOW = CubePosition.fromBlock(-17, -10952, -1);
    private static final BlockState[] STATES = {Blocks.STONE.getDefaultState(), Blocks.WATER.getDefaultState(),
        Blocks.OAK_LOG.getDefaultState().with(PillarBlock.AXIS, Direction.Axis.Z), Blocks.SNOW_BLOCK.getDefaultState()};

    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeNetworkSmoke")) { return; }
        context.runOnClient(client -> {
            client.options.getViewDistance().setValue(2);
            client.options.getSimulationDistance().setValue(5);
        });
        var session = new AtomicReference<ServerCubeStreams.Session>();
        var delivery = new AtomicReference<CompletableFuture<Void>>();
        var highSnapshot = new AtomicReference<NativeCubeSnapshot>();
        var lowSnapshot = new AtomicReference<NativeCubeSnapshot>();
        var oldView = new AtomicReference<CubePaletteView>();
        long started = System.nanoTime();
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Independent Cube Network Diagnostic");
            creator.setSeed("1313165396");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow()
                .getValue().equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            var ready = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Actual client negotiated independent cube support");
            game.getServer().runOnServer(server -> {
                var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                var biomes = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME);
                var biomeContainer = palettes.getBiomeContainer();
                for (int y = 0; y < 4; y++) {
                    for (int z = 0; z < 4; z++) {
                        for (int x = 0; x < 4; x++) {
                            biomeContainer.set(x, y, z, biomes.getOrThrow((x + y + z) % 2 == 0 ? BiomeKeys.PLAINS : BiomeKeys.DEEP_OCEAN));
                        }
                    }
                }
                var source = new ChunkSection(palettes.getBlockStateContainer(), biomeContainer);
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) { source.setBlockState(x, y, z, STATES[CubePosition.localIndex(x, y, z) % STATES.length]); }
                    }
                }
                highSnapshot.set(new NativeCubeSnapshot(HIGH, source));
                CubeNetworkCodecChecks.verify(server.getRegistryManager(), highSnapshot.get());
                source.setBlockState(0, 0, 0, Blocks.GOLD_BLOCK.getDefaultState());
                lowSnapshot.set(new NativeCubeSnapshot(LOW, source));
                var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "cube-network-diagnostic-v1");
                var opened = ServerCubeStreams.open(server, server.getPlayerManager().getPlayerList().getFirst(), World.OVERWORLD.getValue(), definition);
                session.set(opened);
                delivery.set(CompletableFuture.allOf(opened.opened(), opened.send(highSnapshot.get(), palettes), opened.send(lowSnapshot.get(), palettes)));
            });
            await(context, delivery.get());
            context.runOnClient(client -> {
                assertSnapshot(highSnapshot.get()); assertSnapshot(lowSnapshot.get());
                require(ClientCubeStreams.state().metrics().residentCubes() == 2, "Only two independent cubes arrived, no intervening column");
                var view = ClientCubeStreams.view().orElseThrow(); oldView.set(view);
                require(view.getBlockState(new BlockPos(-17, 9048, -1)).equals(highSnapshot.get().blockState(15, 8, 15)), "Positive full-int client query");
                require(view.getBlockState(new BlockPos(-17, -10952, -1)).equals(lowSnapshot.get().blockState(15, 8, 15)), "Negative full-int client query");
            });
            game.getServer().runOnServer(server -> {
                var changed = highSnapshot.get().copySection();
                changed.setBlockState(0, 0, 0, Blocks.DIAMOND_BLOCK.getDefaultState());
                highSnapshot.set(new NativeCubeSnapshot(HIGH, changed));
                delivery.set(session.get().send(highSnapshot.get(), PalettesFactory.fromRegistryManager(server.getRegistryManager())));
            });
            await(context, delivery.get());
            context.runOnClient(client -> { assertSnapshot(highSnapshot.get()); assertSnapshot(lowSnapshot.get()); });
            game.getServer().runOnServer(server -> delivery.set(session.get().forget(HIGH)));
            await(context, delivery.get());
            context.runOnClient(client -> {
                require(ClientCubeStreams.state().metrics().residentCubes() == 1, "Forget evicts only the addressed cube");
                missing(oldView.get(), HIGH); assertSnapshot(lowSnapshot.get());
            });
            long retired = session.get().id();
            game.getServer().runOnServer(server -> delivery.set(session.get().end()));
            await(context, delivery.get());
            context.runOnClient(client -> {
                require(!ClientCubeStreams.state().active() && ClientCubeStreams.state().metrics().residentCubes() == 0, "End releases client scene");
                missing(oldView.get(), LOW);
            });
            game.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                var fresh = ServerCubeStreams.open(server, player, World.OVERWORLD.getValue(),
                    CubeWorldDefinition.proposedPrimary(1313165396L, "cube-network-diagnostic-v1"));
                session.set(fresh);
                delivery.set(CompletableFuture.allOf(fresh.opened(), fresh.send(lowSnapshot.get(), PalettesFactory.fromRegistryManager(server.getRegistryManager()))));
            });
            await(context, delivery.get());
            game.getServer().runOnServer(server -> ServerPlayNetworking.send(server.getPlayerManager().getPlayerList().getFirst(),
                new CubeStreamPayload.Forget(retired, 999, LOW)));
            context.waitTicks(10);
            context.runOnClient(client -> {
                require(ClientCubeStreams.state().session() == session.get().id(), "Stale session cannot replace new scene");
                assertSnapshot(lowSnapshot.get()); missing(oldView.get(), LOW);
            });
            game.getServer().runOnServer(server -> {
                var metrics = ServerCubeStreams.metrics();
                require(metrics.outstandingMessages() == 0 && metrics.chargedPendingBytes() == 0, "All acknowledged delivery charges released");
                require(metrics.acknowledgedMessages() == 8 && metrics.sentWireBytes() > 0, "Real Fabric receipts and compressed cube bytes recorded");
                NeptuneMod.LOGGER.info("CUBE NETWORK TRANSPORT PASS: highY=9048 lowY=-10952 exactStates=24576 exactBiomes=384 independentCubes=2 replace/forget/end/restart/stale=pass metrics={}", metrics);
            });
            game.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "cube-network-diagnostic-v1");
                var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                var burst = ServerCubeStreams.open(server, player, World.OVERWORLD.getValue(), definition);
                var accepted = new java.util.ArrayList<CompletableFuture<Void>>();
                accepted.add(burst.opened());
                for (int index = 0; index < 7; index++) { accepted.add(burst.send(lowSnapshot.get(), palettes)); }
                require(accepted.stream().noneMatch(CompletableFuture::isCompletedExceptionally), "Eight messages admitted within inflight budget");
                require(burst.send(lowSnapshot.get(), palettes).isCompletedExceptionally(), "Ninth unacknowledged message rejected within server callback");
                var replacement = ServerCubeStreams.open(server, player, World.OVERWORLD.getValue(), definition);
                require(accepted.stream().allMatch(CompletableFuture::isCompletedExceptionally), "Replacement explicitly fails every abandoned delivery");
                require(ServerCubeStreams.metrics().chargedPendingBytes() <= NeptuneMod.configuration().cubeStreams().maximumPendingBytes(), "Cancelled and running inputs remain within pending accounting");
                session.set(replacement);
                delivery.set(CompletableFuture.allOf(replacement.opened(), replacement.send(lowSnapshot.get(), palettes)));
            });
            await(context, delivery.get());
            context.runOnClient(client -> {
                assertSnapshot(lowSnapshot.get());
                require(ClientCubeStreams.state().metrics().residentCubes() == 1, "Cancelled burst never publishes into replacement scene");
            });
            game.getServer().runOnServer(server -> {
                require(ServerCubeStreams.metrics().chargedPendingBytes() == 0 && ServerCubeStreams.metrics().outstandingMessages() == 0,
                    "Replacement releases all queued/running delivery reservations after receipts");
                NeptuneMod.LOGGER.info("CUBE NETWORK ADMISSION PASS: eight pending accepted, ninth rejected; immediate replacement cancels eight; live stream recovers and reservations drain");
            });
            game.getServer().runOnServer(server -> {
                var oldPlayer = server.getPlayerManager().getPlayerList().getFirst();
                var handler = oldPlayer.networkHandler;
                var replacement = server.getPlayerManager().respawnPlayer(oldPlayer, true, net.minecraft.entity.Entity.RemovalReason.CHANGED_DIMENSION);
                handler.player = replacement;
                handler.syncWithPlayerPosition();
                require(replacement != oldPlayer && replacement.getUuid().equals(oldPlayer.getUuid()) && replacement.networkHandler == handler,
                    "Native respawn creates replacement entity on existing connection");
                require(ServerCubeStreams.ready(replacement), "Ready connection migrates to replacement player");
                delivery.set(session.get().send(highSnapshot.get(), PalettesFactory.fromRegistryManager(server.getRegistryManager())));
            });
            await(context, delivery.get());
            context.runOnClient(client -> {
                assertSnapshot(highSnapshot.get()); assertSnapshot(lowSnapshot.get());
                require(ClientCubeStreams.state().session() == session.get().id(), "Same-world respawn retains the negotiated session");
            });
            game.getServer().runOnServer(server -> {
                var metrics = ServerCubeStreams.metrics();
                require(metrics.readyConnections() == 1 && metrics.outstandingMessages() == 0 && metrics.chargedPendingBytes() == 0,
                    "Respawn leaves one connection and no leaked delivery reservation");
                NeptuneMod.LOGGER.info("CUBE NETWORK RESPAWN PASS: native player replacement, same connection/session, two exact extreme cubes, metrics={}", metrics);
            });
        }
        context.waitTicks(10);
        context.runOnClient(client -> require(!ClientCubeStreams.state().active() && ClientCubeStreams.state().metrics().residentCubes() == 0,
            "Disconnect clears independent client scene"));
        NeptuneMod.LOGGER.info("CUBE NETWORK LIFECYCLE PASS: disconnect cleanup; elapsedMs={}; diagnostic scene only, no gameplay/render height extension", (System.nanoTime() - started) / 1000000);
    }

    private static void await(ClientGameTestContext context, CompletableFuture<Void> future) {
        context.waitFor(client -> future.isDone(), 1200);
        future.join();
    }
    private static void assertSnapshot(NativeCubeSnapshot expected) {
        var actual = ClientCubeStreams.state().get(expected.position()).orElseThrow();
        var before = expected.copySection(); var after = actual.copySection();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) { require(before.getBlockState(x, y, z).equals(after.getBlockState(x, y, z)), "Exact native block state/property over Fabric transport"); }
            }
        }
        for (int y = 0; y < 4; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) { require(before.getBiome(x, y, z).getKey().orElseThrow().equals(after.getBiome(x, y, z).getKey().orElseThrow()), "Exact named biome over Fabric transport"); }
            }
        }
    }
    private static void missing(CubePaletteView view, CubePosition position) {
        try { view.getBlockState(new BlockPos(position.minBlockX(), position.minBlockY(), position.minBlockZ())); }
        catch (CubePaletteView.CubeNotResidentException expected) { require(expected.position().equals(position), "Missing cube identity"); return; }
        throw new AssertionError("Unloaded or retired cube must not be exposed by view");
    }
    private static void require(boolean result, String message) { if (!result) { throw new AssertionError(message); } }
}
