package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeActorTransition;
import dev.neptune.cubic.CubeBootstrapSelection;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeRoleBudgets;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.ServerCubeStreams;
import dev.neptune.test.CubeBootstrapReadGate;
import dev.neptune.world.cubic.CubeActorHolds;
import dev.neptune.world.cubic.CubeSavedBootstrap;
import dev.neptune.world.cubic.CubeWorldAuthority;
import dev.neptune.world.cubic.CubeWorldSession;
import dev.neptune.world.cubic.NativeCubeRepository;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Actual native player save/reopen, with first-tick gates and an unavailable disk cube. */
public final class CubeBootstrapGameTest implements FabricClientGameTest {
    private static final long SEED = 1313165396L;
    private static final int HIGH = 9048, LOW = -10952;
    private static final Vec3d SAVED_MOTION = new Vec3d(0.015, -0.03, 0.02);
    private static CubeWorldSession.Target target(int y) { return new CubeWorldSession.Target(8.5, y, 8.5, 37, -14); }
    private static CubeBootstrapSelection selection() {
        var profile = new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16);
        return new CubeBootstrapSelection(1, CubeBootstrapSelection.EXISTING_PALETTES,
            CubeWorldDefinition.proposedPrimary(SEED, "native-saved-bootstrap-disk-v1"), profile, profile,
            new CubeRoleBudgets(256, 16L * 1048576, 256, 16L * 1048576),
            new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), 32L * 1048576, 30L * 1000000000);
    }
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeBootstrapSmoke")) { return; }
        verifyConfigurationCodec();
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        var root = new AtomicReference<Path>(); var store = new AtomicReference<NativeCubeRepository>();
        var scene = new AtomicReference<CubeWorldSession>(); var result = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        var preparation = new AtomicReference<dev.neptune.world.cubic.CubeSpawnPreparation>();
        TestWorldSave save;
        var settings = selection();
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Native Saved Cubic Bootstrap Diagnostic"); creator.setSeed(Long.toString(SEED)); creator.setGameMode(WorldCreator.Mode.SURVIVAL);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            save = game.getWorldSave();
            waitReady(context, game);
            game.getServer().runOnServer(server -> {
                root.set(server.getSavePath(WorldSavePath.ROOT));
                try {
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biome = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS);
                    var repository = new NativeCubeRepository(CubeBootstrapSelection.directory(root.get()), settings.definition(), settings.diskBytes(), settings.residency(), palettes,
                        position -> CubePhysicsGameTest.fixture(position, CubePosition.fromBlock(0, position.y() > 0 ? HIGH : LOW, 0), palettes, biome));
                    store.set(repository);
                    preparation.set(new dev.neptune.world.cubic.CubeSpawnPreparation(server.getOverworld(), repository, settings,
                        new Vec3d(8.5, LOW, 8.5), Math.addExact(System.nanoTime(), settings.timeoutNanos())));
                    net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(stopping -> {
                        if (stopping == server) { preparation.get().close(); }
                    });
                } catch (IOException failure) { throw new AssertionError(failure); }
            });
            var prepared = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !prepared.get(); tick++) {
                game.getServer().runOnServer(server -> {
                    preparation.get().poll();
                    var future = preparation.get().readiness();
                    if (future.isDone()) { future.join(); prepared.set(true); }
                });
                if (!prepared.get()) { context.waitTicks(1); }
            }
            require(prepared.get(), "Independent palette preparation and native entity IO complete within their deadline");
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                var manager = ((dev.neptune.mixin.CubeWorldEntityManagerAccess) world).neptune$entityManager();
                var center = new net.minecraft.util.math.ChunkPos(0, 0);
                var overlap = dev.neptune.world.cubic.CubeEntityStoragePins.acquire(world, center, 0);
                preparation.get().requireReady();
                var metrics = preparation.get().metrics();
                require(metrics.requestedCubes() == 125 && metrics.preparedCubes() == 125 && metrics.entityColumns() == 49
                    && metrics.loadedEntityColumns() == 49, "Preparation owns exactly125 palettes and49 loaded native entity columns");
                preparation.get().close();
                require(overlap.ready() && dev.neptune.world.cubic.CubeEntityStoragePins.pinned(manager, center.toLong()),
                    "Overlapping entity lease survives preparation release");
                overlap.close(); overlap.close();
                require(!dev.neptune.world.cubic.CubeEntityStoragePins.pinned(manager, center.toLong())
                    && store.get().residencyMetrics().activeLeases() == 0, "Final release drains all helper pins and palette leases");
                NeptuneMod.LOGGER.info("CUBE SPAWN PREPARATION COMPONENT PASS: {}, overlap refcount and idempotent close; native configuration integration remains pending", metrics);
                var session = new CubeWorldSession(server, server.getPlayerManager().getPlayerList().getFirst(), store.get(),
                    PalettesFactory.fromRegistryManager(server.getRegistryManager()), settings.visual(), settings.physics(), settings.roles(), settings.timeoutNanos());
                scene.set(session); result.set(session.teleport(target(LOW)));
            });
            await(context, result.get());
            awaitSettled(context, game, scene.get());
            game.getServer().runOnServer(server -> result.set(scene.get().teleport(target(HIGH))));
            await(context, result.get());
            awaitSettled(context, game, scene.get());
            freezeForSave(context, game, HIGH);
        } finally {
            if (store.get() != null) { try { store.get().close(); } catch (IOException failure) { throw new AssertionError(failure); } }
        }
        context.waitTicks(10);
        try { settings.writeNew(root.get()); } catch (IOException failure) { throw new AssertionError(failure); }

        var expected = new AtomicInteger(HIGH); var passed = new AtomicBoolean();
        var clientHeldTicks = new AtomicInteger(); var clientAge = new AtomicInteger(-1);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!CubeBootstrapReadGate.entered() || client.player == null || !CubeActorHolds.held(client.player)) { return; }
            clientAge.compareAndSet(-1, client.player.age);
            require(clientAge.get() == 0 && client.player.age == clientAge.get(), "Configured local player never executes its first actor tick before readiness");
            require(!client.player.noClip && !client.player.getAbilities().invulnerable, "No bootstrap survival-ability substitution");
            clientHeldTicks.incrementAndGet();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!CubeBootstrapReadGate.entered()) { return; }
            var admission = CubeSavedBootstrap.admission(server).orElse(null);
            if (admission == null) { return; }
            var player = server.getPlayerManager().getPlayer(admission.actor());
            require(player != null && CubeActorHolds.held(player) && player.age == admission.age(), "Pre-world server admission prevents every actor tick");
            require(Math.abs(admission.target().y() - expected.get()) < 0.000001 && player.getY() == admission.target().y(), "Actual saved extreme position survives native join");
            require(admission.velocity().squaredDistanceTo(SAVED_MOTION) < 1e-15 && player.getVelocity().squaredDistanceTo(SAVED_MOTION) < 1e-15
                && admission.fallDistance() == 2.25 && player.fallDistance == 2.25, "Saved motion/fall state survives admission and native initial teleport");
            var metrics = admission.hold().metrics();
            if (metrics.worldTicks() >= 20 && metrics.playerTicks() >= 20 && clientHeldTicks.get() >= 20) {
                passed.set(true);
                NeptuneMod.LOGGER.info("CUBE SAVED PRE-FIRST-TICK HOLD PASS: Y={}, originalAge={}, actorAge={}, clientAge={}, clientHeldTicks={}, serverHold={}",
                    expected.get(), admission.age(), player.age, clientAge.get(), clientHeldTicks.get(), metrics);
                CubeBootstrapReadGate.release();
            }
        });
        for (int elevation : new int[] {HIGH, LOW}) {
            expected.set(elevation); passed.set(false); clientHeldTicks.set(0); clientAge.set(-1);
            CubeBootstrapReadGate.arm(CubeBootstrapSelection.directory(root.get()), CubePosition.fromBlock(0, elevation, 0));
            var reopenedStore = new AtomicReference<NativeCubeRepository>();
            try (var reopened = save.open()) {
                var live = new AtomicBoolean();
                for (int tick = 0; tick < 2400 && !live.get(); tick++) {
                    reopened.getServer().runOnServer(server -> live.set(CubeSavedBootstrap.session(server).map(session -> session.phase() == CubeActorTransition.Phase.LIVE).orElse(false)));
                    if (!live.get()) { context.waitTicks(1); }
                }
                require(live.get() && passed.get(), "Saved extreme actor completes every configuration/physics/native teleport/release fence");
                context.waitFor(client -> client.player.isOnGround() && Math.abs(client.player.getY() - elevation) < 0.01, 1200);
                context.runOnClient(client -> require(CubeWorldAuthority.of(client.world) != null && !CubeActorHolds.held(client.player)
                    && client.player.isAlive(), "Reopened client resumes actual survival on received cube support"));
                reopened.getServer().runOnServer(server -> {
                    var repository = CubeSavedBootstrap.repository(server).orElseThrow(); reopenedStore.set(repository);
                    var player = server.getPlayerManager().getPlayerList().getFirst();
                    require(repository.diskLoads() >= 1 && repository.generatedCubes() == 0 && player.isAlive(), "Bootstrap uses actual saved palette records without fixture regeneration");
                    require(server.getOverworld().getBlockState(new net.minecraft.util.math.BlockPos(8, elevation - 1, 8)).isSolidBlock(server.getOverworld(), new net.minecraft.util.math.BlockPos(8, elevation - 1, 8)), "Native reopened World reads persisted floor");
                    NeptuneMod.LOGGER.info("CUBE SAVED NATIVE REOPEN PASS: Y={}, diskLoads={}, regenerated={}, residency={}", elevation, repository.diskLoads(), repository.generatedCubes(), repository.residencyMetrics());
                    if (elevation == HIGH) { result.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(target(LOW))); }
                });
                if (elevation == HIGH) {
                    await(context, result.get());
                    var current = new AtomicReference<CubeWorldSession>();
                    reopened.getServer().runOnServer(server -> current.set(CubeSavedBootstrap.session(server).orElseThrow()));
                    awaitSettled(context, reopened, current.get()); freezeForSave(context, reopened, LOW);
                }
                else {
                    var current = new AtomicReference<CubeWorldSession>();
                    reopened.getServer().runOnServer(server -> current.set(CubeSavedBootstrap.session(server).orElseThrow()));
                    awaitSettled(context, reopened, current.get());
                }
            } finally { CubeBootstrapReadGate.release(); }
            var metrics = reopenedStore.get().residencyMetrics();
            require(metrics.pendingLoads() == 0 && metrics.pendingRequests() == 0 && metrics.activeLeases() == 0 && metrics.reservedResidentBytes() == 0,
                "Saved bootstrap repository shuts down with every physical claim drained");
            context.waitTicks(10);
        }
        NeptuneMod.LOGGER.info("CUBE SAVED BOOTSTRAP PASS: actual high/low player save/reopen, pre-first-tick paired holds, preserved saved motion/fall state and disk-only cube reload; native column prerequisites remain");
    }
    private static void freezeForSave(ClientGameTestContext context, TestSingleplayerContext game, int y) {
        game.getServer().runOnServer(server -> {
            var player = server.getPlayerManager().getPlayerList().getFirst();
            player.networkHandler.requestTeleport(8.5, y, 8.5, 37, -14); player.setVelocity(SAVED_MOTION); player.fallDistance = 2.25;
            CubeActorHolds.begin(player, Long.MAX_VALUE, Long.MAX_VALUE);
        });
        context.runOnClient(client -> CubeActorHolds.begin(client.player, Long.MAX_VALUE, Long.MAX_VALUE));
        var drained = new AtomicBoolean();
        for (int tick = 0; tick < 1200 && !drained.get(); tick++) {
            game.getServer().runOnServer(server -> drained.set(ServerCubeStreams.metrics().outstandingMessages() == 0
                && ((dev.neptune.mixin.CubeTeleportStateAccess) server.getPlayerManager().getPlayerList().getFirst().networkHandler).neptune$pendingTeleport() == null));
            if (!drained.get()) { context.waitTicks(1); }
        }
        require(drained.get(), "Native teleport confirmation and terrain delivery drain before deliberate save snapshot hold");
        context.waitTicks(2);
    }
    private static void waitReady(ClientGameTestContext context, TestSingleplayerContext game) {
        var ready = new AtomicBoolean();
        for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
            game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
            if (!ready.get()) { context.waitTicks(1); }
        }
        require(ready.get(), "Initial runtime transport ready");
    }
    private static void await(ClientGameTestContext context, CompletableFuture<?> future) { context.waitFor(client -> future.isDone(), 2400); future.join(); }
    private static void verifyConfigurationCodec() {
        var value = new dev.neptune.network.cubic.CubeBootstrapPayload(19, java.util.UUID.fromString("442aa988-75da-4056-a702-94e2d449f7d0"), selection().definition());
        var buffer = new net.minecraft.network.PacketByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            dev.neptune.network.cubic.CubeBootstrapPayload.CODEC.encode(buffer, value);
            require(value.equals(dev.neptune.network.cubic.CubeBootstrapPayload.CODEC.decode(buffer)) && !buffer.isReadable(), "Exact registry-independent configuration identity/definition codec");
            buffer.clear(); buffer.writeLong(0);
            boolean invalidReceipt = false;
            try { dev.neptune.network.cubic.CubeBootstrapPayload.Receipt.CODEC.decode(buffer); } catch (IllegalArgumentException expected) { invalidReceipt = true; }
            require(invalidReceipt, "Invalid configuration receipt rejected");
            buffer.clear(); dev.neptune.network.cubic.CubeBootstrapPayload.CODEC.encode(buffer, value); buffer.writerIndex(buffer.writerIndex() - 1);
            boolean truncated = false;
            try { dev.neptune.network.cubic.CubeBootstrapPayload.CODEC.decode(buffer); } catch (IndexOutOfBoundsException | io.netty.handler.codec.DecoderException expected) { truncated = true; }
            require(truncated, "Truncated configuration rejected");
        } finally { buffer.release(); }
        NeptuneMod.LOGGER.info("CUBE BOOTSTRAP CONFIGURATION CODEC PASS: exact UUID/token/definition and invalid/truncated receipt/data checks");
    }
    private static void awaitSettled(ClientGameTestContext context, TestSingleplayerContext game, CubeWorldSession session) {
        var settled = new AtomicBoolean();
        for (int tick = 0; tick < 2400 && !settled.get(); tick++) {
            game.getServer().runOnServer(server -> settled.set(session.interest().metrics().visibleDesiredCubes() == 125
                && session.interest().physicsMetrics().visibleDesiredCubes() == 125));
            if (!settled.get()) { context.waitTicks(1); }
        }
        require(settled.get(), "Both complete125-cube windows are actually persisted before publishing the existing-dataset selection");
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
