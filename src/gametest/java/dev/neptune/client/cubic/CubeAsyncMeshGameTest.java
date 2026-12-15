package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.ServerCubeStreams;
import dev.neptune.world.cubic.NativeCubeRepository;
import dev.neptune.world.cubic.ServerCubeInterest;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Real workers, immutable received neighborhoods, bounded handoff and incremental native GPU publication. */
public final class CubeAsyncMeshGameTest implements FabricClientGameTest {
    private static final CubePosition HIGH = CubePosition.fromBlock(0, 9048, 0), LOW = CubePosition.fromBlock(0, -10952, 0);
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeAsyncMeshSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); client.options.hudHidden = true; });
        var repository = new AtomicReference<NativeCubeRepository>(); var interest = new AtomicReference<ServerCubeInterest>();
        var scheduler = new AtomicReference<CubeMeshScheduler>(); var storeClosed = new AtomicBoolean();
        var retired = new AtomicReference<CubeMeshScheduler>();
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var blockFirst = new AtomicBoolean(true);
        var exteriorKnown = new AtomicBoolean();
        var heartbeats = new AtomicInteger(); var uploadViolation = new AtomicBoolean(); var lastPublished = new AtomicLong();
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-async-mesh-diagnostic-v1");
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Async Native Cube Mesh Diagnostic"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow()
                .getValue().equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            var ready = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Actual client negotiated cube streaming");
            game.getServer().runOnServer(server -> {
                try {
                    var output = Path.of(System.getProperty("neptune.test.project"), "build", "cube-async-mesh-diagnostics"); Files.createDirectories(output);
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biome = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.SWAMP);
                    var store = new NativeCubeRepository(Files.createTempDirectory(output, "async-"), definition, 32L * 1048576,
                        new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), palettes,
                        position -> CubeMeshGameTest.fixture(position, HIGH, palettes, biome));
                    repository.set(store);
                    var controller = new ServerCubeInterest(server, server.getPlayerManager().getPlayerList().getFirst(), store, palettes,
                        new CubeInterestSettings(2, 1, 256, 2, 4, 256, 8, 16)); interest.set(controller); controller.move(HIGH, 2, 1);
                } catch (IOException problem) { throw new AssertionError("Create async mesh native store", problem); }
            });
            context.waitFor(client -> ClientCubeStreams.state().active(), 1200);
            var referenceLight = new CubeRenderRegion.Light(15, 0, true);
            context.runOnClient(client -> {
                var cache = CubeMeshScheduler.activate(position -> {
                    require(Thread.currentThread().getName().equals("neptune-cube-mesh"), "Light capture/model view is built off the render thread");
                    if (blockFirst.compareAndSet(true, false)) {
                        entered.countDown();
                        try { if (!release.await(10, TimeUnit.SECONDS)) { throw new AssertionError("Controlled mesh worker release timed out"); } }
                        catch (InterruptedException problem) { Thread.currentThread().interrupt(); throw new IllegalStateException(problem); }
                    }
                    return referenceLight;
                });
                scheduler.set(cache); cache.move(HIGH, 1, 0);
                ClientTickEvents.END_CLIENT_TICK.register(current -> {
                    heartbeats.incrementAndGet();
                    var metrics = scheduler.get().metrics(); long previous = lastPublished.getAndSet(metrics.published());
                    if (metrics.published() - previous > NeptuneMod.configuration().cubeMeshing().uploadsPerTick()) { uploadViolation.set(true); }
                });
            });
            context.waitFor(client -> {
                require(scheduler.get().metrics().failure().isEmpty(), "Live async cache before controlled pause: " + scheduler.get().metrics());
                return entered.getCount() == 0;
            }, 1200);
            int before = heartbeats.get(); context.waitTicks(5);
            require(heartbeats.get() >= before + 5, "Client ticks continue while a native mesh worker is blocked");
            context.runOnClient(client -> {
                var cache = scheduler.get(); cache.move(LOW, 0, 0);
                var metrics = cache.metrics();
                require(metrics.globalClaims() >= 1 && metrics.globalClaims() <= NeptuneMod.configuration().cubeMeshing().pendingJobs(), "Cancelled accepted work retains its finite physical admission claim");
                require(metrics.buildCpuBytes() >= NeptuneMod.configuration().cubeMeshing().workingBytesPerJob(), "Running stale build retains CPU reservation");
                cache.stop(); retired.set(cache);
                var replacement = CubeMeshScheduler.activateComputed(bounds -> {
                    require(client.isOnThread(), "Only immutable exterior values are captured on the render owner");
                    return exteriorKnown.get() ? java.util.Optional.of(dev.neptune.lighting.CubeLightEngine.Boundary.skyAbove(bounds)) : java.util.Optional.empty();
                });
                scheduler.set(replacement); replacement.move(HIGH, 1, 0);
                require(replacement.metrics().globalClaims() >= 1 && replacement.metrics().buildCpuBytes() >= NeptuneMod.configuration().cubeMeshing().workingBytesPerJob(),
                    "Replacing the cache cannot reset reservations belonging to the blocked prior cache");
            });
            release.countDown();
            context.waitFor(client -> {
                var metrics = scheduler.get().metrics(); require(metrics.failure().isEmpty(), "Unknown exterior is a retryable deferral");
                return metrics.missingLight() > 0 && metrics.globalClaims() == 0 && metrics.jobs() == 0;
            }, 1200);
            context.runOnClient(client -> {
                var metrics = scheduler.get().metrics();
                require(metrics.cached() == 0 && metrics.gpuMeshes() == 0 && metrics.buildCpuBytes() == 0, "Unknown light neither fabricates full brightness nor retains a build reservation");
                NeptuneMod.LOGGER.info("CUBE COMPUTED LIGHT UNKNOWN PASS: explicit missing exterior defers; metrics={}", metrics);
            });
            exteriorKnown.set(true);
            context.waitFor(client -> {
                var metrics = scheduler.get().metrics(); require(metrics.failure().isEmpty(), "Async cache must remain healthy: " + metrics);
                return metrics.cached() == 9 && metrics.globalClaims() == 0 && metrics.ready() == 0 && metrics.jobs() == 0;
            }, 2400);
            context.runOnClient(client -> {
                var metrics = scheduler.get().metrics();
                require(metrics.gpuMeshes() == 2 && metrics.empty() >= 7 && metrics.stale() + retired.get().metrics().stale() >= 1, "Only two nonempty native meshes published; empty and stale results disposed");
                require(metrics.peakGlobalClaims() <= NeptuneMod.configuration().cubeMeshing().pendingJobs()
                    && metrics.peakBuildCpuBytes() <= NeptuneMod.configuration().cubeMeshing().buildCpuBytes(), "Global jobs and reservations stay bounded across cache lifecycles");
                require(metrics.buildCpuBytes() == 0 && metrics.gpuBytes() > 0, "Build reservations release after upload while persistent GPU buffers stay owned");
                require(metrics.computedLightBuilds() >= 9 && metrics.computedLightBuilds() == metrics.published() + metrics.empty()
                    && metrics.maximumLightCaptureNanos() > 0 && metrics.maximumLightSolveNanos() > 0, "Every replacement CPU/GPU mesh consumes freshly computed native optics and light");
                require(!uploadViolation.get(), "Native GPU publication count respects each client tick's configured cap");
                NeptuneMod.LOGGER.info("CUBE ASYNC MESH WORKER PASS: client heartbeat advances during controlled worker pause, no stale publication, configured upload cap, metrics={}", metrics);
            });
            var reload = new AtomicReference<java.util.concurrent.CompletableFuture<Void>>(); var oldEpoch = new long[1]; var beforeReload = new long[1];
            context.runOnClient(client -> { oldEpoch[0] = CubeSceneRenderer.resourceEpoch(); beforeReload[0] = scheduler.get().metrics().submitted(); reload.set(client.reloadResources()); });
            context.waitFor(client -> reload.get().isDone(), 2400); reload.get().join();
            context.waitFor(client -> {
                var metrics = scheduler.get().metrics(); require(metrics.failure().isEmpty(), "Native async cache survives resource reload: " + metrics);
                return CubeSceneRenderer.resourceEpoch() > oldEpoch[0] && metrics.submitted() >= beforeReload[0] + 9 && metrics.cached() == 9
                    && metrics.globalClaims() == 0 && metrics.ready() == 0 && metrics.jobs() == 0;
            }, 2400);
            context.runOnClient(client -> {
                require(scheduler.get().metrics().gpuMeshes() == 2 && !uploadViolation.get(), "Reload incrementally rebuilds exactly the nonempty meshes within upload cap");
                NeptuneMod.LOGGER.info("CUBE ASYNC MESH RELOAD PASS: epoch invalidates old cache, fresh worker results rebuild incrementally; metrics={}", scheduler.get().metrics());
            });
            var skyProven = new AtomicBoolean();
            context.runOnClient(client -> {
                var replacement = CubeMeshScheduler.activateCertified(bounds -> {
                    require(client.isOnThread(), "Exterior intervals freeze on their owner");
                    var unknown = dev.neptune.lighting.CubeLightEnvelope.Exterior.unknown(bounds);
                    return java.util.Optional.of(skyProven.get() ? new dev.neptune.lighting.CubeLightEnvelope.Exterior(
                        dev.neptune.lighting.CubeLightEngine.Boundary.skyAbove(bounds), unknown.maximum()) : unknown);
                });
                scheduler.set(replacement); lastPublished.set(0); replacement.move(HIGH, 1, 0);
            });
            context.waitFor(client -> {
                var metrics = scheduler.get().metrics(); require(metrics.failure().isEmpty(), "Uncertain sky is not a worker failure");
                return metrics.deferredLight() == 9 && metrics.jobs() == 0 && metrics.globalClaims() == 0;
            }, 2400);
            var submittedBefore = new long[1]; context.runOnClient(client -> submittedBefore[0] = scheduler.get().metrics().submitted());
            context.waitTicks(10);
            context.runOnClient(client -> {
                var metrics = scheduler.get().metrics();
                require(metrics.submitted() == submittedBefore[0] && metrics.buildCpuBytes() == 0 && metrics.gpuMeshes() == 0 && metrics.uncertainLightBuilds() == 9,
                    "Unresolved interiors release reservations and wait for changed input instead of hot-looping or publishing fabricated light");
                skyProven.set(true); CubeMeshScheduler.changed(HIGH);
                NeptuneMod.LOGGER.info("CUBE CERTIFIED UNKNOWN DEFER PASS: no repeated worker submissions during ten owner ticks; metrics={}", metrics);
            });
            context.waitFor(client -> {
                var metrics = scheduler.get().metrics(); require(metrics.failure().isEmpty(), "New exterior proof rebuilds deferred meshes");
                return metrics.cached() == 9 && metrics.jobs() == 0 && metrics.globalClaims() == 0;
            }, 2400);
            context.runOnClient(client -> {
                var metrics = scheduler.get().metrics();
                require(metrics.certifiedLightBuilds() == 9 && metrics.deferredLight() == 0 && metrics.gpuMeshes() == 2 && metrics.empty() == 7
                    && metrics.buildCpuBytes() == 0 && !uploadViolation.get(), "Only certified interiors reach actual native GPU publication under existing budgets");
                NeptuneMod.LOGGER.info("CUBE CERTIFIED GPU MESH PASS: unknown sides, known synthetic top, exact bounds, native workers and buffers; metrics={}", metrics);
            });
            game.getServer().runCommand("gamemode spectator @a"); game.getServer().runCommand("tp @a 10 9064 -18 0 30");
            context.waitFor(client -> client.player != null && client.player.getY() > 9063, 1200);
            var frame = new long[1]; context.runOnClient(client -> frame[0] = CubeSceneRenderer.frames());
            context.waitFor(client -> CubeSceneRenderer.frames() >= frame[0] + 4, 1200);
            context.takeScreenshot("neptune-cube-native-async-high");
            game.getServer().runCommand("tp @a 0 48 0");
            game.getServer().runOnServer(server -> interest.get().move(new CubePosition(HIGH.x() + 2, HIGH.y(), HIGH.z()), 0, 0));
            context.waitFor(client -> {
                var metrics = scheduler.get().metrics(); require(metrics.failure().isEmpty(), "Live cache after native Forget packets");
                return ClientCubeStreams.state().metrics().residentCubes() == 1 && metrics.cached() == 0 && metrics.gpuMeshes() == 0
                    && metrics.globalClaims() == 0 && metrics.ready() == 0 && metrics.jobs() == 0;
            }, 2400);
            context.runOnClient(client -> {
                var metrics = scheduler.get().metrics();
                require(metrics.buildCpuBytes() == 0 && metrics.gpuBytes() == 0 && metrics.missingHalo() > 0, "Missing support defers meshes instead of filling air or retaining buffers");
                NeptuneMod.LOGGER.info("CUBE ASYNC MESH FORGET PASS: active session, no missing-halo fallback, all build/GPU claims released; metrics={}", metrics);
            });
            game.getServer().runOnServer(server -> interest.get().closeGracefully());
            context.waitFor(client -> interest.get().closed().isDone(), 1200); interest.get().closed().join();
            context.runOnClient(client -> require(scheduler.get().metrics().globalClaims() == 0 && CubeSceneRenderer.meshes() == 0, "Session End shuts down native mesh ownership"));
            game.getServer().runOnServer(server -> {
                require(repository.get().generatedCubes() == 75 && repository.get().storageMetrics().cubeCount() == 75, "Only the requested support window is generated");
                require(repository.get().residencyMetrics().activeLeases() == 0, "All server-side interest pins released");
                try { repository.get().close(); storeClosed.set(true); } catch (IOException problem) { throw new AssertionError("Close async mesh repository", problem); }
            });
        } finally {
            release.countDown(); context.runOnClient(client -> CubeMeshScheduler.reset());
            if (repository.get() != null && !storeClosed.get()) { try { repository.get().close(); } catch (IOException problem) { throw new AssertionError("Async mesh cleanup", problem); } }
        }
        context.waitTicks(10);
        NeptuneMod.LOGGER.info("CUBE ASYNC MESH LIFECYCLE PASS: real off-thread native model/fluid build, bounded completed output, incremental GPU cache, no blocking owner handoff");
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
