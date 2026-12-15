package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeBootstrapSelection;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeRoleBudgets;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.test.CubeBootstrapFailureProbe;
import dev.neptune.test.CubeSpawnTicketProbe;
import dev.neptune.world.cubic.CubeActorHolds;
import dev.neptune.world.cubic.CubeSavedBootstrap;
import dev.neptune.world.cubic.CubeSpawnPreparation;
import dev.neptune.world.cubic.NativeCubeRepository;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Expected failures use the native loader directly: no successful-world context exists to close. */
public final class CubeBootstrapFailureGameTest implements FabricClientGameTest {
    private static final long SEED = 1313165396L;
    private static CubeBootstrapSelection selection(long timeout) {
        var settings = new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16);
        return new CubeBootstrapSelection(1, CubeBootstrapSelection.EXISTING_PALETTES,
            CubeWorldDefinition.proposedPrimary(SEED, "native-bootstrap-failures-v1"), settings, settings,
            new CubeRoleBudgets(256, 16L * 1048576, 256, 16L * 1048576),
            new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), 32L * 1048576, timeout);
    }
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeBootstrapFailureSmoke")) { return; }
        require(Boolean.getBoolean("fabric.client.gametest.disableNetworkSynchronizer"), "Expected configuration disconnect tests use explicit asynchronous delivery");
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        Path base = createSavedFixture(context);
        CubeBootstrapFailureProbe.initialize();
        for (var mode : CubeBootstrapFailureProbe.Mode.values()) {
            try {
                Path root = copyFixture(base, mode);
                selection(mode == CubeBootstrapFailureProbe.Mode.CLOCK_TIMEOUT ? 10_000_000_000L : 30_000_000_000L).writeNew(root);
                NbtCompound original = playerData(root);
                var run = CubeBootstrapFailureProbe.arm(mode, root); CubeSpawnTicketProbe.reset();
                context.runOnClient(client -> client.createIntegratedServerLoader().start(root.getFileName().toString(), () -> { throw new AssertionError("Fault fixture load canceled by UI"); }));
                for (int tick = 0; tick < 1200 && !run.entered; tick++) {
                    boolean experimental = context.computeOnClient(client -> client.currentScreen instanceof net.minecraft.client.gui.screen.ConfirmScreen
                        && client.currentScreen.getTitle().getContent() instanceof net.minecraft.text.TranslatableTextContent text
                        && text.getKey().equals("selectWorld.warning.experimental.title"));
                    if (experimental) { context.clickScreenButton("gui.yes"); }
                    if (context.computeOnClient(client -> client.currentScreen instanceof net.minecraft.client.gui.screen.world.BackupPromptScreen)) {
                        context.clickScreenButton("selectWorld.backupJoinSkipButton");
                    }
                    if (!run.entered) { context.waitTicks(1); }
                }
                require(run.entered, "Native loader reaches the selected physical cube read after normal experimental-world prompts");
                context.waitFor(client -> run.stopped && client.world == null, 2400);
                require(run.finalConfiguration.equals(new CubeSavedBootstrap.ConfigurationMetrics(0, 0, 0, 0))
                    && run.finalEntityPins == 0 && run.actors == 0 && run.constructedActors == 0, "Failed configuration drains identity/preparation/entity pins without constructing an actor");
                require(run.ownerCleanupIdentity != null && run.ownerCleanupIdentity.equals(new CubeSavedBootstrap.ConfigurationMetrics(0, 0, 0, 0))
                    && run.ownerPreparationClosed && run.ownerEntityPins == 0 && run.ownerCleanupClaims.activeLeases() == 0,
                    "Configuration disconnect itself releases completed cube leases and entity pins before server-stop repository closure");
                var metrics = run.repository.residencyMetrics();
                require(metrics.pendingLoads() == 0 && metrics.pendingRequests() == 0 && metrics.activeLeases() == 0
                    && metrics.reservedResidentBytes() == 0, "Accepted physical reads drain after failure and release");
                require(CubeSpawnTicketProbe.initialCount() == 0 && CubeSpawnTicketProbe.refreshCount() == 0, "Failure never falls back to native terrain spawn tickets");
                require(original.equals(playerData(root)), "Entire saved native player NBT is unchanged after failed startup");
                if (mode != CubeBootstrapFailureProbe.Mode.READ_IO) {
                    require(run.disconnectClaims != null && run.disconnectClaims.pendingLoads() > 0 && run.disconnectClaims.reservedResidentBytes() > 0,
                        "Blocked accepted read keeps its physical reservation until the client disconnect callback releases it");
                }
                if (mode == CubeBootstrapFailureProbe.Mode.CLOCK_TIMEOUT) {
                    require(run.reason != null && run.reason.contains("configuration timed out") && run.configuredAt > 0
                        && run.disconnectedAt - run.configuredAt > 9_000_000_000L,
                        "Real configuration deadline expires while accepted IO remains pending");
                } else if (mode == CubeBootstrapFailureProbe.Mode.CANCEL_PENDING) {
                    require(run.canceled && run.networkPumps >= 20 && run.reason.contains("intentional interrupted startup"), "Explicit cancellation occurs during real pending cube IO");
                } else { require(run.reason != null && run.reason.contains("Unexpected error"), "Real cube read IOException reaches native configuration error handling"); }
                NeptuneMod.LOGGER.info("CUBE BOOTSTRAP FAILURE PASS: mode={}, reason={}, pumps={}, disconnectClaims={}, finalClaims={}, identity={}, savedPlayerNBT=unchanged, nativeSpawnTickets=0/0",
                    mode, run.reason, run.networkPumps, run.disconnectClaims, metrics, run.finalConfiguration);
                CubeBootstrapFailureProbe.clear(); context.waitTicks(10); context.setScreen(TitleScreen::new);
                try (var recovered = new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(context, root).open()) {
                    var live = new AtomicBoolean();
                    for (int tick = 0; tick < 1600 && !live.get(); tick++) {
                        recovered.getServer().runOnServer(server -> live.set(CubeSavedBootstrap.session(server)
                            .map(session -> session.phase() == dev.neptune.cubic.CubeActorTransition.Phase.LIVE).orElse(false)));
                        if (!live.get()) { context.waitTicks(1); }
                    }
                    require(live.get(), "Same unchanged saved player/world reconnects after removing the injected failure");
                    context.waitFor(client -> client.player.isAlive() && client.player.isOnGround() && Math.abs(client.player.getY() - 9048) < 0.01, 1200);
                    recovered.getServer().runOnServer(server -> {
                        require(CubeSavedBootstrap.configurationMetrics(server).equals(new CubeSavedBootstrap.ConfigurationMetrics(0, 0, 0, 0)),
                            "Recovered admission has no stale connection/task ownership");
                        NeptuneMod.LOGGER.info("CUBE RECOVERY RAPID CLOSE INPUT: mode={}, physics={}, visual={}, transport={}", mode,
                            CubeSavedBootstrap.session(server).orElseThrow().interest().physicsMetrics(),
                            CubeSavedBootstrap.session(server).orElseThrow().interest().metrics(), dev.neptune.network.cubic.ServerCubeStreams.metrics());
                    });
                    NeptuneMod.LOGGER.info("CUBE BOOTSTRAP RECOVERY PASS: mode={}, same saved world/player actually reaches live survival at Y9048", mode);
                }
                var transport = dev.neptune.network.cubic.ServerCubeStreams.metrics();
                require(transport.readyConnections() == 0 && transport.outstandingMessages() == 0 && transport.chargedPendingBytes() == 0,
                    "Closing the recovered world during ongoing interest drains transport ownership before another singleplayer world starts");
                NeptuneMod.LOGGER.info("CUBE RECOVERY RAPID CLOSE DRAIN PASS: mode={}, transport={}", mode, transport);
                context.waitTicks(10);
            } catch (IOException failure) { throw new AssertionError(failure); }
            finally { CubeBootstrapFailureProbe.clear(); }
        }
    }
    private static Path createSavedFixture(ClientGameTestContext context) {
        var settings = selection(30_000_000_000L);
        var repository = new AtomicReference<NativeCubeRepository>(); var preparation = new AtomicReference<CubeSpawnPreparation>();
        Path root;
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Cubic Failed Startup Source"); creator.setSeed(Long.toString(SEED)); creator.setGameMode(WorldCreator.Mode.SURVIVAL);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            root = game.getWorldSave().getSaveDirectory();
            game.getServer().runOnServer(server -> {
                try {
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biome = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS);
                    repository.set(new NativeCubeRepository(CubeBootstrapSelection.directory(game.getWorldSave().getSaveDirectory()), settings.definition(),
                        settings.diskBytes(), settings.residency(), palettes, position -> CubePhysicsGameTest.fixture(position, CubePosition.fromBlock(0, 9048, 0), palettes, biome)));
                    preparation.set(new CubeSpawnPreparation(server.getOverworld(), repository.get(), settings, new Vec3d(8.5, 9048, 8.5), System.nanoTime() + settings.timeoutNanos()));
                    net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(stopping -> {
                        if (stopping != server) { return; }
                        preparation.get().close();
                        try { repository.get().close(); } catch (IOException failure) { throw new AssertionError(failure); }
                    });
                } catch (IOException failure) { throw new AssertionError(failure); }
            });
            var ready = new AtomicBoolean();
            for (int tick = 0; tick < 1600 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> { preparation.get().poll(); ready.set(preparation.get().readiness().isDone()); });
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Failure fixture persists125 real cube records before saving its player");
            context.runOnClient(client -> CubeActorHolds.begin(client.player, Long.MAX_VALUE, Long.MAX_VALUE));
            game.getServer().runOnServer(server -> {
                preparation.get().requireReady(); preparation.get().close();
                try { repository.get().close(); } catch (IOException failure) { throw new AssertionError(failure); }
                var player = server.getPlayerManager().getPlayerList().getFirst();
                CubeActorHolds.begin(player, Long.MAX_VALUE, Long.MAX_VALUE);
                player.networkHandler.requestTeleport(8.5, 9048, 8.5, 37, -14); player.setVelocity(0.015, -0.03, 0.02); player.fallDistance = 2.25;
            });
            context.waitTicks(5);
        }
        context.waitTicks(10); return root;
    }
    private static Path copyFixture(Path source, CubeBootstrapFailureProbe.Mode mode) throws IOException {
        Path project = Path.of(System.getProperty("neptune.test.project")).toAbsolutePath().normalize();
        source = source.toAbsolutePath().normalize();
        require(source.startsWith(project.resolve("build")), "Failure source stays inside workspace test build directory");
        Path target = Files.createTempDirectory(source.getParent(), "neptune-failure-" + mode.name().toLowerCase() + "-");
        try (var paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                require(!Files.isSymbolicLink(path), "Failure fixture contains no linked external files");
                Path destination = target.resolve(source.relativize(path)).normalize();
                require(destination.startsWith(target), "Failure fixture copy cannot escape its test directory");
                if (Files.isDirectory(path)) { Files.createDirectories(destination); } else { Files.copy(path, destination); }
            }
        }
        return target;
    }
    private static NbtCompound playerData(Path root) throws IOException {
        try (var input = Files.newInputStream(root.resolve("level.dat"))) {
            var player = NbtIo.readCompressed(input, NbtSizeTracker.of(64L * 1048576)).getCompoundOrEmpty("Data").getCompoundOrEmpty("Player");
            require(!player.isEmpty(), "Fixture contains real saved integrated-player NBT"); return player.copy();
        }
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
