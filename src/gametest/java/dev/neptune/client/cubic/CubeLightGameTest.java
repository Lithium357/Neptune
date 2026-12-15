package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubeInterestWindow;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.lighting.CubeLightEngine;
import dev.neptune.lighting.CubeLightEnvelope;
import dev.neptune.world.cubic.CubePaletteView;
import dev.neptune.world.cubic.NativeCubeLightInput;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.LightType;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettesFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Native stored-light oracle plus true signed-coordinate numeric lighting and renderer input. */
public final class CubeLightGameTest implements FabricClientGameTest {
    private static final long BUDGET = 8L * 1048576;
    private static final CubeLightEngine.Bounds REFERENCE = new CubeLightEngine.Bounds(32, 64, 32, 48, 48, 48);
    private record Captured(NativeCubeLightInput.Prepared input, Map<CubePosition, NativeCubeSnapshot> snapshots, long fixtureNanos, long prepareNanos) { }
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeLightSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        var worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1),
            job -> { var thread = new Thread(job, "neptune-light-proof"); thread.setDaemon(true); return thread; }, new ThreadPoolExecutor.AbortPolicy());
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-light-proof-v1");
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Native Independent Lighting Proof"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                for (int y = 64; y < 112; y++) { for (int z = 32; z < 80; z++) { for (int x = 32; x < 80; x++) {
                    var state = fixture(x, y, z); if (!state.isAir()) { require(world.setBlockState(new BlockPos(x, y, z), state, Block.NOTIFY_ALL), "Place native light fixture"); }
                } } }
            });
            context.waitTicks(40);
            var settled = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !settled.get(); tick++) {
                game.getServer().runOnServer(server -> settled.set(!server.getOverworld().getChunkManager().getLightingProvider().hasUpdates()
                    && server.getOverworld().getLightLevel(LightType.BLOCK, new BlockPos(39, 69, 39)) == 15));
                if (!settled.get()) { context.waitTicks(1); }
            }
            require(settled.get(), "Native stored light finishes fixture updates");
            var nativeInput = new AtomicReference<CubeLightEngine.Input>();
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld(); long started = System.nanoTime();
                var boundary = CubeLightEngine.Boundary.capture(REFERENCE,
                    (x, y, z) -> world.getLightLevel(LightType.SKY, new BlockPos(x, y, z)),
                    (x, y, z) -> world.getLightLevel(LightType.BLOCK, new BlockPos(x, y, z)));
                nativeInput.set(NativeCubeLightInput.capture(world, REFERENCE, boundary, 1, BUDGET));
                NeptuneMod.LOGGER.info("CUBE NATIVE LIGHT CAPTURE: cells={}, hostNanos={}, logicalWorkingBytes={}", REFERENCE.cells(), System.nanoTime() - started, nativeInput.get().workingBytes());
            });
            var reference = solve(context, worker, nativeInput.get());
            game.getServer().runOnServer(server -> {
                compareNative(server.getOverworld(), reference);
                NeptuneMod.LOGGER.info("CUBE NATIVE LIGHT ORACLE PASS: {} actual SKY and BLOCK samples, optics include roofs/leaves/glass/water/complementary slabs/opaque emitters; {}", 2 * REFERENCE.cells(), reference.metrics());
            });
            for (int elevation : new int[]{9048, -10952}) {
                var center = CubePosition.fromBlock(0, elevation, 0); int shiftY = center.minBlockY() - 80;
                var captured = new AtomicReference<Captured>();
                game.getServer().runOnServer(server -> {
                    long started = System.nanoTime(); var world = server.getOverworld();
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biome = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS);
                    var snapshots = new HashMap<CubePosition, NativeCubeSnapshot>();
                    for (var cube : CubeInterestWindow.around(definition, center, 2, 2, 125)) {
                        var biomes = palettes.getBiomeContainer();
                        for (int y = 0; y < 4; y++) { for (int z = 0; z < 4; z++) { for (int x = 0; x < 4; x++) { biomes.set(x, y, z, biome); } } }
                        var section = new ChunkSection(palettes.getBlockStateContainer(), biomes);
                        for (int y = 0; y < 16; y++) { for (int z = 0; z < 16; z++) { for (int x = 0; x < 16; x++) {
                            var state = fixture(cube.minBlockX() + x + 48, cube.minBlockY() + y - shiftY, cube.minBlockZ() + z + 48);
                            if (!state.isAir()) { section.setBlockState(x, y, z, state); }
                        } } }
                        snapshots.put(cube, new NativeCubeSnapshot(cube, section));
                    }
                    var frozen = Map.copyOf(snapshots);
                    var bounds = new CubeLightEngine.Bounds(-16, 64 + shiftY, -16, 48, 48, 48);
                    var boundary = CubeLightEngine.Boundary.capture(bounds,
                        (x, y, z) -> world.getLightLevel(LightType.SKY, new BlockPos(x + 48, y - shiftY, z + 48)),
                        (x, y, z) -> world.getLightLevel(LightType.BLOCK, new BlockPos(x + 48, y - shiftY, z + 48)));
                    long prepareStarted = System.nanoTime();
                    var input = NativeCubeLightInput.prepare(definition, bounds, snapshots, boundary, elevation > 0 ? 2 : 3, BUDGET);
                    long prepareNanos = System.nanoTime() - prepareStarted;
                    expectRejected(() -> NativeCubeLightInput.prepare(definition, bounds, snapshots, boundary, 2, input.workingBytes() - 1),
                        "Frozen snapshot ownership is included in light budget admission");
                    snapshots.remove(center);
                    expectRejected(() -> NativeCubeLightInput.prepare(definition, bounds, snapshots, boundary, 2, BUDGET), "Missing light support is rejected during owner preparation");
                    snapshots.put(center, frozen.get(center));
                    snapshots.put(center, frozen.values().stream().filter(value -> !value.position().equals(center)).findFirst().orElseThrow());
                    expectRejected(() -> NativeCubeLightInput.prepare(definition, bounds, snapshots, boundary, 2, BUDGET), "Mismatched light support identity is rejected");
                    snapshots.clear();
                    captured.set(new Captured(input, frozen, System.nanoTime() - started, prepareNanos));
                });
                var solved = solvePrepared(context, worker, captured.get().input(), game);
                var field = solved.field();
                for (int y = 64; y < 112; y++) { for (int z = 32; z < 80; z++) { for (int x = 32; x < 80; x++) {
                    require(field.sky(x - 48, y + shiftY, z - 48) == reference.sky(x, y, z)
                        && field.block(x - 48, y + shiftY, z - 48) == reference.block(x, y, z), "Signed cube lighting matches exact native-oracle geometry");
                } } }
                var core = new CubeLightEngine.Bounds(-1, center.minBlockY() - 1, -1, 18, 18, 18);
                var certifiedBounds = new CubeLightEngine.Bounds(-15, center.minBlockY() - 15, -15, 46, 46, 46);
                var certified = new AtomicReference<NativeCubeLightInput.PreparedCertified>();
                game.getServer().runOnServer(server -> {
                    var world = server.getOverworld();
                    var lower = CubeLightEngine.Boundary.capture(certifiedBounds,
                        (x, y, z) -> y == certifiedBounds.y() + certifiedBounds.height() ? world.getLightLevel(LightType.SKY, new BlockPos(x + 48, y - shiftY, z + 48)) : 0,
                        (x, y, z) -> y == certifiedBounds.y() + certifiedBounds.height() ? world.getLightLevel(LightType.BLOCK, new BlockPos(x + 48, y - shiftY, z + 48)) : 0);
                    var upper = CubeLightEngine.Boundary.capture(certifiedBounds,
                        (x, y, z) -> y == certifiedBounds.y() + certifiedBounds.height() ? world.getLightLevel(LightType.SKY, new BlockPos(x + 48, y - shiftY, z + 48)) : 15,
                        (x, y, z) -> y == certifiedBounds.y() + certifiedBounds.height() ? world.getLightLevel(LightType.BLOCK, new BlockPos(x + 48, y - shiftY, z + 48)) : 15);
                    certified.set(NativeCubeLightInput.prepareCertified(definition, certifiedBounds, core, captured.get().snapshots(),
                        new CubeLightEnvelope.Exterior(lower, upper), elevation > 0 ? 5 : 6, BUDGET));
                    require(certified.get().supportCubes() == 27, "46-cubed optics plus material halo freezes only27 native cubes");
                    expectRejected(() -> NativeCubeLightInput.prepareCertified(definition, certifiedBounds, core, captured.get().snapshots(),
                        new CubeLightEnvelope.Exterior(lower, upper), 5, certified.get().workingBytes() - 1), "Certified solves retain numeric and frozen palette charges");
                });
                var certifiedFuture = CompletableFuture.supplyAsync(() -> certified.get().solve(), worker);
                context.waitFor(client -> certifiedFuture.isDone(), 1200);
                var certifiedResult = certifiedFuture.join(); var certifiedField = certifiedResult.result().field().orElseThrow();
                for (int y = 0; y < 18; y++) { for (int z = -1; z <= 16; z++) { for (int x = -1; x <= 16; x++) {
                    int wy = core.y() + y;
                    require(certifiedField.sky(x, wy, z) == reference.sky(x + 48, wy - shiftY, z + 48)
                        && certifiedField.block(x, wy, z) == reference.block(x + 48, wy - shiftY, z + 48), "Certified signed interior equals actual native stored light with five unknown exterior faces");
                } } }
                NeptuneMod.LOGGER.info("CUBE CERTIFIED NATIVE LIGHT PASS: Y={}, samples={}, ownerFrozenCubes={}, workerCaptureNanos={}, result={}",
                    elevation, 2 * core.cells(), certified.get().supportCubes(), certifiedResult.captureNanos(), certifiedResult.result());
                context.runOnClient(client -> {
                    float[] shade = new float[6]; java.util.Arrays.fill(shade, 1);
                    var render = CubeRenderRegion.capture(definition, center, cube -> Optional.ofNullable(captured.get().snapshots().get(cube)), CubeRenderRegion.lightField(certifiedField), shade);
                    for (int y = center.minBlockY() - 1; y <= center.minBlockY() + 16; y++) {
                        for (int z = -1; z <= 16; z++) { for (int x = -1; x <= 16; x++) {
                            var position = new BlockPos(x, y, z);
                            require(render.getLightLevel(LightType.SKY, position) == field.sky(x, y, z)
                                && render.getLightLevel(LightType.BLOCK, position) == field.block(x, y, z), "Actual native mesh view consumes computed full-Y light data");
                        } }
                    }
                    try (var mesh = CubeNativeMesh.build(render, CubeNativeMesh.Limits.defaults())) {
                        require(mesh.metrics().vertices() > 0 && mesh.metrics().fluidBlocks() > 0, "Native textured block/fluid geometry builds using computed lighting at true cube elevation");
                        int minimumSky = 240, maximumSky = 0, maximumBlock = 0;
                        for (var entry : mesh.parts().entrySet()) {
                            var parameters = entry.getValue().buffer.getDrawParameters(); var bytes = mesh.vertexBytes(entry.getKey());
                            require(parameters.format().getVertexSize() == 32, "Verified native block/fluid lightmap vertex layout");
                            for (int vertex = 0; vertex < parameters.vertexCount(); vertex++) {
                                int block = bytes.getShort(vertex * 32 + 24) & 65535, sky = bytes.getShort(vertex * 32 + 26) & 65535;
                                require(block <= 240 && sky <= 240, "Native packed vertex lighting stays in the actual0..240 lightmap range");
                                minimumSky = Math.min(minimumSky, sky); maximumSky = Math.max(maximumSky, sky); maximumBlock = Math.max(maximumBlock, block);
                            }
                        }
                        require(minimumSky < maximumSky && maximumBlock > 0, "Computed shadows and emission reach actual native vertex lightmap data");
                        NeptuneMod.LOGGER.info("CUBE SIGNED LIGHT MESH PASS: Y={}, light={}, fixtureNanos={}, ownerPrepareNanos={}, workerCaptureNanos={}, totalWorkingBytes={}, supportCubes={}, mesh={}",
                            elevation, field.metrics(), captured.get().fixtureNanos(), captured.get().prepareNanos(), solved.captureNanos(), solved.workingBytes(), solved.supportCubes(), mesh.metrics());
                        NeptuneMod.LOGGER.info("CUBE VERTEX LIGHT DATA PASS: Y={}, skyRange={}..{}, maximumBlock={}", elevation, minimumSky, maximumSky, maximumBlock);
                    }
                });
            }
            game.getServer().runOnServer(server -> require(server.getOverworld().setBlockState(new BlockPos(60, 85, 60), Blocks.AIR.getDefaultState(), Block.NOTIFY_ALL),
                "Remove actual opaque emitter, changing both emission and skylight cutoff"));
            context.waitTicks(40); settled.set(false);
            for (int tick = 0; tick < 1200 && !settled.get(); tick++) {
                game.getServer().runOnServer(server -> settled.set(!server.getOverworld().getChunkManager().getLightingProvider().hasUpdates()
                    && server.getOverworld().getLightLevel(LightType.BLOCK, new BlockPos(60, 85, 60)) == 0));
                if (!settled.get()) { context.waitTicks(1); }
            }
            require(settled.get(), "Native emitter removal and darkening settle");
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                var boundary = CubeLightEngine.Boundary.capture(REFERENCE,
                    (x, y, z) -> world.getLightLevel(LightType.SKY, new BlockPos(x, y, z)),
                    (x, y, z) -> world.getLightLevel(LightType.BLOCK, new BlockPos(x, y, z)));
                nativeInput.set(NativeCubeLightInput.capture(world, REFERENCE, boundary, 4, BUDGET));
            });
            var edited = solve(context, worker, nativeInput.get());
            game.getServer().runOnServer(server -> compareNative(server.getOverworld(), edited));
            require(reference.block(60, 85, 60) == 15 && edited.block(60, 85, 60) == 0 && reference.sourceVersion() == 1 && edited.sourceVersion() == 4,
                "Recomputed light darkens after removal without mutating prior version");
            NeptuneMod.LOGGER.info("CUBE LIGHT EDIT RECOMPUTE PASS: another{} actual stored light comparisons after emission/opacity removal; old/new source versions1/4; {}", 2 * REFERENCE.cells(), edited.metrics());
        } finally {
            worker.shutdownNow();
            try { require(worker.awaitTermination(5, TimeUnit.SECONDS), "Bounded light proof worker stops"); }
            catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new AssertionError(failure); }
        }
    }
    private static CubeLightEngine.Field solve(ClientGameTestContext context, ThreadPoolExecutor worker, CubeLightEngine.Input input) {
        var future = CompletableFuture.supplyAsync(() -> {
            require(Thread.currentThread().getName().equals("neptune-light-proof"), "Numeric light solve runs on its bounded worker");
            return CubeLightEngine.solve(input, BUDGET);
        }, worker);
        context.waitFor(client -> future.isDone(), 1200); return future.join();
    }
    private static NativeCubeLightInput.Solved solvePrepared(ClientGameTestContext context, ThreadPoolExecutor worker,
        NativeCubeLightInput.Prepared input, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext game) {
        var entered = new java.util.concurrent.CountDownLatch(1); var release = new java.util.concurrent.CountDownLatch(1);
        var future = CompletableFuture.supplyAsync(() -> {
            require(Thread.currentThread().getName().equals("neptune-light-proof"), "Frozen native optics and numeric solve execute on bounded worker");
            entered.countDown();
            try { require(release.await(10, TimeUnit.SECONDS), "Owner releases light worker delay"); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
            return input.solve();
        }, worker);
        try {
            context.waitFor(client -> entered.getCount() == 0, 1200);
            var before = new java.util.concurrent.atomic.AtomicLong();
            game.getServer().runOnServer(server -> before.set(server.getOverworld().getTime()));
            context.waitTicks(5);
            game.getServer().runOnServer(server -> require(server.getOverworld().getTime() > before.get(), "Native world ticks while lighting waits on its worker"));
            require(!future.isDone(), "Worker delay does not force owner completion");
        } finally { release.countDown(); }
        context.waitFor(client -> future.isDone(), 1200);
        return future.join();
    }
    private static void expectRejected(Runnable operation, String message) {
        try { operation.run(); }
        catch (IllegalArgumentException | CubePaletteView.CubeNotResidentException expected) { return; }
        throw new AssertionError(message);
    }
    private static void compareNative(net.minecraft.server.world.ServerWorld world, CubeLightEngine.Field field) {
        for (int y = 64; y < 112; y++) { for (int z = 32; z < 80; z++) { for (int x = 32; x < 80; x++) {
            int sky = world.getLightLevel(LightType.SKY, new BlockPos(x, y, z)), block = world.getLightLevel(LightType.BLOCK, new BlockPos(x, y, z));
            require(field.sky(x, y, z) == sky && field.block(x, y, z) == block,
                "Exact stored native light at " + new BlockPos(x, y, z) + ": computed=" + field.sky(x, y, z) + "/" + field.block(x, y, z) + ", native=" + sky + "/" + block);
        } } }
    }
    private static BlockState fixture(int x, int y, int z) {
        if (x >= 52 && x <= 58 && z >= 53 && z <= 59 && y >= 86 && y <= 93) {
            if (y == 86 || x == 52 || x == 58 || z == 53 || z == 59) { return Blocks.STONE.getDefaultState(); }
            if (y <= 92) { return Blocks.WATER.getDefaultState(); }
        }
        if (x >= 40 && x <= 44 && z >= 40 && z <= 44 && y == 82) { return Blocks.STONE.getDefaultState(); }
        if (x >= 50 && x <= 56 && z >= 50 && z <= 56 && y == 84) { return Blocks.OAK_LEAVES.getDefaultState().with(LeavesBlock.PERSISTENT, true); }
        if (x >= 40 && x <= 42 && z >= 50 && z <= 52 && y == 78) { return Blocks.GLASS.getDefaultState(); }
        if (x >= 51 && x <= 57 && z >= 37 && z <= 43 && y >= 67 && y <= 75) {
            if (y == 67 || x == 51 || x == 57 || z == 37 || z == 43) { return Blocks.STONE.getDefaultState(); }
            if (y <= 74) { return Blocks.WATER.getDefaultState(); }
        }
        if (x == 39 && y == 69 && z == 39 || x == 60 && y == 85 && z == 60 || x == 46 && y == 75 && z == 50) { return Blocks.GLOWSTONE.getDefaultState(); }
        if (x == 46 && y == 64 && z == 44) { return Blocks.STONE.getDefaultState(); }
        if (x == 46 && y == 65 && z == 44) { return Blocks.TORCH.getDefaultState(); }
        if (y == 75 && z == 50 && (x == 47 || x == 48)) { return Blocks.STONE_SLAB.getDefaultState().with(SlabBlock.TYPE, x == 47 ? SlabType.BOTTOM : SlabType.TOP); }
        return Blocks.AIR.getDefaultState();
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
