package dev.neptune.test;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.mixin.CubeWorldEntityManagerAccess;
import dev.neptune.world.cubic.CubeEntityStoragePins;
import dev.neptune.world.cubic.CubeSavedBootstrap;
import dev.neptune.world.cubic.NativeCubeRepository;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerConfigurationNetworkHandler;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.ChunkPos;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Real configuration failure observations and physical read delay; never part of the distributable. */
public final class CubeBootstrapFailureProbe {
    public enum Mode { READ_IO, CLOCK_TIMEOUT, CANCEL_PENDING }
    public static final class Run {
        public final Mode mode;
        public final Path root;
        public final CountDownLatch release = new CountDownLatch(1);
        public volatile boolean entered, stopped, canceled;
        public volatile NativeCubeRepository repository;
        public volatile CubeResidency.Metrics disconnectClaims;
        public volatile CubeResidency.Metrics ownerCleanupClaims;
        public volatile CubeSavedBootstrap.ConfigurationMetrics ownerCleanupIdentity;
        public volatile boolean ownerPreparationClosed;
        public volatile int ownerEntityPins;
        public volatile CubeSavedBootstrap.ConfigurationMetrics finalConfiguration;
        public volatile String reason;
        public volatile long enteredAt, configuredAt, disconnectedAt;
        public volatile int networkPumps, finalEntityPins, actors, constructedActors;
        private MinecraftServer server;
        private net.minecraft.server.world.ServerEntityManager<?> entityManager;
        private ServerConfigurationNetworkHandler handler;
        private Run(Mode mode, Path root) { this.mode = mode; this.root = root.toAbsolutePath().normalize(); }
    }
    private static volatile Run current;
    private CubeBootstrapFailureProbe() { }
    public static void initialize() {
        net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.register((handler, server) -> {
            var run = current;
            if (run != null && run.server == server) { run.configuredAt = System.nanoTime(); }
        });
        net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents.DISCONNECT.register((handler, server) -> {
            var run = current;
            if (run == null || run.server != server || run.handler != handler) { return; }
            server.execute(() -> {
                run.ownerCleanupIdentity = CubeSavedBootstrap.configurationMetrics(server);
                run.ownerPreparationClosed = CubeSavedBootstrap.spawnPreparation(server).orElseThrow().closed();
                run.ownerCleanupClaims = run.repository.residencyMetrics();
                int pins = 0;
                for (int z = -3; z <= 3; z++) {
                    for (int x = -3; x <= 3; x++) { if (CubeEntityStoragePins.pinned(run.entityManager, ChunkPos.toLong(x, z))) { pins++; } }
                }
                run.ownerEntityPins = pins;
            });
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            var run = current;
            if (run == null || !server.getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize().equals(run.root)) { return; }
            run.server = server; run.repository = CubeSavedBootstrap.repository(server).orElseThrow();
            run.entityManager = ((CubeWorldEntityManagerAccess) server.getOverworld()).neptune$entityManager();
        });
        ClientConfigurationConnectionEvents.DISCONNECT.register((handler, client) -> {
            var run = current;
            if (run == null || run.repository == null) { return; }
            run.disconnectedAt = System.nanoTime(); run.disconnectClaims = run.repository.residencyMetrics();
            // The server owns repository close: release accepted worker IO before awaiting server shutdown.
            run.release.countDown();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            var run = current;
            if (run == null || run.server != server) { return; }
            run.finalConfiguration = CubeSavedBootstrap.configurationMetrics(server);
            int pins = 0;
            for (int z = -3; z <= 3; z++) {
                for (int x = -3; x <= 3; x++) { if (CubeEntityStoragePins.pinned(run.entityManager, ChunkPos.toLong(x, z))) { pins++; } }
            }
            run.finalEntityPins = pins; run.actors = server.getPlayerManager().getPlayerList().size(); run.stopped = true;
        });
        CubeBootstrapReadGate.configurationObserver(server -> {
            var run = current;
            if (run == null || run.server != server || !run.entered) { return; }
            if (!server.getPlayerManager().getPlayerList().isEmpty() || CubeSavedBootstrap.admission(server).isPresent()) {
                throw new AssertionError("Faulted configuration constructed/admitted an actor before cube readiness");
            }
            run.networkPumps++;
            if (run.mode == Mode.CANCEL_PENDING && run.networkPumps >= 20 && !run.canceled && run.handler != null) {
                run.canceled = true; run.handler.disconnect(Text.literal("Neptune intentional interrupted startup diagnostic"));
            }
        });
    }
    public static Run arm(Mode mode, Path root) {
        clear(); var run = new Run(mode, root); current = run; return run;
    }
    public static void clear() { var run = current; if (run != null) { run.release.countDown(); } current = null; }
    public static void handler(ServerConfigurationNetworkHandler handler) {
        var run = current; if (run != null && run.repository != null) { run.handler = handler; }
    }
    public static void disconnect(Object handler, Text reason) {
        var run = current; if (run != null && run.handler == handler) { run.reason = reason.getString(); }
    }
    public static void constructed(MinecraftServer server) {
        var run = current; if (run != null && run.server == server) { run.constructedActors++; }
    }
    public static void beforeRead(Path directory, CubePosition position) throws IOException {
        var run = current;
        if (run == null || !directory.toAbsolutePath().normalize().equals(dev.neptune.cubic.CubeBootstrapSelection.directory(run.root))
            || !position.equals(CubePosition.fromBlock(0, 9048, 0))) { return; }
        run.enteredAt = System.nanoTime(); run.entered = true;
        if (run.mode == Mode.READ_IO) { throw new IOException("Neptune intentional saved cube read failure diagnostic"); }
        try {
            if (!run.release.await(30, TimeUnit.SECONDS)) { throw new IOException("Fault fixture did not release accepted physical read"); }
        } catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IOException("Fault fixture read interrupted", failure); }
    }
}
