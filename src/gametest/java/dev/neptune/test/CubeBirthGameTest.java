package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.client.cubic.CubeSceneRenderer;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import java.util.concurrent.atomic.AtomicBoolean;

/** User-facing preset creation with no manually constructed source, repository, runtime, spawn, or renderer. */
public final class CubeBirthGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeBirthSmoke") && !Boolean.getBoolean("neptune.test.cubeEditSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        TestWorldSave save;
        double[] original = new double[3];
        net.minecraft.util.math.BlockPos[] edited = new net.minecraft.util.math.BlockPos[1];
        CubeQuitWriteChecks[] quit = new CubeQuitWriteChecks[1];
        CubeSurvivalInputChecks.Recovery[] recovery = new CubeSurvivalInputChecks.Recovery[1];
        CubeSurvivalQuitChecks[] survivalQuit = new CubeSurvivalQuitChecks[1];
        CubeItemChecks.Proof[] itemProof = new CubeItemChecks.Proof[1];
        CubeMiningChecks.Proof[] miningProof = new CubeMiningChecks.Proof[1];
        CubeForestChecks.Proof[] forestProof = new CubeForestChecks.Proof[1];
        CubeInventoryIoGate.Hold[] inventoryQuit = new CubeInventoryIoGate.Hold[1];
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Automatic Cubic Birth"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.SURVIVAL);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.of("neptune", "cubic"))).findFirst().orElseThrow());
        }).create()) {
            save = game.getWorldSave();
            settle(context, game);
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld(); var player = server.getPlayerManager().getPlayerList().getFirst();
                var repository = CubeSavedBootstrap.repository(server).orElseThrow(); var definition = repository.definition();
                require(world.getChunkManager().getChunkGenerator() instanceof CubeHostChunkGenerator && world.getBottomY() == -64 && world.getHeight() == 384,
                    "Native host is independent of the full cubic build domain");
                require(definition.minimumY() == -12288 && definition.height() == 24576 && definition.seaLevel() == 48,
                    "New world retains the full amended geographic vertical target");
                require(player.isOnGround() && player.isAlive() && !player.getAbilities().flying && !player.noClip && !CubeActorHolds.held(player),
                    "New survival actor starts on actual independent terrain after readiness fences");
                var below = player.getBlockPos().down();
                require(!repository.view().getBlockState(below).isAir() && repository.view().getFluidState(below).isEmpty(), "Generated spawn provides dry solid support");
                require(world.getChunk(below).getBlockState(below).isAir(), "No native flat platform supplies the observed survival ground");
                var preparation = CubeSavedBootstrap.spawnPreparation(server).orElseThrow();
                require(preparation.initialTicketBypasses() > 0 && preparation.preservedEntityWaits() > 0 && preparation.closed(), "New actors use independent pre-actor support and native entity readiness");
                try {
                    var saved = CubeBootstrapSelection.read(server.getSavePath(WorldSavePath.ROOT)).orElseThrow();
                    require(saved.definition().equals(definition) && saved.geography().landscapeSpacing() == 256, "New source settings/identity persist automatically at regional foundation spacing");
                } catch (Exception error) { throw new AssertionError(error); }
                original[0] = player.getX(); original[1] = player.getY(); original[2] = player.getZ();
                NeptuneMod.LOGGER.info("CUBIC NEW WORLD BIRTH PASS: actor=[{},{},{}] definition={} sourceRecords={} preparation={} visual={} physics={}",
                    player.getX(), player.getY(), player.getZ(), definition, repository.storageMetrics(), preparation,
                    CubeSavedBootstrap.session(server).orElseThrow().interest().metrics(), CubeSavedBootstrap.session(server).orElseThrow().interest().physicsMetrics());
            });
            context.runOnClient(client -> require(CubeWorldAuthority.of(client.world) != null && CubeSceneRenderer.meshes() > 0
                && ClientCubeStreams.meshMetrics().orElseThrow().certifiedLightBuilds() > 0, "New-world selection automatically starts geographic renderer and collision authority"));
            if (Boolean.getBoolean("neptune.test.cubeWalkSmoke")) { CubeWalkChecks.verify(context, game, original); }
            if (Boolean.getBoolean("neptune.test.cubeTreeSmoke")) { forestProof[0] = CubeForestChecks.beforeQuit(context, game); settle(context, game); }
            if (Boolean.getBoolean("neptune.test.cubeMiningSmoke")) { CubeResourceChecks.atSpawn(context, game); settle(context, game); }
            if (Boolean.getBoolean("neptune.test.cubeInventorySmoke")) { CubeAsyncInventoryChecks.verify(context, game); settle(context, game); }
            if (Boolean.getBoolean("neptune.test.cubeItemSmoke")) { CubeItemChecks.prepareCornerTravel(context, game); settle(context, game); }
            var highRay = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<java.util.Optional<RefreshingCubeCache.Lease<NativeCubeSkyColumns.Certificate>>>>();
            int highX = -48216, highZ = 74664;
            game.getServer().runOnServer(server -> highRay.set(CubeSavedBootstrap.sky(server).orElseThrow().acquire(Math.floorDiv(highX, 16), Math.floorDiv(highZ, 16))));
            context.waitFor(client -> highRay.get().isDone(), 6000);
            int highY;
            try (var ray = highRay.get().join().orElseThrow()) { highY = ray.value().highestBlockingY(Math.floorMod(highX, 16), Math.floorMod(highZ, 16)); }
            require(highY > 8000 && highY < 10000, "High terrain probe is from actual born-world geography");
            var travel = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<CubeWorldSession.Target>>();
            game.getServer().runOnServer(server -> travel.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(new CubeWorldSession.Target(highX + 0.5, highY + 2, highZ + 0.5, 0, 0))));
            context.waitFor(client -> travel.get().isDone(), 6000); travel.get().join();
            settle(context, game);
            if (forestProof[0] != null) { forestProof[0] = CubeForestChecks.atHigh(context, game, forestProof[0]); }
            if (Boolean.getBoolean("neptune.test.cubeItemSmoke")) { itemProof[0] = CubeItemChecks.beforeQuit(context, game); }
            if (Boolean.getBoolean("neptune.test.cubeMiningSmoke")) { miningProof[0] = CubeMiningChecks.beforeQuit(context, game); }
            if (Boolean.getBoolean("neptune.test.cubeEditSmoke")) {
                edited[0] = CubeLiveEditChecks.verify(context, game);
                CubeCreativeInputChecks.verify(context, game, edited[0]);
                if (Boolean.getBoolean("neptune.test.cubeSurvivalSmoke")) { recovery[0] = CubeSurvivalInputChecks.beforeQuit(context, game, edited[0]); }
            }
            game.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                require(player.getY() > 8000 && player.isAlive() && player.isOnGround() && !player.getAbilities().flying,
                    "Born world has actual survival support beyond native host height");
                NeptuneMod.LOGGER.info("CUBIC BIRTH EXTENDED HEIGHT PASS: actorY={} nativeHostTop={} engineTop={}", player.getY(), server.getOverworld().getTopYInclusive(),
                    CubeSavedBootstrap.repository(server).orElseThrow().definition().maxYInclusive());
                travel.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(new CubeWorldSession.Target(original[0], original[1], original[2], 0, 0)));
            });
            context.waitFor(client -> travel.get().isDone(), 6000); travel.get().join();
            settle(context, game);
            if (Boolean.getBoolean("neptune.test.cubeEditSmoke") && recovery[0] == null) { quit[0] = CubeQuitWriteChecks.arm(context, game); }
            if (Boolean.getBoolean("neptune.test.cubeInventorySmoke")) { inventoryQuit[0] = CubeAsyncInventoryChecks.armQuit(context, game); }
        } finally {
            if (quit[0] != null) { quit[0].close(); }
            if (inventoryQuit[0] != null) { inventoryQuit[0].close(); }
        }
        var quitBlock = quit[0] == null ? null : quit[0].verifyClosed();
        if (inventoryQuit[0] != null) { CubeAsyncInventoryChecks.verifyQuit(inventoryQuit[0]); }
        context.waitTicks(10);
        try (var reopened = save.open()) {
            settle(context, reopened);
            if (forestProof[0] != null) { CubeForestChecks.recover(context, reopened, forestProof[0]); }
            if (recovery[0] != null) { CubeSurvivalInputChecks.recover(context, reopened, recovery[0]); }
            if (quitBlock != null) {
                context.runOnClient(client -> require(client.world.getBlockState(quitBlock).isOf(net.minecraft.block.Blocks.GOLD_BLOCK), "Client restores actual edit committed during quit"));
                reopened.getServer().runOnServer(server -> require(server.getOverworld().getBlockState(quitBlock).isOf(net.minecraft.block.Blocks.GOLD_BLOCK), "Server restores actual edit committed during quit"));
                NeptuneMod.LOGGER.info("CUBIC QUIT-WRITE REOPEN PASS: {} restored on server/client after actual quit with pending IO", quitBlock);
            }
            if (edited[0] != null) {
                var restored = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<CubeResidency.Lease<NativeCubeSnapshot>>>();
                var pos = edited[0];
                reopened.getServer().runOnServer(server -> restored.set(CubeSavedBootstrap.repository(server).orElseThrow().acquire(CubePosition.fromBlock(pos.getX(), pos.getY(), pos.getZ()))));
                context.waitFor(client -> restored.get().isDone(), 2400);
                try (var lease = restored.get().join()) {
                    require(lease.value().blockState(Math.floorMod(pos.getX(), 16), Math.floorMod(pos.getY(), 16), Math.floorMod(pos.getZ(), 16)).isOf(net.minecraft.block.Blocks.GLOWSTONE), "Actual edited cube survives world save/quit/reopen");
                    var placed = pos.west();
                    require(lease.value().blockState(Math.floorMod(placed.getX(), 16), Math.floorMod(placed.getY(), 16), Math.floorMod(placed.getZ(), 16)).isOf(net.minecraft.block.Blocks.STONE), "Native creative input placement survives world save/quit/reopen");
                }
                NeptuneMod.LOGGER.info("CUBIC EDIT SAVE/REOPEN PASS: high full-int position={} exact glowstone survived", pos);
            }
            reopened.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                require(Math.abs(player.getX() - original[0]) < 0.001 && Math.abs(player.getY() - original[1]) < 0.001
                    && Math.abs(player.getZ() - original[2]) < 0.001, "Automatically born world reopens at exact saved dry spawn");
                var store = CubeSavedBootstrap.repository(server).orElseThrow();
                require(store.diskLoads() > 0 && store.generatedCubes() == 0, "Born source reopens requested cubes from disk without reinitializing terrain");
                NeptuneMod.LOGGER.info("CUBIC BIRTH SAVE/REOPEN PASS: actorY={} diskLoads={} generated={} source={}", player.getY(), store.diskLoads(), store.generatedCubes(), store.definition());
            });
            if (recovery[0] != null) { survivalQuit[0] = CubeSurvivalQuitChecks.arm(context, reopened); }
            if (itemProof[0] != null) { CubeItemChecks.recover(context, reopened, itemProof[0]); }
            if (miningProof[0] != null) { CubeMiningChecks.recover(context, reopened, miningProof[0]); }
        } finally {
            if (survivalQuit[0] != null) { survivalQuit[0].close(); }
        }
        context.waitTicks(10);
        if (survivalQuit[0] != null) {
            var paid = survivalQuit[0].verifyClosed();
            try (var again = save.open()) { settle(context, again); CubeSurvivalQuitChecks.verifyReopened(context, again, paid); }
            context.waitTicks(10);
        }
        if (itemProof[0] != null) {
            try (var again = save.open()) { settle(context, again); CubeItemChecks.noReplay(context, again); }
            context.waitTicks(10);
        }
        if (miningProof[0] != null) {
            try (var again = save.open()) { settle(context, again); CubeMiningChecks.noReplay(again, miningProof[0]); }
            context.waitTicks(10);
        }
    }
    private static void settle(ClientGameTestContext context, TestSingleplayerContext game) {
        var live = new AtomicBoolean();
        for (int tick = 0; tick < 6000 && !live.get(); tick++) {
            game.getServer().runOnServer(server -> live.set(CubeSavedBootstrap.session(server).map(scene -> scene.phase() == CubeActorTransition.Phase.LIVE).orElse(false)));
            if (!live.get()) { context.waitTicks(1); }
        }
        require(live.get(), "Automatic first-time/saved geographic actor reaches live phase");
        context.waitFor(client -> client.player.isOnGround() && CubeSceneRenderer.meshes() > 0 && ClientCubeStreams.state().skyColumns() > 0, 6000);
    }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
