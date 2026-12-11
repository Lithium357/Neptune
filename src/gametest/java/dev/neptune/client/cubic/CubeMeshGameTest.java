package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeInterestController;
import dev.neptune.cubic.CubeInterestWindow;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.ServerCubeStreams;
import dev.neptune.storage.MemoryBudget;
import dev.neptune.world.cubic.CubePaletteView;
import dev.neptune.world.cubic.NativeCubeRepository;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import dev.neptune.world.cubic.ServerCubeInterest;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.render.BlockRenderLayer;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.LightType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Native textured meshes at their true saved coordinates; reference light, not gameplay lighting acceptance. */
public final class CubeMeshGameTest implements FabricClientGameTest {
    private static final CubePosition HIGH = CubePosition.fromBlock(0, 9048, 0), LOW = CubePosition.fromBlock(0, -10952, 0);
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeRenderSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); client.options.hudHidden = true; });
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-cube-mesh-diagnostic-v1");
        var repository = new AtomicReference<NativeCubeRepository>(); var interest = new AtomicReference<ServerCubeInterest>();
        var closed = new AtomicBoolean(); var gpuBudget = new MemoryBudget(16L * 1048576);
        var lastMeshes = new AtomicReference<List<CubeGpuMesh>>();
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Independent Native Cube Mesh Diagnostic"); creator.setSeed("1313165396");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow()
                .getValue().equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            var ready = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Actual viewer negotiated independent cube delivery");
            game.getServer().runOnServer(server -> {
                try {
                    var directory = Path.of(System.getProperty("neptune.test.project"), "build", "cube-mesh-diagnostics"); Files.createDirectories(directory);
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biomes = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME);
                    var swamp = biomes.getOrThrow(BiomeKeys.SWAMP); var badlands = biomes.getOrThrow(BiomeKeys.BADLANDS);
                    var store = new NativeCubeRepository(Files.createTempDirectory(directory, "mesh-"), definition, 32L * 1048576,
                        new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), palettes,
                        position -> fixture(position, position.y() > 0 ? HIGH : LOW, palettes, position.y() > 0 ? swamp : badlands));
                    repository.set(store);
                    var controller = new ServerCubeInterest(server, server.getPlayerManager().getPlayerList().getFirst(), store, palettes,
                        new CubeInterestSettings(2, 1, 256, 2, 4, 256, 8, 16)); interest.set(controller); controller.move(HIGH, 2, 1);
                } catch (IOException failure) { throw new AssertionError("Create native mesh repository", failure); }
            });
            for (var center : List.of(HIGH, LOW)) {
                if (center.equals(LOW)) { game.getServer().runOnServer(server -> interest.get().move(LOW, 2, 1)); }
                settle(context, game, interest.get());
                game.getServer().runCommand("gamemode spectator @a");
                game.getServer().runCommand("tp @a 10 " + (center.minBlockY() + 24) + " -18 0 30");
                context.waitFor(client -> client.player != null && Math.abs(client.player.getY() - center.minBlockY() - 24) < 0.5, 1200);
                context.waitTicks(5);
                var meshes = new AtomicReference<List<CubeGpuMesh>>();
                var previousRegion = new AtomicReference<CubeRenderRegion>();
                var drawnBefore = new long[1];
                context.runOnClient(client -> {
                    long started = System.nanoTime(); var scene = ClientCubeStreams.state();
                    var snapshotMap = new HashMap<CubePosition, NativeCubeSnapshot>();
                    for (var position : CubeInterestWindow.around(definition, center, 2, 1, 256)) { snapshotMap.put(position, scene.get(position).orElseThrow()); }
                    float[] brightness = new float[Direction.values().length];
                    for (var direction : Direction.values()) { brightness[direction.ordinal()] = client.world.getBrightness(direction, true); }
                    CubeRenderRegion.LightSource referenceLight = position -> new CubeRenderRegion.Light(position.getY() > 0 ? 15 : 7, position.getY() > 0 ? 0 : 3, position.getY() > 0);
                    var region = CubeRenderRegion.capture(definition, center, key -> Optional.ofNullable(snapshotMap.get(key)), referenceLight, brightness);
                    previousRegion.set(region);
                    require(region.getLightLevel(LightType.SKY, new BlockPos(0, center.minBlockY() + 8, 0)) == (center.y() > 0 ? 15 : 7), "Full-Y independent reference light");
                    var corner = new CubePosition(center.x() - 1, center.y() - 1, center.z() - 1);
                    var removed = snapshotMap.remove(corner);
                    try { CubeRenderRegion.capture(definition, center, key -> Optional.ofNullable(snapshotMap.get(key)), referenceLight, brightness); throw new AssertionError("Missing halo must defer geometry"); }
                    catch (CubePaletteView.CubeNotResidentException expected) { require(expected.position().equals(corner), "Missing render support identifies exact cube"); }
                    snapshotMap.put(corner, removed);
                    var floor = new BlockPos(center.minBlockX(), center.minBlockY() + 7, center.minBlockZ());
                    snapshotMap.clear();
                    require(region.getBlockState(floor).isOf(Blocks.STONE), "Captured geometry view remains immutable after its source map changes");
                    try { CubeNativeMesh.build(region, new CubeNativeMesh.Limits(4096, 4096)).close(); throw new AssertionError("Small native mesh allocation must reject oversized geometry"); }
                    catch (RuntimeException expected) { }
                    var built = new ArrayList<CubeGpuMesh>();
                    try {
                        for (var key : List.of(center, new CubePosition(center.x() + 1, center.y(), center.z()))) {
                            var view = CubeRenderRegion.capture(definition, key, scene::get, referenceLight, brightness);
                            try (var mesh = CubeNativeMesh.build(view, CubeNativeMesh.Limits.defaults())) {
                                require(mesh.metrics().vertices() > 0 && mesh.metrics().fluidBlocks() > 0, "Native model and fluid vertices exist");
                                if (key.equals(center)) {
                                    require(mesh.parts().containsKey(BlockRenderLayer.CUTOUT) && mesh.parts().containsKey(BlockRenderLayer.TRANSLUCENT), "Native cutout foliage and translucent fluid/glass layers preserved");
                                }
                                verifyVertices(mesh);
                                if (key.equals(center)) { verifySharedFluidBoundary(mesh); }
                                var insufficient = new MemoryBudget(1);
                                try { new CubeGpuMesh(mesh, insufficient, client.gameRenderer.getCamera().getCameraPos()).close(); throw new AssertionError("GPU admission must reject before allocating beyond budget"); }
                                catch (IllegalArgumentException expected) { require(insufficient.reserved() == 0, "Failed GPU admission retains no reservation"); }
                                built.add(new CubeGpuMesh(mesh, gpuBudget, client.gameRenderer.getCamera().getCameraPos()));
                                NeptuneMod.LOGGER.info("CUBE NATIVE MESH BUILD: key={} metrics={} referenceSky={} elapsedMs={}", key, mesh.metrics(), center.y() > 0 ? 15 : 7, (System.nanoTime() - started) / 1000000.0);
                            }
                        }
                        CubeSceneRenderer.install(built); meshes.set(List.copyOf(built)); drawnBefore[0] = CubeSceneRenderer.frames();
                        lastMeshes.set(List.copyOf(built));
                    } catch (RuntimeException | Error failure) { for (var mesh : built) { mesh.close(); } throw failure; }
                });
                context.waitFor(client -> CubeSceneRenderer.frames() >= drawnBefore[0] + 4, 1200);
                context.takeScreenshot(center.equals(HIGH) ? "neptune-cube-native-high" : "neptune-cube-native-low");
                game.getServer().runCommand("tp @a 12 " + (center.minBlockY() + 24) + " -18 0 30"); context.waitTicks(10);
                context.runOnClient(client -> {
                    require(meshes.get().stream().allMatch(mesh -> mesh.draws() > 0), "Persistent GPU buffers actually drawn");
                    require(meshes.get().stream().anyMatch(mesh -> mesh.resorts() > 0), "Camera movement updates translucent index ordering");
                    require(gpuBudget.reserved() > 0 && gpuBudget.reserved() <= 16L * 1048576, "Owned VBO/IBOs charged within shared GPU budget");
                    NeptuneMod.LOGGER.info("CUBE NATIVE DRAW PASS: cubeY={} actualCameraY={} persistentMeshes=2 drawn/resorted=pass gpuPeakBytes={} fixedReferenceIllumination=true",
                        center.y(), client.gameRenderer.getCamera().getCameraPos().y, gpuBudget.peak());
                });
                if (center.equals(HIGH)) {
                    var held = new AtomicReference<CubeGpuMesh>(); var reload = new AtomicReference<java.util.concurrent.CompletableFuture<Void>>();
                    context.runOnClient(client -> {
                        try (var mesh = CubeNativeMesh.build(previousRegion.get(), CubeNativeMesh.Limits.defaults())) {
                            held.set(new CubeGpuMesh(mesh, gpuBudget, client.gameRenderer.getCamera().getCameraPos()));
                        }
                        reload.set(client.reloadResources());
                    });
                    try {
                        context.waitFor(client -> reload.get().isDone(), 2400); reload.get().join();
                        context.runOnClient(client -> {
                            require(meshes.get().stream().allMatch(CubeGpuMesh::isClosed) && CubeSceneRenderer.meshes() == 0,
                                "Actual resource reload disposes all owned scene GPU buffers");
                            require(gpuBudget.reserved() == held.get().bytes(), "Reload does not pretend to own an uninstalled caller resource");
                            try { CubeSceneRenderer.install(List.of(held.get())); throw new AssertionError("Obsolete resource epoch must reject stale mesh publication"); }
                            catch (IllegalArgumentException expected) { }
                            try { CubeNativeMesh.build(previousRegion.get(), CubeNativeMesh.Limits.defaults()).close(); throw new AssertionError("Stale pre-reload neighborhood must be recaptured"); }
                            catch (IllegalStateException expected) { }
                            held.get().close();
                            require(gpuBudget.reserved() == 0, "Caller releases rejected stale GPU allocation");
                            NeptuneMod.LOGGER.info("CUBE MESH RESOURCE RELOAD PASS: owned buffers closed, held stale GPU install rejected, obsolete render region rejected, all budget credit refunded");
                        });
                    } finally { if (held.get() != null) { context.runOnClient(client -> held.get().close()); } }
                }
                game.getServer().runCommand("tp @a 0 48 0");
            }
            game.getServer().runOnServer(server -> interest.get().move(new CubePosition(LOW.x() + 2, LOW.y(), LOW.z()), 0, 0));
            settle(context, game, interest.get(), 1);
            context.runOnClient(client -> {
                require(ClientCubeStreams.state().active() && ClientCubeStreams.state().metrics().residentCubes() == 1, "Network unload leaves the connection and current session active");
                require(lastMeshes.get().stream().allMatch(CubeGpuMesh::isClosed) && gpuBudget.reserved() == 0 && CubeSceneRenderer.meshes() == 0,
                    "Real Forget support packets invalidate both adjacent meshes and release all VBO/IBO bytes before End");
                NeptuneMod.LOGGER.info("CUBE MESH NETWORK FORGET PASS: active one-cube session, both affected meshes disposed, zero owned GPU bytes before End");
            });
            game.getServer().runOnServer(server -> {
                require(repository.get().generatedCubes() == 150 && repository.get().storageMetrics().cubeCount() == 150, "Only two requested75-cube render-support windows generated");
                interest.get().closeGracefully();
            });
            context.waitFor(client -> interest.get().closed().isDone(), 1200); interest.get().closed().join();
            game.getServer().runOnServer(server -> {
                require(repository.get().residencyMetrics().activeLeases() == 0 && ServerCubeStreams.metrics().chargedPendingBytes() == 0, "Mesh fixture drains all server pins/transfers");
                try { repository.get().close(); closed.set(true); } catch (IOException failure) { throw new AssertionError("Close mesh repository", failure); }
            });
        } finally {
            context.runOnClient(client -> CubeSceneRenderer.clear());
            if (repository.get() != null && !closed.get()) { try { repository.get().close(); } catch (IOException failure) { throw new AssertionError("Final mesh repository cleanup", failure); } }
        }
        context.waitTicks(10);
        require(gpuBudget.reserved() == 0, "Disconnect retains no owned GPU allocation");
        NeptuneMod.LOGGER.info("CUBE NATIVE RENDER LIFECYCLE PASS: actual atlas-model/fluid geometry high/low, one-block halo,75-cube windows, GPU ownership; dynamic lighting and gameplay world remain open");
    }
    private static NativeCubeSnapshot fixture(CubePosition position, CubePosition center, PalettesFactory palettes, RegistryEntry<Biome> biome) {
        require(Math.abs(position.x() - center.x()) <= 2 && Math.abs(position.y() - center.y()) <= 1 && Math.abs(position.z() - center.z()) <= 2, "Only requested render halo cubes generated");
        var biomes = palettes.getBiomeContainer();
        for (int y = 0; y < 4; y++) { for (int z = 0; z < 4; z++) { for (int x = 0; x < 4; x++) { biomes.set(x, y, z, biome); } } }
        var section = new ChunkSection(palettes.getBlockStateContainer(), biomes);
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int px = (position.x() - center.x()) * 16 + x, py = (position.y() - center.y()) * 16 + y, pz = (position.z() - center.z()) * 16 + z;
                    var state = Blocks.AIR.getDefaultState();
                    if (py == 7 && px >= 0 && px <= 20 && pz >= 0 && pz <= 15) { state = Blocks.STONE.getDefaultState(); }
                    if (py == 8 && ((px >= 1 && px <= 5 && pz >= 1 && pz <= 5) || (px >= 14 && px <= 18 && pz >= 3 && pz <= 5))) { state = Blocks.WATER.getDefaultState(); }
                    if (py == 8 && px >= 2 && px <= 5 && pz == 11) { state = Blocks.OAK_SLAB.getDefaultState(); }
                    if (px == 8 && pz == 8 && py == 7) { state = Blocks.GRASS_BLOCK.getDefaultState(); }
                    if (px == 8 && pz == 8 && py == 8) { state = Blocks.SHORT_GRASS.getDefaultState(); }
                    if (px == 10 && pz == 2 && (py == 8 || py == 9)) { state = Blocks.OAK_LOG.getDefaultState(); }
                    if (px >= 9 && px <= 12 && pz >= 1 && pz <= 4 && py == 10) { state = Blocks.OAK_LEAVES.getDefaultState().with(LeavesBlock.PERSISTENT, true); }
                    if (px == 12 && pz == 11 && (py == 8 || py == 9)) { state = Blocks.GLASS.getDefaultState(); }
                    if (!state.isAir()) { section.setBlockState(x, y, z, state); }
                }
            }
        }
        return new NativeCubeSnapshot(position, section);
    }
    private static void verifyVertices(CubeNativeMesh mesh) {
        for (var entry : mesh.parts().entrySet()) {
            var parameters = entry.getValue().buffer.getDrawParameters(); var bytes = mesh.vertexBytes(entry.getKey());
            int stride = parameters.format().getVertexSize();
            require(stride == 32, "Native block position/color/UV/light/normal layout");
            require(bytes.remaining() == stride * parameters.vertexCount(), "Native vertex format/count byte agreement");
            for (int vertex = 0; vertex < parameters.vertexCount(); vertex++) {
                for (int axis = 0; axis < 3; axis++) {
                    float coordinate = bytes.getFloat(vertex * stride + axis * 4);
                    require(Float.isFinite(coordinate) && coordinate >= -1 && coordinate <= 17, "Model/fluid positions stay cube-local, not double translated or packedY");
                }
                for (int uv = 0; uv < 2; uv++) {
                    float coordinate = bytes.getFloat(vertex * stride + 16 + uv * 4);
                    require(Float.isFinite(coordinate) && coordinate >= 0 && coordinate <= 1, "Actual block atlas texture UV range");
                }
            }
        }
    }
    private static void verifySharedFluidBoundary(CubeNativeMesh mesh) {
        var bytes = mesh.vertexBytes(BlockRenderLayer.TRANSLUCENT);
        int sharedFaces = 0;
        for (int start = 0; start < bytes.remaining(); start += 4 * 32) {
            boolean shared = true; float minimumY = Float.POSITIVE_INFINITY, maximumY = Float.NEGATIVE_INFINITY;
            for (int vertex = 0; vertex < 4; vertex++) {
                int offset = start + vertex * 32;
                float x = bytes.getFloat(offset), y = bytes.getFloat(offset + 4), z = bytes.getFloat(offset + 8);
                shared &= x > 15.99f && x <= 16.01f && z >= 3 && z <= 6 && y >= 8 && y <= 9;
                minimumY = Math.min(minimumY, y); maximumY = Math.max(maximumY, y);
            }
            if (shared && maximumY - minimumY > 0.1f) { sharedFaces++; }
        }
        require(sharedFaces == 0, "Native fluid culling removes shared submerged face across cube boundary");
    }
    private static void settle(ClientGameTestContext context, TestSingleplayerContext game, ServerCubeInterest interest) {
        settle(context, game, interest, 75);
    }
    private static void settle(ClientGameTestContext context, TestSingleplayerContext game, ServerCubeInterest interest, int cubes) {
        var settled = new AtomicBoolean();
        for (int tick = 0; tick < 2400 && !settled.get(); tick++) {
            game.getServer().runOnServer(server -> {
                var metrics = interest.metrics(); require(metrics.status() == CubeInterestController.Status.RUNNING, "Live render interest: " + metrics);
                settled.set(metrics.visibleDesiredCubes() == cubes && metrics.trackedCubes() == cubes && metrics.pendingLoads() == 0 && metrics.pendingTransfers() == 0 && metrics.queuedCompletions() == 0);
            });
            if (!settled.get()) { context.waitTicks(1); }
        }
        require(settled.get(), "Actual requested render neighborhood arrives: " + cubes);
    }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
