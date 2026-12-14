package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeActorTransition;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeRoleBudgets;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.CubeStreamPayload;
import dev.neptune.network.cubic.ServerCubeStreams;
import dev.neptune.world.cubic.CubeActorHolds;
import dev.neptune.world.cubic.CubeWorldAuthority;
import dev.neptune.world.cubic.CubeWorldSession;
import dev.neptune.world.cubic.NativeCubeRepository;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldProperties;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Actual death, PERFORM_RESPAWN packet, replacement actor and native forced-point resolution. */
public final class CubeRespawnGameTest implements FabricClientGameTest {
    private record Gate(CubePosition position, CountDownLatch entered, CountDownLatch release) { }
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeRespawnSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        var repository = new AtomicReference<NativeCubeRepository>(); var scene = new AtomicReference<CubeWorldSession>();
        var result = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>(); var gate = new AtomicReference<Gate>();
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Native Cubic Death and Respawn Diagnostic"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.SURVIVAL);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            var ready = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Respawn fixture negotiates protocol4");
            game.getServer().runOnServer(server -> {
                try {
                    var directory = Path.of(System.getProperty("neptune.test.project"), "build", "cube-respawn-diagnostics"); Files.createDirectories(directory);
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biome = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS);
                    var store = new NativeCubeRepository(Files.createTempDirectory(directory, "respawn-"), CubeWorldDefinition.proposedPrimary(1313165396L, "native-respawn-v1"),
                        32L * 1048576, new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), palettes, position -> {
                            var current = gate.get();
                            if (current != null && current.position().equals(position)) {
                                current.entered().countDown();
                                if (!current.release().await(20, TimeUnit.SECONDS)) { throw new IllegalStateException("Respawn fixture worker was not released"); }
                            }
                            var biomes = palettes.getBiomeContainer();
                            for (int y = 0; y < 4; y++) { for (int z = 0; z < 4; z++) { for (int x = 0; x < 4; x++) { biomes.set(x, y, z, biome); } } }
                            var section = new ChunkSection(palettes.getBlockStateContainer(), biomes);
                            int floor = (position.y() > 0 ? 9048 : -10952) - 1;
                            if (floor >= position.minBlockY() && floor <= position.minBlockY() + 15) {
                                for (int z = 0; z < 16; z++) { for (int x = 0; x < 16; x++) { section.setBlockState(x, floor - position.minBlockY(), z, Blocks.STONE.getDefaultState()); } }
                            }
                            return new NativeCubeSnapshot(position, section);
                        });
                    repository.set(store);
                } catch (IOException failure) { throw new AssertionError(failure); }
            });
            int scenario = 0;
            for (int y : new int[] {9048, 9048, -10952}) {
                int destinationX = 104 + 96 * scenario++;
                boolean immediate = scene.get() == null;
                if (!immediate) {
                    game.getServer().runOnServer(server -> result.set(scene.get().teleport(new CubeWorldSession.Target(8.5, y, 8.5, 0, 0))));
                    await(context, result.get()); settle(context, game, scene.get());
                }
                context.waitTicks(80);
                var oldPlayer = new AtomicReference<ServerPlayerEntity>();
                var oldClient = new AtomicReference<net.minecraft.client.network.ClientPlayerEntity>();
                var identity = new long[2];
                context.runOnClient(client -> oldClient.set(client.player));
                var blocked = new Gate(CubePosition.fromBlock(destinationX, y, 8), new CountDownLatch(1), new CountDownLatch(1)); gate.set(blocked);
                var superseded = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
                game.getServer().runOnServer(server -> {
                    var player = server.getPlayerManager().getPlayerList().getFirst(); oldPlayer.set(player);
                    if (immediate) {
                        var profile = new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16);
                        scene.set(new CubeWorldSession(server, player, repository.get(), PalettesFactory.fromRegistryManager(server.getRegistryManager()),
                            profile, profile, new CubeRoleBudgets(256, 16L * 1048576, 256, 16L * 1048576), 30L * 1000000000));
                    }
                    player.setSpawnPoint(new ServerPlayerEntity.Respawn(WorldProperties.SpawnPoint.create(World.OVERWORLD, new BlockPos(destinationX, y, 8), 0, 0), true), false);
                    var target = player.getRespawnTarget(true, net.minecraft.world.TeleportTarget.NO_OP);
                    require(Math.abs(target.position().y - (y + 0.1)) < 0.000001 && Math.abs(target.position().x - destinationX - 0.5) < 0.01, "Native forced-point resolver retains its0.1-block landing clearance at the actual extreme destination: " + target.position());
                    require(player.damage(player.getEntityWorld(), player.getDamageSources().genericKill(), Float.MAX_VALUE) && !player.isAlive(), "Actual native survival death");
                    if (immediate) { superseded.set(scene.get().teleport(new CubeWorldSession.Target(8.5, y, 8.5, 0, 0))); }
                    identity[0] = scene.get().interest().sessionId(); identity[1] = scene.get().transitionToken();
                    if (immediate) {
                        var request = new net.minecraft.network.packet.c2s.play.ClientStatusC2SPacket(net.minecraft.network.packet.c2s.play.ClientStatusC2SPacket.Mode.PERFORM_RESPAWN);
                        player.networkHandler.onClientStatus(request); player.networkHandler.onClientStatus(request);
                        require(server.getPlayerManager().getPlayerList().getFirst() == player && scene.get().deferredRespawnRequests() == 1,
                            "Immediate native request defers before actor replacement until Begin application ACK");
                        boolean closeRejected = false;
                        try { scene.get().close(); } catch (IllegalStateException expected) { closeRejected = expected.getMessage().contains("admitted native respawn"); }
                        require(closeRejected, "Closing cannot discard or replay an admitted native respawn out of order");
                        NeptuneMod.LOGGER.info("CUBE RESPAWN PRE-BEGIN ADMISSION PASS: native PERFORM_RESPAWN request deferred atomically before replacement");
                    }
                });
                if (!immediate) {
                    context.waitFor(client -> client.player.getHealth() <= 0, 1200);
                    context.runOnClient(client -> client.player.requestRespawn());
                }
                context.waitFor(client -> blocked.entered().getCount() == 0 && client.player != oldClient.get() && CubeActorHolds.held(client.player), 1200);
                var age = new int[1]; var ticks = new int[1];
                game.getServer().runOnServer(server -> {
                    var player = server.getPlayerManager().getPlayerList().getFirst(); age[0] = player.age; ticks[0] = server.getTicks();
                    require(player != oldPlayer.get() && player.getUuid().equals(oldPlayer.get().getUuid()) && player.networkHandler == oldPlayer.get().networkHandler
                        && player.networkHandler.player == player && player.age == 0 && CubeActorHolds.held(player), "Replacement identity, native caller synchronization and pre-first-tick server hold");
                    result.set(scene.get().respawnCompletion());
                    if (immediate) { require(superseded.get().isCompletedExceptionally(), "Replacement explicitly cancels the unfinished original preparation"); }
                });
                context.runOnClient(client -> {
                    require(client.player.age == 0 && !client.player.getAbilities().invulnerable && !client.player.noClip, "Replacement local actor is held at age0 with ordinary survival abilities");
                    long discarded = ClientCubeActorControl.discardedControls();
                    ClientCubeActorControl.apply(client, new CubeStreamPayload.ActorControl(identity[0], 999, client.player.getUuid(), identity[1],
                        CubeStreamPayload.ActorControl.Action.RELEASE, 8.5, y, 8.5));
                    require(CubeActorHolds.held(client.player) && ClientCubeActorControl.discardedControls() == discarded + 1, "Superseded old-player RELEASE cannot free the replacement");
                });
                context.waitTicks(20);
                game.getServer().runOnServer(server -> {
                    var player = server.getPlayerManager().getPlayerList().getFirst();
                    require(player.age == age[0] && server.getTicks() >= ticks[0] + 10 && !result.get().isDone() && scene.get().holdMetrics().worldTicks() >= 20,
                        "Missing new support holds replacement simulation while normal server ticks progress");
                    require(scene.get().interest().sessionId() == identity[0], "Same-world respawn retains acknowledged stream and shared source ownership");
                    NeptuneMod.LOGGER.info("CUBE RESPAWN DELAYED HOLD PASS: Y={}, oldActorAge={}, replacementAge={}, serverTickDelta={}, holds={}",
                        y, oldPlayer.get().age, player.age, server.getTicks() - ticks[0], scene.get().holdMetrics());
                });
                context.runOnClient(client -> require(client.player.age == 0 && CubeActorHolds.held(client.player) && ClientCubeActorControl.holdMetrics().clientTicks() >= 20,
                    "Replacement local hold survives delayed support and stale controls"));
                blocked.release().countDown(); await(context, result.get());
                context.waitFor(client -> client.player.isAlive() && client.player.isOnGround() && Math.abs(client.player.getX() - destinationX - 0.5) < 0.01 && Math.abs(client.player.getY() - y) < 0.01, 1200);
                var grounded = new AtomicBoolean();
                for (int tick = 0; tick < 1200 && !grounded.get(); tick++) {
                    game.getServer().runOnServer(server -> {
                        var player = server.getPlayerManager().getPlayerList().getFirst();
                        grounded.set(player.isOnGround() && Math.abs(player.getY() - y) < 0.01);
                    });
                    if (!grounded.get()) { context.waitTicks(1); }
                }
                require(grounded.get(), "Server receives the actual grounded replacement state after native loading and movement packets");
                game.getServer().runOnServer(server -> {
                    var player = server.getPlayerManager().getPlayerList().getFirst();
                    require(player.isAlive() && !CubeActorHolds.held(player) && scene.get().phase() == CubeActorTransition.Phase.LIVE
                        && Math.abs(player.getY() - y) < 0.01, "Native replacement resumes survival after application and teleport fences");
                    NeptuneMod.LOGGER.info("CUBE RESPAWN NATIVE PASS: Y={}, native replacement/caller assignment, delayed destination and stale-release guard; session={}", y, identity[0]);
                });
                settle(context, game, scene.get());
                game.getServer().runOnServer(server -> NeptuneMod.LOGGER.info("CUBE RESPAWN SETTLED OWNERSHIP: Y={}, repository={}, physics={}, visual={}, transport={}",
                    y, repository.get().residencyMetrics(), scene.get().interest().physicsMetrics(), scene.get().interest().metrics(), ServerCubeStreams.metrics()));
                context.runOnClient(client -> {
                    require(ClientCubeStreams.state().metrics().residentCubes() == 250, "Replacement has both independent125-cube client roles after settlement");
                    NeptuneMod.LOGGER.info("CUBE RESPAWN CLIENT OWNERSHIP: Y={}, palettes={}, discardedPriorControls={}", y, ClientCubeStreams.state().metrics(), ClientCubeActorControl.discardedControls());
                });
            }
            context.waitTicks(80);
            var beforeNative = new AtomicReference<ServerPlayerEntity>();
            game.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst(); beforeNative.set(player);
                var nether = server.getWorld(World.NETHER); var point = new BlockPos(8, 80, 8);
                nether.setBlockState(point.down(), Blocks.STONE.getDefaultState()); nether.setBlockState(point, Blocks.AIR.getDefaultState()); nether.setBlockState(point.up(), Blocks.AIR.getDefaultState());
                player.setSpawnPoint(new ServerPlayerEntity.Respawn(WorldProperties.SpawnPoint.create(World.NETHER, point, 0, 0), true), false);
                require(player.damage(player.getEntityWorld(), player.getDamageSources().genericKill(), Float.MAX_VALUE), "Native-dimension departure death");
            });
            context.waitFor(client -> client.player.getHealth() <= 0, 1200); context.runOnClient(client -> client.player.requestRespawn());
            context.waitFor(client -> client.world.getRegistryKey().equals(World.NETHER) && client.player.isAlive(), 2400);
            context.waitTicks(20);
            context.runOnClient(client -> require(!CubeActorHolds.held(client.player) && CubeWorldAuthority.of(client.world) == null && !ClientCubeStreams.state().active(), "Native Nether replacement has no cubic authority/hold"));
            game.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                require(player != beforeNative.get() && player.getEntityWorld().getRegistryKey().equals(World.NETHER) && player.isAlive()
                    && !CubeActorHolds.held(player) && player.networkHandler.isConnectionOpen(), "Expected native-dimension respawn does not disconnect or freeze its replacement");
                require(scene.get().closed().isCompletedExceptionally() && repository.get().residencyMetrics().activeLeases() == 0, "Old cube scene terminates and releases leases for native destination");
                NeptuneMod.LOGGER.info("CUBE RESPAWN NETHER PASS: actual forced native destination, normal live replacement and expected cubic teardown without disconnect");
            });
        } finally {
            var current = gate.get(); if (current != null) { current.release().countDown(); }
            if (repository.get() != null) { try { repository.get().close(); } catch (IOException failure) { throw new AssertionError(failure); } }
        }
        require(repository.get().residencyMetrics().pendingLoads() == 0 && repository.get().residencyMetrics().activeLeases() == 0
            && repository.get().residencyMetrics().reservedResidentBytes() == 0, "Final physical claims drain");
        NeptuneMod.LOGGER.info("CUBE RESPAWN LIFECYCLE PASS: actual death/request/replacement at both extremes, preserved same-world source, delayed support and native Nether exit");
    }
    private static void await(ClientGameTestContext context, CompletableFuture<?> future) { context.waitFor(client -> future.isDone(), 2400); future.join(); }
    private static void settle(ClientGameTestContext context, TestSingleplayerContext game, CubeWorldSession scene) {
        var settled = new AtomicBoolean();
        for (int tick = 0; tick < 2400 && !settled.get(); tick++) {
            game.getServer().runOnServer(server -> settled.set(scene.interest().metrics().visibleDesiredCubes() == 125 && scene.interest().physicsMetrics().visibleDesiredCubes() == 125
                && scene.interest().metrics().pendingTransfers() == 0 && scene.interest().physicsMetrics().pendingTransfers() == 0));
            if (!settled.get()) { context.waitTicks(1); }
        }
        require(settled.get(), "Both role windows settle after replacement");
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
