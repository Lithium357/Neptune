package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeInterestController;
import dev.neptune.cubic.CubeInterestWindow;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.ServerCubeStreams;
import dev.neptune.world.cubic.NativeCubeRepository;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import dev.neptune.world.cubic.ServerCubeInterest;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.util.Identifier;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.PalettesFactory;
import net.minecraft.world.World;
import net.minecraft.world.TeleportTarget;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Actual repository/worker/server tick/play-connection/client lifecycle, independent of vanilla columns. */
public final class CubeInterestGameTest implements FabricClientGameTest {
    private static final CubePosition HIGH = CubePosition.fromBlock(-17, 9048, -1);
    private static final CubePosition LOW = CubePosition.fromBlock(-17, -10952, -1);

    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeInterestSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        long started = System.nanoTime();
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-cube-interest-diagnostic-v1");
        var horizontalHigh = CubeInterestWindow.around(definition, HIGH, 1, 0, 32);
        var verticalHigh = CubeInterestWindow.around(definition, HIGH, 0, 1, 32);
        var horizontalLow = CubeInterestWindow.around(definition, LOW, 1, 0, 32);
        var allowed = new HashSet<>(horizontalHigh); allowed.addAll(verticalHigh); allowed.addAll(horizontalLow);
        Map<CubePosition, NativeCubeSnapshot> expected = new ConcurrentHashMap<>();
        var repository = new AtomicReference<NativeCubeRepository>();
        var interest = new AtomicReference<ServerCubeInterest>();
        var repositoryClosed = new AtomicBoolean();
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Independent Cube Interest Diagnostic"); creator.setSeed("1313165396");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow()
                .getValue().equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            var ready = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Actual client negotiated cube support");
            game.getServer().runOnServer(server -> {
                try {
                    var output = Path.of(System.getProperty("neptune.test.project"), "build", "cube-interest-diagnostics");
                    Files.createDirectories(output);
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var limits = new CubeResidency.Limits(8L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 16, 64);
                    var store = new NativeCubeRepository(Files.createTempDirectory(output, "interest-"), definition, 16L * 1048576, limits, palettes, position -> {
                        require(Thread.currentThread().getName().startsWith("neptune-cube-io-"), "Generation stays on bounded repository workers");
                        require(allowed.contains(position), "No intervening or unwanted cube reaches generation");
                        var state = position.y() >= 0 ? Blocks.STONE.getDefaultState() : Blocks.WATER.getDefaultState();
                        var section = new ChunkSection(new PalettedContainer<>(state, palettes.blockStatesStrategy()), palettes.getBiomeContainer());
                        section.setBlockState(0, 0, 0, Blocks.GOLD_BLOCK.getDefaultState());
                        section.setBlockState(15, 15, 15, Blocks.BLUE_ICE.getDefaultState());
                        var snapshot = new NativeCubeSnapshot(position, section); expected.put(position, snapshot); return snapshot;
                    });
                    repository.set(store);
                    var controller = new ServerCubeInterest(server, server.getPlayerManager().getPlayerList().getFirst(), store, palettes,
                        new CubeInterestSettings(1, 0, 32, 2, 2, 32, 4, 8));
                    interest.set(controller); controller.move(HIGH, 1, 0);
                } catch (IOException failure) { throw new AssertionError("Create independent native interest store", failure); }
            });
            settle(context, game, interest.get(), 9); verifyClient(context, horizontalHigh, expected);
            game.getServer().runOnServer(server -> {
                require(repository.get().residencyMetrics().activeLeases() == 9, "Visible cube interest holds exactly nine repository pins");
                interest.get().move(HIGH, 0, 1);
            });
            settle(context, game, interest.get(), 3); verifyClient(context, verticalHigh, expected);
            game.getServer().runOnServer(server -> {
                require(repository.get().residencyMetrics().activeLeases() == 3, "Horizontal-to-vertical range change releases retired pins");
                interest.get().move(LOW, 1, 0);
            });
            settle(context, game, interest.get(), 9); verifyClient(context, horizontalLow, expected);
            game.getServer().runOnServer(server -> {
                require(repository.get().generatedCubes() == 20 && repository.get().storageMetrics().cubeCount() == 20,
                    "Only union of twenty requested horizontal/vertical extreme cubes is generated");
                var previous = new HashSet<>(horizontalHigh); previous.addAll(verticalHigh);
                for (var position : previous) { require(repository.get().evict(position), "Retired extreme cube has no leaked lease and can evict"); }
                interest.get().move(HIGH, 1, 0);
            });
            settle(context, game, interest.get(), 9); verifyClient(context, horizontalHigh, expected);
            game.getServer().runOnServer(server -> {
                require(repository.get().diskLoads() == 9 && repository.get().generatedCubes() == 20, "Revisit reloads nine existing records without regeneration");
                NeptuneMod.LOGGER.info("CUBE INTEREST MOVEMENT PASS: H1/V0=9 H0/V1=3 highY=9048 lowY=-10952 records=20 diskReloads=9 exactStates=122880 exactNamedBiomes=1920 interest={} residency={}",
                    interest.get().metrics(), repository.get().residencyMetrics());
            });
            var replaced = interest.get();
            game.getServer().runOnServer(server -> {
                var next = new ServerCubeInterest(server, server.getPlayerManager().getPlayerList().getFirst(), repository.get(),
                    PalettesFactory.fromRegistryManager(server.getRegistryManager()), new CubeInterestSettings(0, 0, 32, 2, 2, 32, 4, 8));
                interest.set(next); next.move(HIGH, 0, 0);
            });
            settle(context, game, interest.get(), 1); verifyClient(context, List.of(HIGH), expected);
            require(replaced.closed().isCompletedExceptionally(), "Replaced interest terminates explicitly without disconnecting new session");
            var travelling = interest.get();
            game.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                require(player.teleportTo(new TeleportTarget(server.getWorld(World.NETHER), new Vec3d(0, 129, 0), Vec3d.ZERO,
                    player.getYaw(), player.getPitch(), TeleportTarget.NO_OP)) != null, "Native Nether travel succeeds");
            });
            context.waitFor(client -> client.world != null && client.world.getRegistryKey().equals(World.NETHER), 2400);
            context.waitFor(client -> travelling.closed().isDone(), 1200);
            context.runOnClient(client -> require(client.getNetworkHandler() != null && client.player != null
                && !ClientCubeStreams.state().active() && ClientCubeStreams.state().metrics().residentCubes() == 0,
                "Vanilla dimension travel keeps client connected and clears Overworld cube scene"));
            game.getServer().runOnServer(server -> {
                require(ServerCubeStreams.metrics().readyConnections() == 0 && repository.get().residencyMetrics().activeLeases() == 0,
                    "Leaving Overworld drops old readiness and cube pins");
                var player = server.getPlayerManager().getPlayerList().getFirst();
                require(player.teleportTo(new TeleportTarget(server.getOverworld(), new Vec3d(0, 48, 0), Vec3d.ZERO,
                    player.getYaw(), player.getPitch(), TeleportTarget.NO_OP)) != null, "Native return to Overworld succeeds");
            });
            context.waitFor(client -> client.world != null && client.world.getRegistryKey().equals(World.OVERWORLD), 2400);
            ready.set(false);
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Return renegotiates Overworld cube support");
            game.getServer().runOnServer(server -> {
                var next = new ServerCubeInterest(server, server.getPlayerManager().getPlayerList().getFirst(), repository.get(),
                    PalettesFactory.fromRegistryManager(server.getRegistryManager()), new CubeInterestSettings(0, 0, 32, 2, 2, 32, 4, 8));
                interest.set(next); next.move(HIGH, 0, 0);
            });
            settle(context, game, interest.get(), 1); verifyClient(context, List.of(HIGH), expected);
            game.getServer().runOnServer(server -> {
                NeptuneMod.LOGGER.info("CUBE INTEREST WORLD LIFECYCLE PASS: live replacement, vanilla Nether/Overworld travel, readiness reset/renegotiation, no disconnect; stream={}", ServerCubeStreams.metrics());
                interest.get().closeGracefully();
            });
            context.waitFor(client -> interest.get().closed().isDone(), 1200);
            interest.get().closed().join();
            context.runOnClient(client -> require(!ClientCubeStreams.state().active() && ClientCubeStreams.state().metrics().residentCubes() == 0,
                "Graceful interest close forgets all cubes and receives End acknowledgment"));
            game.getServer().runOnServer(server -> {
                var metrics = repository.get().residencyMetrics();
                require(metrics.activeLeases() == 0 && metrics.pendingRequests() == 0 && metrics.pendingLoads() == 0, "Graceful close releases all repository claims");
                require(ServerCubeStreams.metrics().outstandingMessages() == 0 && ServerCubeStreams.metrics().chargedPendingBytes() == 0, "All stream charges drained");
                NeptuneMod.LOGGER.info("CUBE INTEREST DRAIN PASS: interest={} stream={} storage={}", interest.get().metrics(), ServerCubeStreams.metrics(), repository.get().storageMetrics());
                try { repository.get().close(); repositoryClosed.set(true); } catch (IOException failure) { throw new AssertionError("Close independent interest repository", failure); }
            });
        } finally {
            // If an assertion fails, the server stopping hook first aborts interest; repository workers must still drain.
            if (repository.get() != null && !repositoryClosed.get()) {
                try { repository.get().close(); } catch (IOException failure) { throw new AssertionError("Final independent repository cleanup", failure); }
            }
        }
        context.waitTicks(10);
        NeptuneMod.LOGGER.info("CUBE INTEREST LIFECYCLE PASS: elapsedMs={}; normal-world height/rendering/simulation unchanged", (System.nanoTime() - started) / 1000000);
    }
    private static void settle(ClientGameTestContext context, TestSingleplayerContext game, ServerCubeInterest interest, int cubes) {
        var settled = new AtomicBoolean();
        for (int tick = 0; tick < 1200 && !settled.get(); tick++) {
            game.getServer().runOnServer(server -> {
                var metrics = interest.metrics();
                require(metrics.status() == CubeInterestController.Status.RUNNING, "Interest controller remains live: " + metrics);
                settled.set(metrics.desiredCubes() == cubes && metrics.visibleDesiredCubes() == cubes && metrics.trackedCubes() == cubes && metrics.clientCubes() == cubes
                    && metrics.pendingLoads() == 0 && metrics.pendingTransfers() == 0 && metrics.queuedCompletions() == 0);
            });
            if (!settled.get()) { context.waitTicks(1); }
        }
        require(settled.get(), "Independent native interest reaches its requested steady window");
    }
    private static void verifyClient(ClientGameTestContext context, List<CubePosition> positions, Map<CubePosition, NativeCubeSnapshot> expected) {
        context.runOnClient(client -> {
            require(ClientCubeStreams.state().metrics().residentCubes() == positions.size(), "Only desired cube window remains on actual client");
            for (var position : positions) {
                var wanted = expected.get(position).copySection();
                var actual = ClientCubeStreams.state().get(position).orElseThrow().copySection();
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) { require(wanted.getBlockState(x, y, z).equals(actual.getBlockState(x, y, z)), "Exact requested native cube block/property"); }
                    }
                }
                for (int y = 0; y < 4; y++) {
                    for (int z = 0; z < 4; z++) {
                        for (int x = 0; x < 4; x++) { require(wanted.getBiome(x, y, z).getKey().orElseThrow().equals(actual.getBiome(x, y, z).getKey().orElseThrow()), "Exact requested named biome"); }
                    }
                }
            }
        });
    }
    private static void require(boolean result, String message) { if (!result) { throw new AssertionError(message); } }
}
