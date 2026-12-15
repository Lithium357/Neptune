package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.client.cubic.CubeSceneRenderer;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.chunk.PalettesFactory;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Actual generated mountain support and controller-selected certified rendering for a live local actor. */
final class GeographicCubeActorChecks {
    static void verify(ClientGameTestContext context, TestSingleplayerContext game, Path directory,
                       NativeGeographicCubeGenerator generator, PalettesFactory palettes, ExecutorService workers) {
        var runtime = new AtomicReference<CubeGeographicRuntime>();
        var arrival = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        int x = -48216, z = 74664;
        game.getServer().runOnServer(server -> {
            try {
                var visual = new CubeInterestSettings(1, 1, 128, 2, 4, 128, 8, 16);
                var physics = new CubeInterestSettings(1, 1, 128, 2, 4, 128, 8, 16);
                long ray = NativeCubeSkyCache.CERTIFICATE_BYTES;
                runtime.set(new CubeGeographicRuntime(server, server.getPlayerManager().getPlayerList().getFirst(), directory,
                    generator, palettes, new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 64, 256),
                    32L * 1048576, new CubeResidency.Limits(32 * ray, ray, 64L * 1048576, NativeCubeSkyColumns.WORKING_BYTES, 2, 32, 128),
                    128 * ray, 32, visual, physics, new CubeRoleBudgets(128, 16L * 1048576, 128, 16L * 1048576), 60L * 1000000000));
            } catch (Exception error) { throw new AssertionError("Open actual geographic runtime", error); }
        });
        var source = new AtomicReference<NativeCubeSkyColumns>();
        game.getServer().runOnServer(server -> source.set(runtime.get().sky().source()));
        int top = await(context, CompletableFuture.supplyAsync(() -> {
            try { return source.get().scan(Math.floorDiv(x, 16), Math.floorDiv(z, 16), NativeCubeSkyColumns.WORKING_BYTES)
                .orElseThrow().highestBlockingY(Math.floorMod(x, 16), Math.floorMod(z, 16)); }
            catch (Exception error) { throw new CompletionException(error); }
        }, workers));
        require(top > 8000 && top < 10000, "Mountain target derives from actual generated ray, not a placed platform");
        game.getServer().runOnServer(server -> {
            var player = server.getPlayerManager().getPlayerList().getFirst();
            player.changeGameMode(net.minecraft.world.GameMode.SURVIVAL);
            arrival.set(runtime.get().session().teleport(new CubeWorldSession.Target(x + 0.5, top + 3, z + 0.5, 0, 0)));
        });
        await(context, arrival.get());
        context.waitFor(client -> client.player.isOnGround() && !CubeActorHolds.held(client.player), 2400);
        context.waitFor(client -> CubeSceneRenderer.meshes() > 0 && ClientCubeStreams.state().skyColumns() >= 9, 6000);
        context.runOnClient(client -> {
            require(client.player.getY() > 8000 && client.player.getY() < top + 4 && client.player.isAlive(), "Actual actor stands on high geographic terrain");
            require(CubeWorldAuthority.of(client.world) != null && !client.player.getAbilities().flying && !client.player.noClip,
                "Native survival collision is supported by independent generated physics cubes");
            var metrics = ClientCubeStreams.meshMetrics().orElseThrow();
            require(metrics.certifiedLightBuilds() > 0, "Controller automatically selected resident-ray certified light workers");
            NeptuneMod.LOGGER.info("GEOGRAPHIC ACTOR RENDER PASS: blockX={} blockZ={} surfaceRayY={} actorY={} skyRows={} meshes={} metrics={}",
                x, z, top, client.player.getY(), ClientCubeStreams.state().skyColumns(), CubeSceneRenderer.meshes(), metrics);
        });
        var settled = new AtomicBoolean();
        for (int tick = 0; tick < 2400 && !settled.get(); tick++) {
            game.getServer().runOnServer(server -> {
                var session = runtime.get().session(); var visual = session.interest().metrics(); var sky = session.interest().skyMetrics().orElseThrow();
                settled.set(visual.visibleDesiredCubes() == visual.desiredCubes() && visual.pendingTransfers() == 0
                    && sky.visibleDesiredCubes() == sky.desiredCubes() && sky.pendingTransfers() == 0 && sky.pendingLoads() == 0);
            });
            if (!settled.get()) { context.waitTicks(1); }
        }
        require(settled.get(), "Both bounded visual and sky controllers settle");
        int secondX = x + 32;
        int secondTop = await(context, CompletableFuture.supplyAsync(() -> {
            try { return source.get().scan(Math.floorDiv(secondX, 16), Math.floorDiv(z, 16), NativeCubeSkyColumns.WORKING_BYTES)
                .orElseThrow().highestBlockingY(Math.floorMod(secondX, 16), Math.floorMod(z, 16)); }
            catch (Exception error) { throw new CompletionException(error); }
        }, workers));
        game.getServer().runOnServer(server -> arrival.set(runtime.get().session().teleport(
            new CubeWorldSession.Target(secondX + 0.5, secondTop + 3, z + 0.5, 0, 0))));
        await(context, arrival.get());
        context.waitFor(client -> client.player.isOnGround() && Math.abs(client.player.getX() - secondX - 0.5) < 0.01
            && CubeSceneRenderer.meshes() > 0 && ClientCubeStreams.state().skyColumns() == 9, 6000);
        settled.set(false);
        for (int tick = 0; tick < 2400 && !settled.get(); tick++) {
            game.getServer().runOnServer(server -> {
                var visual = runtime.get().session().interest().metrics(); var sky = runtime.get().session().interest().skyMetrics().orElseThrow();
                settled.set(visual.trackedCubes() == visual.desiredCubes() && visual.visibleDesiredCubes() == visual.desiredCubes()
                    && visual.pendingTransfers() == 0 && sky.trackedCubes() == 9 && sky.visibleDesiredCubes() == 9
                    && sky.pendingTransfers() == 0 && sky.pendingLoads() == 0);
            });
            if (!settled.get()) { context.waitTicks(1); }
        }
        require(settled.get(), "View movement retires old terrain and sky rows before settling new interest");
        game.getServer().runOnServer(server -> {
            var state = runtime.get(); var player = server.getPlayerManager().getPlayerList().getFirst();
            require(player.isOnGround() && player.isAlive() && !CubeActorHolds.held(player), "Server has live survival support at generated mountain");
            require(state.sky().metrics().activeLeases() == 9, "Many vertical cubes share exactly nine horizontal certificate leases");
            require(state.sky().metrics().scans() == 15, "Moving two cubes horizontally reuses three rows and scans only six new footprints");
            NeptuneMod.LOGGER.info("GEOGRAPHIC VIEW MOVE PASS: secondX={} secondSurfaceY={} actorY={} exactScans=15 reusedFootprints=3 activeRows=9", secondX, secondTop, player.getY());
            NeptuneMod.LOGGER.info("GEOGRAPHIC WORLD INTEREST PASS: visual={} physics={} sky={} cache={}", state.session().interest().metrics(),
                state.session().interest().physicsMetrics(), state.session().interest().skyMetrics().orElseThrow(), state.sky().metrics());
            state.session().interest().followPlayer(false);
            player.networkHandler.requestTeleport(0.5, 48, 0.5, 0, 0);
        });
        context.waitFor(client -> client.player.getY() > 40 && client.player.getY() < 80, 1200);
        var detached = new AtomicReference<CompletableFuture<Void>>();
        game.getServer().runOnServer(server -> { runtime.get().session().close(); detached.set(runtime.get().session().closed()); });
        await(context, detached.get());
        game.getServer().runOnServer(server -> {
            try {
                runtime.get().close();
                require(runtime.get().closed() && runtime.get().repository().residencyMetrics().activeLeases() == 0,
                    "World-owned geographic terrain and sky workers physically drain");
            } catch (Exception error) { throw new AssertionError("Drain geographic runtime", error); }
        });
        context.runOnClient(client -> require(ClientCubeStreams.meshMetrics().isEmpty() && CubeSceneRenderer.meshes() == 0
            && ClientCubeStreams.state().skyColumns() == 0 && CubeWorldAuthority.of(client.world) == null,
            "Detach/End retires automatic renderer, sky and actor authority"));
        NeptuneMod.LOGGER.info("GEOGRAPHIC RUNTIME LIFECYCLE PASS: actual model, independent terrain/sky interest, survival actor, automatic certified rendering and owner drain; no default Normal-world selector yet");
    }
    private static <T> T await(ClientGameTestContext context, CompletableFuture<T> future) {
        context.waitFor(client -> future.isDone(), 6000); return future.join();
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
