package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.compute.*;
import dev.neptune.config.ComputeOptions;
import dev.neptune.cubic.*;
import dev.neptune.geography.*;
import dev.neptune.glaciation.*;
import dev.neptune.landscape.*;
import dev.neptune.lighting.CubeLightEngine;
import dev.neptune.lighting.CubeLightEnvelope;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.PalettesFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Real geographic palettes, native registries, bounded cube volumes and actual durable repository reopen. */
public final class CubeGeographyGameTest implements FabricClientGameTest {
    private record Model(ComputeBackend gpu, CpuBackend cpu, RegionalTerrainStore selected, RegionalTerrainStore reference,
                         GeographicTerrain terrain, GeographicTerrain cpuTerrain, int[] high, int[] deep) implements AutoCloseable {
        @Override public void close() throws Exception {
            try { selected.close(); } finally { try { reference.close(); } finally { gpu.close(); cpu.close(); } }
        }
    }
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeGeographySmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        var workers = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2),
            job -> { var thread = new Thread(job, "neptune-geographic-cube-proof"); thread.setDaemon(true); return thread; }, new ThreadPoolExecutor.AbortPolicy());
        Model model = null;
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Geographic Cube Source"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            Path root = Path.of(System.getProperty("neptune.test.project"), "build", "geographic-cube-diagnostics");
            try { Files.createDirectories(root); root = Files.createTempDirectory(root, "native-"); } catch (java.io.IOException error) { throw new AssertionError(error); }
            Path output = root;
            model = await(context, CompletableFuture.supplyAsync(() -> { try { return open(output); } catch (Exception error) { throw new CompletionException(error); } }, workers));
            Model ready = model; var selected = new AtomicReference<NativeGeographicCubeGenerator>(); var reference = new AtomicReference<NativeGeographicCubeGenerator>();
            var palettes = new AtomicReference<PalettesFactory>();
            game.getServer().runOnServer(server -> {
                palettes.set(PalettesFactory.fromRegistryManager(server.getRegistryManager()));
                selected.set(new NativeGeographicCubeGenerator(ready.terrain(), palettes.get(), server.getRegistryManager()));
                reference.set(new NativeGeographicCubeGenerator(ready.cpuTerrain(), palettes.get(), server.getRegistryManager()));
                require(selected.get().definition().equals(reference.get().definition()), "Backend identity does not change geographic cube identity");
            });
            await(context, CompletableFuture.supplyAsync(() -> {
                try { verify(output, ready, palettes.get(), selected.get(), reference.get()); return true; }
                catch (Exception error) { throw new CompletionException(error); }
            }, workers));
        } finally {
            if (model != null) { try { model.close(); } catch (Exception error) { throw new AssertionError("Close geographic model", error); } }
            workers.shutdown();
            try { require(workers.awaitTermination(10, TimeUnit.SECONDS), "Geographic proof worker drains"); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
        }
        context.waitTicks(10);
    }
    private static Model open(Path root) throws Exception {
        var gpu = ComputeSelection.open(new ComputeOptions("auto", 0, ComputeOptions.DEFAULT_BUDGET), NeptuneMod.LOGGER::info); var cpu = new CpuBackend();
        RegionalTerrainStore selected = null, reference = null;
        try {
            var plan = GeographicPlan.create(GenerationSettings.cubicDefaults(1313165396));
            var landscape = LandscapeStore.open(root.resolve("landscape.npl.gz"), plan, 512, gpu);
            var glaciers = GlacialStore.open(root.resolve("glaciers.npi.gz"), landscape);
            selected = new RegionalTerrainStore(root.resolve("selected-regional"), landscape, RegionalSettings.defaults(), gpu);
            reference = new RegionalTerrainStore(root.resolve("reference-regional"), landscape, RegionalSettings.defaults(), cpu);
            var terrain = new GeographicTerrain(landscape, glaciers, selected, gpu, SurfaceSettings.defaults(), GeographicTerrain.Limits.defaults());
            var cpuTerrain = new GeographicTerrain(landscape, glaciers, reference, cpu, SurfaceSettings.defaults(), GeographicTerrain.Limits.defaults());
            var search = new GridRequest(-124000, -124000, 1024, 243, 243); int[] values = gpu.geography(plan, search).values();
            int high = 0, deep = 0;
            for (int cell = 1; cell < 243 * 243; cell++) {
                if (values[cell * GeoField.COUNT] > values[high * GeoField.COUNT]) { high = cell; }
                if (values[cell * GeoField.COUNT] < values[deep * GeoField.COUNT]) { deep = cell; }
            }
            return new Model(gpu, cpu, selected, reference, terrain, cpuTerrain,
                new int[]{search.originX() + high % 243 * 1024, search.originZ() + high / 243 * 1024},
                new int[]{search.originX() + deep % 243 * 1024, search.originZ() + deep / 243 * 1024});
        } catch (Exception | Error error) {
            if (selected != null) { selected.close(); } if (reference != null) { reference.close(); } gpu.close(); cpu.close(); throw error;
        }
    }
    private static NativeCubeRepository repository(Path path, NativeGeographicCubeGenerator generator, PalettesFactory palettes) throws Exception {
        return new NativeCubeRepository(path, generator.definition(), 32L * 1048576,
            new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), palettes, generator);
    }
    private static void verify(Path root, Model model, PalettesFactory palettes, NativeGeographicCubeGenerator selected, NativeGeographicCubeGenerator reference) throws Exception {
        var high = model.terrain().column(model.high()[0], model.high()[1]); var deep = model.terrain().column(model.deep()[0], model.deep()[1]);
        require(high.ground() > 7000 && deep.bed() < -8000, "Native source probes actual high mountains and deep seabed");
        var keys = new LinkedHashSet<CubePosition>();
        for (var site : new int[][]{{model.high()[0], high.ground(), model.high()[1]}, {model.deep()[0], deep.bed(), model.deep()[1]}}) {
            var cube = CubePosition.fromBlock(site[0], site[1], site[2]);
            for (int dy = -1; dy <= 1; dy++) { keys.add(new CubePosition(cube.x(), cube.y() + dy, cube.z())); }
            keys.add(new CubePosition(cube.x() + 1, cube.y(), cube.z()));
        }
        keys.add(CubePosition.fromBlock(model.high()[0], 9048, model.high()[1]));
        keys.add(CubePosition.fromBlock(model.deep()[0], -10952, model.deep()[1]));
        var water = CubePosition.fromBlock(model.deep()[0], -500, model.deep()[1]); keys.add(water);
        keys.add(CubePosition.fromBlock(model.high()[0], selected.definition().minimumY(), model.high()[1]));
        keys.add(CubePosition.fromBlock(model.high()[0], selected.definition().maxYInclusive(), model.high()[1]));
        var expected = new LinkedHashMap<CubePosition, NativeCubeSnapshot>();
        try (var store = repository(root.resolve("selected-cubes"), selected, palettes)) {
            var ordered = new ArrayList<>(keys); var pending = ordered.stream().map(store::acquire).toList();
            for (int index = 0; index < ordered.size(); index++) {
                try (var lease = pending.get(index).get(60, TimeUnit.SECONDS)) { expected.put(ordered.get(index), lease.value()); }
            }
            require(store.generatedCubes() == keys.size(), "Only explicitly requested cubes are generated");
        }
        var reverse = new ArrayList<>(keys); Collections.reverse(reverse);
        try (var store = repository(root.resolve("reference-cubes"), reference, palettes)) {
            for (var key : reverse) { try (var lease = store.acquire(key).get(60, TimeUnit.SECONDS)) { same(expected.get(key), lease.value()); } }
        }
        int solids = 0, waters = 0, air = 0, mud = 0;
        for (var snapshot : expected.values()) { for (int y = 0; y < 16; y++) { for (int z = 0; z < 16; z++) { for (int x = 0; x < 16; x++) {
            var state = snapshot.blockState(x, y, z); if (state.isAir()) { air++; } else if (state.isOf(Blocks.WATER)) { waters++; } else { solids++; }
            if (state.isOf(Blocks.MUD)) { mud++; }
        } } } }
        require(solids > 4096 && waters > 4096 && air > 4096, "Actual generated palettes include solid terrain, deep ocean water and sky");
        for (int y = 0; y < 16; y++) { for (int z = 0; z < 16; z++) { for (int x = 0; x < 16; x++) {
            require(expected.get(water).blockState(x, y, z).isOf(Blocks.WATER), "Uniform water uses real independently generated palette data");
        } } }
        CubePosition edited = keys.iterator().next(); NativeCubeSnapshot original = expected.get(edited);
        try (var store = repository(root.resolve("selected-cubes"), selected, palettes)) {
            for (var key : reverse) { try (var lease = store.acquire(key).get(60, TimeUnit.SECONDS)) { same(expected.get(key), lease.value()); } }
            require(store.diskLoads() == keys.size() && store.generatedCubes() == 0, "Actual cube reopen loads every requested record without regeneration");
            try (var lease = store.acquire(edited).get(60, TimeUnit.SECONDS)) {
                expected.put(edited, store.setBlock(lease, new BlockPos(edited.minBlockX(), edited.minBlockY(), edited.minBlockZ()), Blocks.DIAMOND_BLOCK.getDefaultState()).get(60, TimeUnit.SECONDS));
            }
        }
        require(!original.blockState(0, 0, 0).isOf(Blocks.DIAMOND_BLOCK), "Durable edit preserves the original immutable generation snapshot");
        try (var store = repository(root.resolve("selected-cubes"), selected, palettes)) {
            for (var key : keys) { try (var lease = store.acquire(key).get(60, TimeUnit.SECONDS)) { same(expected.get(key), lease.value()); } }
            require(store.generatedCubes() == 0, "Edited cube reopen does not regenerate source terrain");
        }
        require(selected.metrics().geologyVoxels() == keys.size() * 4096L && reference.metrics().geologyVoxels() == keys.size() * 4096L,
            "Every source call computes exactly4096 geology voxels, never the full vertical span");
        NeptuneMod.LOGGER.info("GEOGRAPHIC CUBE SOURCE PASS: backend={}, highXZ={}, high={}, deepXZ={}, deep={}, cubes={}, exactStates={}, exactBiomes={}, solids={}, water={}, air={}, mud={}, selected={}, reference={}, regional={}",
            model.gpu().name(), Arrays.toString(model.high()), high, Arrays.toString(model.deep()), deep, keys.size(), keys.size() * 4096L,
            keys.size() * 64L, solids, waters, air, mud, selected.metrics(), reference.metrics(), model.selected().metrics());
        verifyGeographicLight(root, palettes, selected, model.deep(), deep.bed());
    }
    private static void verifyGeographicLight(Path root, PalettesFactory palettes, NativeGeographicCubeGenerator source, int[] site, int bed) throws Exception {
        var center = CubePosition.fromBlock(site[0], bed, site[1]); var snapshots = new HashMap<CubePosition, NativeCubeSnapshot>();
        try (var store = repository(root.resolve("lighting-cubes"), source, palettes)) {
            for (var key : CubeInterestWindow.around(source.definition(), center, 1, 1, 27)) {
                try (var lease = store.acquire(key).get(60, TimeUnit.SECONDS)) { snapshots.put(key, lease.value()); }
            }
            require(store.generatedCubes() == 27 && snapshots.size() == 27, "Actual geographic seabed light requires only its27 support palettes");
        }
        var bounds = new CubeLightEngine.Bounds(center.minBlockX() - 15, center.minBlockY() - 15, center.minBlockZ() - 15, 46, 46, 46);
        var core = new CubeLightEngine.Bounds(center.minBlockX() - 1, center.minBlockY() - 1, center.minBlockZ() - 1, 18, 18, 18);
        var frozen = NativeCubeLightInput.prepareCertified(source.definition(), bounds, core, snapshots, CubeLightEnvelope.Exterior.unknown(bounds), 1, 8L * 1048576);
        int water = 0, solid = 0;
        for (var snapshot : snapshots.values()) { for (int y = 0; y < 16; y++) { for (int z = 0; z < 16; z++) { for (int x = 0; x < 16; x++) {
            var state = snapshot.blockState(x, y, z); if (state.isOf(Blocks.WATER)) { water++; } else if (!state.isAir()) { solid++; }
        } } } }
        snapshots.clear(); var solved = frozen.solve(); var field = solved.result().field().orElseThrow();
        require(water > 0 && solid > 0, "The real source neighborhood contains both deep ocean water and geological seabed");
        for (int y = 0; y < core.height(); y++) { for (int z = 0; z < core.depth(); z++) { for (int x = 0; x < core.width(); x++) {
            require(field.sky(core.x() + x, core.y() + y, core.z() + z) == 0 && field.block(core.x() + x, core.y() + y, core.z() + z) == 0,
                "Actual geographic seabed certifies dark light without any supplied exterior values");
        } } }
        NeptuneMod.LOGGER.info("GEOGRAPHIC CERTIFIED LIGHT PASS: center={}, nativeWater={}, nativeSolids={}, supportCubes={}, workerCaptureNanos={}, totalWorkingBytes={}, result={}",
            center, water, solid, frozen.supportCubes(), solved.captureNanos(), frozen.workingBytes(), solved.result());
    }
    private static void same(NativeCubeSnapshot expected, NativeCubeSnapshot actual) {
        require(expected.position().equals(actual.position()), "Native geographic cube identity");
        for (int y = 0; y < 16; y++) { for (int z = 0; z < 16; z++) { for (int x = 0; x < 16; x++) { require(expected.blockState(x, y, z).equals(actual.blockState(x, y, z)), "Exact native terrain state " + actual.position()); } } }
        for (int y = 0; y < 4; y++) { for (int z = 0; z < 4; z++) { for (int x = 0; x < 4; x++) { require(expected.biome(x, y, z).equals(actual.biome(x, y, z)), "Exact native biome palette"); } } }
    }
    private static <T> T await(ClientGameTestContext context, CompletableFuture<T> future) { context.waitFor(client -> future.isDone(), 6000); return future.join(); }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
