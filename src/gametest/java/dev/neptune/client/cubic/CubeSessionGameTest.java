package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeActorTransition;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeRole;
import dev.neptune.cubic.CubeRoleBudgets;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.ServerCubeStreams;
import dev.neptune.world.cubic.CubeActorHolds;
import dev.neptune.world.cubic.CubeWorldAuthority;
import dev.neptune.world.cubic.CubeWorldSession;
import dev.neptune.world.cubic.NativeCubeRepository;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class CubeSessionGameTest implements FabricClientGameTest {
    private static final CubePosition HIGH = CubePosition.fromBlock(0, 9048, 0), LOW = CubePosition.fromBlock(0, -10952, 0);
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeSessionSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        var repository = new AtomicReference<NativeCubeRepository>(); var coordinator = new AtomicReference<CubeWorldSession>();
        var arrival = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>(); var closed = new AtomicBoolean();
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var lowEntered = new CountDownLatch(1); var lowRelease = new CountDownLatch(1);
        var unused = new AtomicReference<CubeWorldSession>();
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Actor Session Readiness Diagnostic"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.SURVIVAL);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            var ready = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Negotiated actor-control transport");
            game.getServer().runOnServer(server -> {
                try {
                    var directory = Path.of(System.getProperty("neptune.test.project"), "build", "cube-session-diagnostics"); Files.createDirectories(directory);
                    var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "cube-runtime-session-v1");
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biome = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS);
                    var store = new NativeCubeRepository(Files.createTempDirectory(directory, "session-"), definition, 32L * 1048576,
                        new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), palettes, position -> {
                            if (position.equals(HIGH)) {
                                entered.countDown();
                                if (!release.await(20, TimeUnit.SECONDS)) { throw new IllegalStateException("Controlled cube load release timed out"); }
                            }
                            if (position.equals(LOW)) {
                                lowEntered.countDown();
                                if (!lowRelease.await(20, TimeUnit.SECONDS)) { throw new IllegalStateException("Controlled low cube release timed out"); }
                            }
                            return CubePhysicsGameTest.fixture(position, position.y() > 0 ? HIGH : LOW, palettes, biome);
                        });
                    repository.set(store);
                    var profile = new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16);
                    var rejected = new CubeWorldSession(server, server.getPlayerManager().getPlayerList().getFirst(), store, palettes,
                        profile, profile, new CubeRoleBudgets(256, 16L * 1048576, 1, 16L * 1048576), 30L * 1000000000);
                    unused.set(rejected);
                    boolean refused = false;
                    try { rejected.teleport(new CubeWorldSession.Target(8.5, 9048, 8.5, 0, 0)); }
                    catch (IllegalArgumentException expected) { refused = true; }
                    require(refused && rejected.phase() == null && !CubeActorHolds.held(server.getPlayerManager().getPlayerList().getFirst())
                        && rejected.interest().physicsMetrics().desiredCubes() == 0 && store.generatedCubes() == 0,
                        "Role admission rejects before installing actor hold or mutating demand");
                    rejected.close();
                } catch (IOException failure) { throw new AssertionError(failure); }
            });
            context.waitFor(client -> unused.get().closed().isDone(), 1200); unused.get().closed().join();
            game.getServer().runOnServer(server -> {
                var profile = new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16);
                var session = new CubeWorldSession(server, server.getPlayerManager().getPlayerList().getFirst(), repository.get(),
                    PalettesFactory.fromRegistryManager(server.getRegistryManager()), profile, profile,
                    new CubeRoleBudgets(256, 16L * 1048576, 256, 16L * 1048576), 30L * 1000000000);
                coordinator.set(session); arrival.set(session.teleport(new CubeWorldSession.Target(8.5, 9048, 8.5, 0, 0)));
                NeptuneMod.LOGGER.info("CUBE ACTOR ADMISSION PASS: insufficient reserved role count rejects atomically; unused scene drains and valid session starts");
            });
            context.waitFor(client -> entered.getCount() == 0 && CubeActorHolds.held(client.player), 1200);
            var holdAcknowledged = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !holdAcknowledged.get(); tick++) {
                game.getServer().runOnServer(server -> holdAcknowledged.set(coordinator.get().phase() == CubeActorTransition.Phase.LOADING));
                if (!holdAcknowledged.get()) { context.waitTicks(1); }
            }
            require(holdAcknowledged.get(), "Server receives the client HOLD application receipt");
            var serverAge = new int[1]; var serverTicks = new int[1]; var clientAge = new int[1];
            game.getServer().runOnServer(server -> {
                serverAge[0] = server.getPlayerManager().getPlayerList().getFirst().age; serverTicks[0] = server.getTicks();
                require(coordinator.get().phase() == CubeActorTransition.Phase.LOADING, "HOLD receipt precedes physics readiness");
            });
            context.runOnClient(client -> clientAge[0] = client.player.age);
            context.waitTicks(20);
            game.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst(); var metrics = coordinator.get().holdMetrics();
                require(player.age == serverAge[0] && server.getTicks() > serverTicks[0] + 5,
                    "Only actor simulation pauses while server/network continue: age " + serverAge[0] + " -> " + player.age + ", serverTicksDelta=" + (server.getTicks() - serverTicks[0]) + ", holds=" + metrics);
                require(metrics.worldTicks() > 0 && metrics.playerTicks() > 0, "Both native server actor tick paths are held");
                require(!player.noClip && !player.getAbilities().invulnerable && !player.getAbilities().flying && player.isAlive(), "No ability/game-mode substitute for readiness");
                require(!arrival.get().isDone(), "Blocked central physics cube cannot release the actor");
                NeptuneMod.LOGGER.info("CUBE ACTOR HOLD SERVER PASS: serverTicks advanced={}, actorAge={}, skipped={}", server.getTicks() - serverTicks[0], player.age, metrics);
            });
            context.runOnClient(client -> {
                require(client.player.age == clientAge[0] && CubeActorHolds.held(client.player), "Local player tick stays held");
                require(ClientCubeStreams.state().metrics(CubeRole.PHYSICS).residentCubes() > 0, "Physics delivery/receipts progress during local actor hold");
                require(ClientCubeActorControl.holdMetrics().clientTicks() > 0 && !client.player.getAbilities().invulnerable, "Client hold is actual simulation gating");
                NeptuneMod.LOGGER.info("CUBE ACTOR HOLD CLIENT PASS: receivedPhysics={}, skipped={}", ClientCubeStreams.state().metrics(CubeRole.PHYSICS), ClientCubeActorControl.holdMetrics());
            });
            release.countDown();
            context.waitFor(client -> arrival.get().isDone(), 2400); arrival.get().join();
            context.waitFor(client -> client.player.isOnGround() && Math.abs(client.player.getY() - 9048) < 0.01, 1200);
            context.runOnClient(client -> require(!CubeActorHolds.held(client.player) && CubeWorldAuthority.of(client.world) != null, "Bound client releases only at prepared target"));
            var standing = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !standing.get(); tick++) {
                game.getServer().runOnServer(server -> {
                    var player = server.getPlayerManager().getPlayerList().getFirst();
                    standing.set(player.isOnGround() && Math.abs(player.getY() - 9048) < 0.01);
                });
                if (!standing.get()) { context.waitTicks(1); }
            }
            require(standing.get(), "Server receives native ground state after release");
            game.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                require(coordinator.get().phase() == CubeActorTransition.Phase.LIVE && !CubeActorHolds.held(player) && player.isOnGround(), "Server release follows all fences");
                arrival.set(coordinator.get().teleport(new CubeWorldSession.Target(8.5, -10952, 8.5, 0, 0)));
            });
            context.waitFor(client -> lowEntered.getCount() == 0 && CubeActorHolds.held(client.player), 1200);
            var token = new long[2];
            game.getServer().runOnServer(server -> { token[0] = coordinator.get().interest().sessionId(); token[1] = coordinator.get().transitionToken(); });
            context.runOnClient(client -> {
                boolean rejected = false;
                try {
                    ClientCubeActorControl.apply(client, new dev.neptune.network.cubic.CubeStreamPayload.ActorControl(token[0], 999, client.player.getUuid(), token[1],
                        dev.neptune.network.cubic.CubeStreamPayload.ActorControl.Action.RELEASE, 8.5, -10952, 8.5));
                } catch (IllegalStateException expected) { rejected = expected.getMessage().contains("HELD"); }
                require(rejected && CubeActorHolds.held(client.player), "Existing ready authority cannot bypass the new BIND fence");
                NeptuneMod.LOGGER.info("CUBE ACTOR CLIENT STAGE PASS: HOLD->RELEASE semantic violation rejects before side effects despite an existing ready authority");
            });
            lowRelease.countDown();
            context.waitFor(client -> arrival.get().isDone(), 2400); arrival.get().join();
            context.waitFor(client -> client.player.isOnGround() && Math.abs(client.player.getY() + 10952) < 0.01, 1200);
            context.waitTicks(10);
            game.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                require(player.isAlive() && player.isOnGround() && Math.abs(player.getY() + 10952) < 0.01, "Prepared20,000-block handoff retains normal survival support");
                coordinator.get().interest().followPlayer(false);
                player.networkHandler.requestTeleport(0.5, 48, 0.5, 0, 0);
                NeptuneMod.LOGGER.info("CUBE ACTOR COORDINATOR HIGH/LOW PASS: actual HOLD/data/BIND/native teleport/RELEASE fences; lastHold={}", coordinator.get().holdMetrics());
            });
            context.waitFor(client -> client.player.getY() > 40 && client.player.getY() < 80, 1200);
            game.getServer().runOnServer(server -> coordinator.get().close());
            context.waitFor(client -> coordinator.get().closed().isDone(), 2400); coordinator.get().closed().join();
            context.runOnClient(client -> require(CubeWorldAuthority.of(client.world) == null && !CubeActorHolds.held(client.player)
                && !ClientCubeStreams.state().active(), "Explicit detach and End release client authority/hold/data"));
            game.getServer().runOnServer(server -> {
                require(repository.get().residencyMetrics().activeLeases() == 0 && ServerCubeStreams.metrics().chargedPendingBytes() == 0, "Coordinator drains every terrain/transport claim");
                try { repository.get().close(); closed.set(true); } catch (IOException failure) { throw new AssertionError(failure); }
            });
        } finally {
            release.countDown(); lowRelease.countDown();
            if (repository.get() != null && !closed.get()) { try { repository.get().close(); } catch (IOException failure) { throw new AssertionError(failure); } }
        }
        NeptuneMod.LOGGER.info("CUBE ACTOR SESSION LIFECYCLE PASS: controlled delayed load, actual paired simulation holds, high/low prepared teleport and explicit detach; pre-join saved bootstrap remains unverified");
        if (Boolean.getBoolean("neptune.test.cubeSessionFailureSmoke")) { timeoutCleanup(context); }
    }

    private static void timeoutCleanup(ClientGameTestContext context) {
        require(Boolean.getBoolean("fabric.client.gametest.disableNetworkSynchronizer"), "Server-initiated disconnect fixture requires asynchronous network delivery");
        var repository = new AtomicReference<NativeCubeRepository>();
        var arrival = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        var actor = new AtomicReference<net.minecraft.server.network.ServerPlayerEntity>();
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var stopped = new AtomicBoolean();
        var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Actor Timeout Diagnostic"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.SURVIVAL);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create();
        try {
            var ready = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Timeout fixture capability negotiated");
            game.getServer().runOnServer(server -> {
                try {
                    var directory = Path.of(System.getProperty("neptune.test.project"), "build", "cube-session-diagnostics");
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biome = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS);
                    var store = new NativeCubeRepository(Files.createTempDirectory(directory, "timeout-"),
                        CubeWorldDefinition.proposedPrimary(1313165396L, "cube-runtime-timeout-v1"), 32L * 1048576,
                        new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), palettes, position -> {
                            if (position.equals(HIGH)) {
                                entered.countDown();
                                if (!release.await(20, TimeUnit.SECONDS)) { throw new IllegalStateException("Timeout fixture worker release expired"); }
                            }
                            return CubePhysicsGameTest.fixture(position, HIGH, palettes, biome);
                        });
                    repository.set(store);
                    var profile = new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16);
                    var player = server.getPlayerManager().getPlayerList().getFirst(); actor.set(player);
                    net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(stoppedServer -> {
                        if (stoppedServer == server) { stopped.set(true); }
                    });
                    var session = new CubeWorldSession(server, player, store, palettes, profile, profile,
                        new CubeRoleBudgets(256, 16L * 1048576, 256, 16L * 1048576), 3L * 1000000000);
                    arrival.set(session.teleport(new CubeWorldSession.Target(8.5, 9048, 8.5, 0, 0)));
                } catch (IOException failure) { throw new AssertionError(failure); }
            });
            context.waitFor(client -> entered.getCount() == 0 && CubeActorHolds.held(client.player), 1200);
            context.waitFor(client -> arrival.get().isDone(), 1200);
            boolean timedOut = false;
            try { arrival.get().join(); }
            catch (java.util.concurrent.CompletionException failure) { timedOut = failure.getCause().getMessage().contains("timed out"); }
            require(timedOut, "Missing required physics times out instead of releasing simulation");
            require(repository.get().residencyMetrics().pendingLoads() > 0 && repository.get().residencyMetrics().reservedResidentBytes() > 0,
                "Timed-out actor retains accepted worker claims until physical load completes");
            context.waitFor(client -> client.world == null && stopped.get(), 1200);
            context.waitTicks(10);
            context.runOnClient(client -> require(!ClientCubeStreams.state().active() && ClientCubeStreams.state().metrics().residentCubes() == 0
                && !CubeActorHolds.held(actor.get()), "Disconnect clears client scene and server actor hold"));
        } finally {
            release.countDown();
            var stillOpen = new AtomicBoolean();
            context.runOnClient(client -> stillOpen.set(client.world != null));
            if (stillOpen.get()) { game.close(); }
            else { context.waitFor(client -> stopped.get(), 1200); context.setScreen(net.minecraft.client.gui.screen.TitleScreen::new); }
            if (repository.get() != null) {
                try { repository.get().close(); } catch (IOException failure) { throw new AssertionError(failure); }
            }
        }
        var metrics = repository.get().residencyMetrics();
        require(metrics.activeLeases() == 0 && metrics.pendingLoads() == 0 && metrics.pendingRequests() == 0 && metrics.reservedResidentBytes() == 0,
            "Timed-out session drains physical claims after worker completion");
        NeptuneMod.LOGGER.info("CUBE ACTOR TIMEOUT CLEANUP PASS: missing support never releases actor; actual disconnect and stopped-world cleanup; delayed worker claims drain={}", metrics);
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
