package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.client.cubic.CubeSceneRenderer;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.*;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicTerrain;
import dev.neptune.landscape.RegionalSettings;
import dev.neptune.glaciation.SurfaceSettings;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.world.chunk.PalettesFactory;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Save/quit/reopen of a real geographic mountain actor, using the production saved-source selector on reopen. */
public final class CubeGeographicBootstrapGameTest implements FabricClientGameTest {
    private static final long SEED = 1313165396;
    private static CubeGeographicSettings settings() {
        return new CubeGeographicSettings(1, "1.21.11", GenerationSettings.cubicDefaults(SEED), 512, RegionalSettings.defaults(),
            SurfaceSettings.defaults(), GeographicTerrain.Limits.defaults(),
            new CubeResidency.Limits(32 * 5120, 5120, 64L * 1048576, 32L * 1048576, 2, 32, 128), 128 * 5120, 32, 3600000000000L);
    }
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeGeographicBootstrapSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        var workers = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2),
            job -> { var thread = new Thread(job, "neptune-geographic-save-proof"); thread.setDaemon(true); return thread; }, new ThreadPoolExecutor.AbortPolicy());
        var model = new AtomicReference<CubeGeographicModel>();
        var runtime = new AtomicReference<CubeGeographicRuntime>();
        var generator = new AtomicReference<NativeGeographicCubeGenerator>();
        var root = new AtomicReference<Path>();
        var selection = new AtomicReference<CubeBootstrapSelection>();
        var arrival = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        var source = new AtomicReference<NativeCubeSkyColumns>();
        TestWorldSave save;
        int x = -48216, z = 74664;
        int[] surface = new int[1];
        try {
            try (var game = context.worldBuilder().adjustSettings(creator -> {
                creator.setWorldName("Neptune Saved Geographic Cubes"); creator.setSeed(Long.toString(SEED)); creator.setGameMode(WorldCreator.Mode.SURVIVAL);
                creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                    .equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
            }).create()) {
                save = game.getWorldSave();
                game.getServer().runOnServer(server -> root.set(server.getSavePath(WorldSavePath.ROOT)));
                model.set(await(context, CompletableFuture.supplyAsync(() -> {
                    try { return CubeGeographicModel.open(root.get().resolve("neptune/cube-geography"), settings(), NeptuneMod.configuration().compute()); }
                    catch (Exception error) { throw new CompletionException(error); }
                }, workers)));
                var ready = new AtomicBoolean();
                for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                    game.getServer().runOnServer(server -> ready.set(dev.neptune.network.cubic.ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                    if (!ready.get()) { context.waitTicks(1); }
                }
                require(ready.get(), "Geographic save actor negotiates cube transport");
                game.getServer().runOnServer(server -> {
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    generator.set(new NativeGeographicCubeGenerator(model.get().terrain(), palettes, server.getRegistryManager()));
                    var profile = new CubeInterestSettings(1, 1, 128, 2, 4, 128, 8, 16);
                    var saved = new CubeBootstrapSelection(2, CubeBootstrapSelection.GEOGRAPHIC, generator.get().definition(), profile, profile,
                        new CubeRoleBudgets(128, 16L * 1048576, 128, 16L * 1048576),
                        new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 64, 256), 32L * 1048576, 60000000000L, settings());
                    selection.set(saved);
                    try {
                        runtime.set(new CubeGeographicRuntime(server, server.getPlayerManager().getPlayerList().getFirst(), CubeBootstrapSelection.directory(root.get()),
                            generator.get(), palettes, saved.residency(), saved.diskBytes(), saved.geography().sky(), saved.geography().retainedSkyBytes(),
                            saved.geography().maximumSkyColumns(), saved.visual(), saved.physics(), saved.roles(), saved.timeoutNanos()));
                        source.set(runtime.get().sky().source());
                    } catch (Exception error) { throw new AssertionError(error); }
                });
                surface[0] = await(context, CompletableFuture.supplyAsync(() -> {
                    try { return source.get().scan(Math.floorDiv(x, 16), Math.floorDiv(z, 16), NativeCubeSkyColumns.WORKING_BYTES).orElseThrow()
                        .highestBlockingY(Math.floorMod(x, 16), Math.floorMod(z, 16)); }
                    catch (Exception error) { throw new CompletionException(error); }
                }, workers));
                game.getServer().runOnServer(server -> arrival.set(runtime.get().session().teleport(new CubeWorldSession.Target(x + 0.5, surface[0] + 3, z + 0.5, 37, -14))));
                await(context, arrival.get());
                context.waitFor(client -> client.player.isOnGround() && CubeSceneRenderer.meshes() > 0 && ClientCubeStreams.state().skyColumns() == 25, 6000);
                var settled = new AtomicBoolean();
                for (int tick = 0; tick < 2400 && !settled.get(); tick++) {
                    game.getServer().runOnServer(server -> {
                        var visual = runtime.get().session().interest().metrics(); var sky = runtime.get().session().interest().skyMetrics().orElseThrow();
                        settled.set(visual.pendingLoads() == 0 && visual.pendingTransfers() == 0 && visual.visibleDesiredCubes() == 125
                            && sky.pendingLoads() == 0 && sky.pendingTransfers() == 0 && sky.visibleDesiredCubes() == 25);
                    });
                    if (!settled.get()) { context.waitTicks(1); }
                }
                require(settled.get(), "Generated source/sky settle before native player save");
                game.getServer().runOnServer(server -> {
                    try { selection.get().writeNew(root.get()); } catch (Exception error) { throw new AssertionError(error); }
                    var player = server.getPlayerManager().getPlayerList().getFirst();
                    require(player.isOnGround() && player.getY() > 8000, "Native saved actor is on actual high generated geography");
                    NeptuneMod.LOGGER.info("GEOGRAPHIC SAVE SELECTED: actorY={} source={} fingerprint={} directory={}", player.getY(), selection.get().source(), selection.get().definition().generatorFingerprint(), root.get());
                });
            }
            await(context, CompletableFuture.supplyAsync(() -> {
                try { model.getAndSet(null).close(); return true; } catch (Exception error) { throw new CompletionException(error); }
            }, workers));
            context.waitTicks(10);
            // No manual source/runtime/scheduler construction occurs in the reopened world.
            try (var reopened = save.open()) {
                var live = new AtomicBoolean();
                for (int tick = 0; tick < 6000 && !live.get(); tick++) {
                    reopened.getServer().runOnServer(server -> live.set(CubeSavedBootstrap.session(server).map(scene -> scene.phase() == CubeActorTransition.Phase.LIVE).orElse(false)));
                    if (!live.get()) { context.waitTicks(1); }
                }
                require(live.get(), "Saved geographic source automatically reaches live actor after configuration");
                context.waitFor(client -> client.player.isOnGround() && CubeSceneRenderer.meshes() > 0 && ClientCubeStreams.state().skyColumns() == 25, 6000);
                context.runOnClient(client -> {
                    require(client.player.isAlive() && Math.abs(client.player.getX() - x - 0.5) < 0.01 && Math.abs(client.player.getY() - surface[0] - 1) < 0.01,
                        "Actual save/quit/reopen retains player and generated high surface");
                    require(ClientCubeStreams.meshMetrics().orElseThrow().certifiedLightBuilds() > 0 && CubeWorldAuthority.of(client.world) != null,
                        "Saved selector automatically restores actual physics and certified geographic rendering");
                });
                reopened.getServer().runOnServer(server -> NeptuneMod.LOGGER.info("GEOGRAPHIC REOPEN EARLY SKY: diskLoads={} generated={} visual={} sky={}",
                    CubeSavedBootstrap.repository(server).orElseThrow().diskLoads(), CubeSavedBootstrap.repository(server).orElseThrow().generatedCubes(),
                    CubeSavedBootstrap.session(server).orElseThrow().interest().metrics(), CubeSavedBootstrap.session(server).orElseThrow().interest().skyMetrics().orElseThrow()));
                var visualSettled = new AtomicBoolean();
                for (int tick = 0; tick < 2400 && !visualSettled.get(); tick++) {
                    reopened.getServer().runOnServer(server -> {
                        var interest = CubeSavedBootstrap.session(server).orElseThrow().interest();
                        var visual = interest.metrics(); var sky = interest.skyMetrics().orElseThrow();
                        visualSettled.set(visual.pendingLoads() == 0 && visual.pendingTransfers() == 0 && visual.visibleDesiredCubes() == 125
                            && sky.pendingLoads() == 0 && sky.pendingTransfers() == 0 && sky.visibleDesiredCubes() == 25);
                    });
                    if (!visualSettled.get()) { context.waitTicks(1); }
                }
                require(visualSettled.get(), "Reopened full visual support settles independently of early sky readiness");
                reopened.getServer().runOnServer(server -> {
                    var store = CubeSavedBootstrap.repository(server).orElseThrow(); var preparation = CubeSavedBootstrap.spawnPreparation(server).orElseThrow();
                    require(store.diskLoads() >= 125 && store.generatedCubes() == 0, "Reopened drawing and mesh support are exact saved data without regenerating requested cubes");
                    require(preparation.initialTicketBypasses() > 0 && preparation.preservedEntityWaits() > 0 && preparation.closed(),
                        "Saved geographic selection retains independent pre-actor cube preparation and native entity readiness");
                    NeptuneMod.LOGGER.info("GEOGRAPHIC SAVED BOOTSTRAP PASS: actorY={} diskLoads={} generated={} preparation={} visual={} sky={}",
                        server.getPlayerManager().getPlayerList().getFirst().getY(), store.diskLoads(), store.generatedCubes(), preparation,
                        CubeSavedBootstrap.session(server).orElseThrow().interest().metrics(), CubeSavedBootstrap.session(server).orElseThrow().interest().skyMetrics().orElseThrow());
                });
            }
            context.waitTicks(10);
        } finally {
            if (model.get() != null) { try { model.get().close(); } catch (Exception error) { throw new AssertionError(error); } }
            workers.shutdown();
            try { require(workers.awaitTermination(10, TimeUnit.SECONDS), "Geographic save proof worker drains"); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
        }
    }
    private static <T> T await(ClientGameTestContext context, CompletableFuture<T> future) { context.waitFor(client -> future.isDone(), 6000); return future.join(); }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
