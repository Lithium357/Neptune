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
            verifySkyTransport(context, game, output, palettes.get(), selected.get(), workers);
            GeographicCubeActorChecks.verify(context, game, output.resolve("actor-cubes"), selected.get(), palettes.get(), workers);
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
    private static void verifySkyTransport(ClientGameTestContext context,
            net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext game,
            Path root, PalettesFactory palettes, NativeGeographicCubeGenerator generator, ExecutorService workers) {
        var store = await(context, CompletableFuture.supplyAsync(() -> {
            try { return repository(root.resolve("sky-transport"), generator, palettes); }
            catch (Exception error) { throw new CompletionException(error); }
        }, workers));
        var source = new NativeCubeSkyColumns(store, generator);
        int cx = -3014, cz = 4666;
        var bounds = new CubeLightEngine.Bounds(cx * 16 + 1, 10000, cz * 16 + 1, 8, 8, 8);
        var sample = CubePosition.fromBlock(bounds.x(), bounds.y(), bounds.z());
        var roof = CubePosition.fromBlock(bounds.x(), 11000, bounds.z());
        var session = new AtomicReference<dev.neptune.network.cubic.ServerCubeStreams.Session>();
        var delivered = new AtomicReference<CompletableFuture<Void>>();
        try {
            var certificate = await(context, CompletableFuture.supplyAsync(() -> {
                try { return source.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES).orElseThrow(); }
                catch (Exception error) { throw new CompletionException(error); }
            }, workers));
            var snapshot = await(context, CompletableFuture.supplyAsync(() -> {
                try (var lease = store.acquire(sample).get(60, TimeUnit.SECONDS)) { return lease.value(); }
                catch (Exception error) { throw new CompletionException(error); }
            }, workers));
            var ready = new java.util.concurrent.atomic.AtomicBoolean();
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(dev.neptune.network.cubic.ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Sky client negotiates actual stream capabilities");
            game.getServer().runOnServer(server -> {
                var stream = dev.neptune.network.cubic.ServerCubeStreams.open(server, server.getPlayerManager().getPlayerList().getFirst(),
                    net.minecraft.world.World.OVERWORLD.getValue(), generator.definition());
                session.set(stream);
                delivered.set(CompletableFuture.allOf(stream.opened(), stream.send(snapshot, palettes), stream.sendSky(source, certificate)));
            });
            await(context, delivered.get());
            context.runOnClient(client -> {
                var state = dev.neptune.client.cubic.ClientCubeStreams.state();
                require(state.skyColumns() == 1 && state.skyExterior(bounds).orElseThrow().minimum().sky(CubeLightEngine.Face.UP, 0) == 15,
                    "Actual current geographic sky certificate arrives after palette with exact high-Y rays");
            });
            game.getServer().runOnServer(server -> delivered.set(session.get().forgetSky(cx, cz)));
            await(context, delivered.get());
            context.runOnClient(client -> require(dev.neptune.client.cubic.ClientCubeStreams.state().skyExterior(bounds).isEmpty(), "Acknowledged invalidation removes exact sky before edit"));
            await(context, CompletableFuture.supplyAsync(() -> {
                try (var lease = store.acquire(roof).get(60, TimeUnit.SECONDS)) {
                    store.setBlock(lease, new BlockPos(bounds.x(), 11000, bounds.z()), Blocks.STONE.getDefaultState()).get(60, TimeUnit.SECONDS);
                    return true;
                } catch (Exception error) { throw new CompletionException(error); }
            }, workers));
            game.getServer().runOnServer(server -> require(session.get().sendSky(source, certificate).isCompletedExceptionally(), "Retired roof proof cannot enter encoder"));
            var changed = await(context, CompletableFuture.supplyAsync(() -> {
                try { return source.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES).orElseThrow(); }
                catch (Exception error) { throw new CompletionException(error); }
            }, workers));
            game.getServer().runOnServer(server -> delivered.set(session.get().sendSky(source, changed)));
            await(context, delivered.get());
            context.runOnClient(client -> {
                var exterior = dev.neptune.client.cubic.ClientCubeStreams.state().skyExterior(bounds).orElseThrow();
                require(exterior.minimum().sky(CubeLightEngine.Face.UP, 0) == 0 && exterior.maximum().sky(CubeLightEngine.Face.UP, 0) == 14,
                    "RoofY11000 remotely retires direct sky atY10000 without making blocked rays exact dark");
            });
            game.getServer().runOnServer(server -> delivered.set(session.get().send(snapshot, palettes)));
            await(context, delivered.get());
            context.runOnClient(client -> require(dev.neptune.client.cubic.ClientCubeStreams.state().skyExterior(bounds).isEmpty(), "Visual palette delivery conservatively retires previously received footprint proof"));
            game.getServer().runOnServer(server -> delivered.set(session.get().sendSky(source, changed)));
            await(context, delivered.get());
            game.getServer().runOnServer(server -> delivered.set(CompletableFuture.allOf(session.get().forget(sample), session.get().forgetSky(cx, cz))));
            await(context, delivered.get());
            context.runOnClient(client -> require(dev.neptune.client.cubic.ClientCubeStreams.state().skyColumns() == 0
                && dev.neptune.client.cubic.ClientCubeStreams.state().metrics().residentCubes() == 0, "Explicit cube/sky unload releases both bounded residencies"));
            game.getServer().runOnServer(server -> delivered.set(session.get().sendSky(source, changed)));
            await(context, delivered.get());
            game.getServer().runOnServer(server -> delivered.set(session.get().end()));
            await(context, delivered.get());
            context.runOnClient(client -> require(dev.neptune.client.cubic.ClientCubeStreams.state().skyColumns() == 0, "End releases all sky rows"));
            long retired = session.get().id();
            game.getServer().runOnServer(server -> {
                var stream = dev.neptune.network.cubic.ServerCubeStreams.open(server, server.getPlayerManager().getPlayerList().getFirst(),
                    net.minecraft.world.World.OVERWORLD.getValue(), generator.definition());
                session.set(stream); delivered.set(stream.opened());
            });
            await(context, delivered.get());
            game.getServer().runOnServer(server -> net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(server.getPlayerManager().getPlayerList().getFirst(),
                new dev.neptune.network.cubic.CubeStreamPayload.Sky(retired, 999,
                    new CubeSkyColumn(cx, cz, java.util.stream.IntStream.range(0, 256).map(at -> 11000).toArray()))));
            context.waitTicks(10);
            context.runOnClient(client -> require(dev.neptune.client.cubic.ClientCubeStreams.state().session() == session.get().id()
                && dev.neptune.client.cubic.ClientCubeStreams.state().skyColumns() == 0, "Late prior-session sky cannot populate fresh scene"));
            game.getServer().runOnServer(server -> delivered.set(session.get().end()));
            await(context, delivered.get());
            game.getServer().runOnServer(server -> {
                var metrics = dev.neptune.network.cubic.ServerCubeStreams.metrics();
                require(metrics.chargedPendingBytes() == 0 && metrics.outstandingMessages() == 0, "Sky physical encoding and receipts fully drain");
                NeptuneMod.LOGGER.info("CUBE SKY TRANSPORT PASS: protocol{} actual base ray15, invalidation-before-roof, stale source rejection, roofY11000/probeY10000 range0..14, palette invalidation, cube/sky unload, end, prior-session sky rejection and physical charges drained; metrics={}", dev.neptune.network.cubic.CubeStreamPayload.PROTOCOL, metrics);
            });
        } finally {
            await(context, CompletableFuture.supplyAsync(() -> { try { store.close(); return true; } catch (Exception error) { throw new CompletionException(error); } }, workers));
        }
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
        verifySkyColumns(root, palettes, selected, model.high());
        verifySkyCache(root, palettes, selected, model.high());
    }
    private static void verifySkyCache(Path root, PalettesFactory palettes, NativeGeographicCubeGenerator source, int[] site) throws Exception {
        int cx = Math.floorDiv(site[0], 16), cz = Math.floorDiv(site[1], 16); long bytes = NativeCubeSkyCache.CERTIFICATE_BYTES;
        var path = root.resolve("sky-cache-cubes");
        try (var store = repository(path, source, palettes)) {
            var sky = new NativeCubeSkyColumns(store, source);
            var limits = new CubeResidency.Limits(2 * bytes, bytes, 2 * NativeCubeSkyColumns.WORKING_BYTES, NativeCubeSkyColumns.WORKING_BYTES, 2, 8, 32);
            try (var cache = new NativeCubeSkyCache(sky, limits, 32 * bytes)) {
                var held = new ArrayList<RefreshingCubeCache.Lease<NativeCubeSkyColumns.Certificate>>();
                try {
                    var shared = new ArrayList<CompletableFuture<Optional<RefreshingCubeCache.Lease<NativeCubeSkyColumns.Certificate>>>>();
                    for (int count = 0; count < 8; count++) { shared.add(cache.acquire(cx, cz)); }
                    for (var future : shared) { held.add(future.get(60, TimeUnit.SECONDS).orElseThrow()); }
                    var original = held.getFirst();
                    for (var lease : held) { require(lease.value() == original.value(), "Shared actual geographic requests return one immutable ray certificate"); }
                    for (int count = 1; count < held.size(); count++) { held.get(count).close(); }
                    require(cache.metrics().scans() == 1, "Only one physical sky scan supplies eight requests");
                    var baseCube = CubePosition.fromBlock(cx * 16, 10400, cz * 16);
                    CompletableFuture<CubeResidency.Lease<NativeCubeSnapshot>> baseSave;
                    try (var gate = CubeSkyWriteGate.arm(path, baseCube, false)) {
                        baseSave = store.acquire(baseCube); require(gate.awaitEntered(), "Canonical base save is physically paused before publication");
                        try (var warm = cache.acquire(cx, cz).get(60, TimeUnit.SECONDS).orElseThrow()) {
                            require(warm.current() && warm.value() == original.value() && cache.metrics().scans() == 1,
                                "Saving the same immutable geographic base in this footprint does not invalidate virtual-terrain sky knowledge");
                            require(store.skyRevisionMetrics().activeWrites() == 0 && store.residencyMetrics().pendingLoads() > 0,
                                "Unchanged-base sky validity is distinct from actual pending terrain IO ownership");
                        }
                    }
                    try (var saved = baseSave.get(60, TimeUnit.SECONDS)) { require(saved.value().position().equals(baseCube), "Canonical base save completes normally"); }
                    var elsewhere = new BlockPos((cx + 8) * 16, 11000, (cz + 5) * 16);
                    var elsewhereCube = CubePosition.fromBlock(elsewhere.getX(), elsewhere.getY(), elsewhere.getZ());
                    try (var lease = store.acquire(elsewhereCube).get(60, TimeUnit.SECONDS)) {
                        CompletableFuture<NativeCubeSnapshot> pending;
                        try (var gate = CubeSkyWriteGate.arm(path, elsewhereCube, false)) {
                            pending = store.setBlock(lease, elsewhere, Blocks.STONE.getDefaultState()); require(gate.awaitEntered(), "Unrelated physical write is actually pending");
                            try (var warm = cache.acquire(cx, cz).get(60, TimeUnit.SECONDS).orElseThrow()) {
                                require(warm.current() && warm.value() == original.value() && cache.metrics().scans() == 1, "A cached unrelated footprint stays usable while another column holds the physical IO gate");
                                var small = new CubeLightEngine.Bounds(cx * 16 + 4, 10000, cz * 16 + 4, 1, 1, 1);
                                require(cache.capture(small, List.of(warm)).orElseThrow().current(), "Cached native sky exterior remains current through unrelated pending IO");
                            }
                        }
                        pending.get(60, TimeUnit.SECONDS);
                    }
                    require(original.current(), "A durable unrelated-column write retains this cached sky proof");
                    try (var warm = cache.acquire(cx, cz).get(60, TimeUnit.SECONDS).orElseThrow()) {
                        require(warm.value() == original.value() && cache.metrics().scans() == 1, "Unrelated edits do not trigger a hidden ray rescan");
                    }
                    var roof = new BlockPos(cx * 16, 11000, cz * 16); var roofCube = CubePosition.fromBlock(roof.getX(), roof.getY(), roof.getZ());
                    try (var lease = store.acquire(roofCube).get(60, TimeUnit.SECONDS)) {
                        CompletableFuture<NativeCubeSnapshot> pending;
                        try (var gate = CubeSkyWriteGate.arm(path, roofCube, false)) {
                            pending = store.setBlock(lease, roof, Blocks.STONE.getDefaultState()); require(gate.awaitEntered(), "Cached sky sees actual pending target-column IO");
                            require(cache.acquire(cx, cz).get(60, TimeUnit.SECONDS).isEmpty() && !original.current(), "Pending source writes defer cached refreshes rather than returning stale values");
                        }
                        pending.get(60, TimeUnit.SECONDS);
                    }
                    var refresh = new ArrayList<CompletableFuture<Optional<RefreshingCubeCache.Lease<NativeCubeSkyColumns.Certificate>>>>();
                    for (int count = 0; count < 6; count++) { refresh.add(cache.acquire(cx, cz)); }
                    for (var future : refresh) { held.add(future.get(60, TimeUnit.SECONDS).orElseThrow()); }
                    var fresh = held.get(8);
                    require(fresh.value().highestBlockingY(0, 0) == 11000 && original.value().highestBlockingY(0, 0) < 11000 && !original.current(),
                        "Refresh replaces cached metadata without mutating the prior retained certificate");
                    for (int count = 9; count < held.size(); count++) { require(held.get(count).value() == fresh.value(), "Concurrent refresh consumers share one new certificate"); held.get(count).close(); }
                    require(cache.metrics().scans() == 3 && cache.metrics().refreshes() == 2, "One deferred scan and one successful scan refresh the shared actual footprint");
                    var other = cache.acquire(cx + 8, cz + 5).get(60, TimeUnit.SECONDS).orElseThrow(); held.add(other);
                    try (var lease = store.acquire(roofCube).get(60, TimeUnit.SECONDS)) {
                        store.setBlock(lease, roof, Blocks.AIR.getDefaultState()).get(60, TimeUnit.SECONDS);
                    }
                    try (var restored = cache.acquire(cx, cz).get(60, TimeUnit.SECONDS).orElseThrow()) {
                        require(restored.value().highestBlockingY(0, 0) < 11000 && restored.current() && !fresh.current(),
                            "A fully pinned two-slot metadata cache refreshes an edited footprint without requiring another resident slot");
                        require(fresh.value().highestBlockingY(0, 0) == 11000 && other.current(), "Retained old values stay immutable and unrelated pinned certificates remain current");
                    }
                    try {
                        var rejected = cache.acquire(cx + 1, cz + 1);
                        try { rejected.get(60, TimeUnit.SECONDS); throw new AssertionError("Pinned sky metadata exceeded its resident budget"); }
                        catch (ExecutionException expected) { require(expected.getCause() instanceof CubeResidency.CapacityException, "Pinned cache admission reports capacity failure"); }
                    } finally { other.close(); }
                    try (var replacement = cache.acquire(cx + 1, cz + 1).get(60, TimeUnit.SECONDS).orElseThrow()) { require(replacement.current(), "Released metadata can be evicted and a new real footprint scanned"); }
                    require(cache.metrics().residency().peakResidentAndReservedBytes() <= 2 * bytes && cache.metrics().peakRetainedBytes() <= 32 * bytes,
                        "Actual source cache honors resident and retained certificate budgets");
                    require(cache.metrics().residency().committedWrites() == 0 && cache.metrics().residency().metadataReplacements() == 2,
                        "Metadata replacements are accounted separately from durable palette writes");
                    NeptuneMod.LOGGER.info("GEOGRAPHIC SKY CACHE PASS: eight shared loads, unrelated edit no-rescan, pending write deferral, six shared refresh consumers, pinned capacity/eviction; cache={}, revisions={}",
                        cache.metrics(), store.skyRevisionMetrics());
                } finally { for (var lease : held) { lease.close(); } }
                require(cache.metrics().activeLeases() == 0 && cache.metrics().retainedBytes() == 0, "All native cache consumers release retained ownership");
            }
        }
    }
    private static void verifySkyColumns(Path root, PalettesFactory palettes, NativeGeographicCubeGenerator source, int[] site) throws Exception {
        int cx = Math.floorDiv(site[0], 16), cz = Math.floorDiv(site[1], 16), potential = Integer.MIN_VALUE;
        for (int z = -1; z <= 1; z++) { for (int x = -1; x <= 1; x++) {
            for (int value : source.highestPotentialBlocks(cx + x, cz + z)) { potential = Math.max(potential, value); }
        } }
        int sampleY = potential + 4; var center = CubePosition.fromBlock(site[0], sampleY, site[1]);
        var bounds = new CubeLightEngine.Bounds(center.minBlockX() - 15, center.minBlockY() - 15, center.minBlockZ() - 15, 46, 46, 46);
        var core = new CubeLightEngine.Bounds(center.minBlockX() - 1, center.minBlockY() - 1, center.minBlockZ() - 1, 18, 18, 18);
        var roof = new BlockPos(site[0], 11000, site[1]); var roofCube = CubePosition.fromBlock(roof.getX(), roof.getY(), roof.getZ());
        require(roof.getY() > bounds.y() + bounds.height() + 1000, "Real sky proof detects an occluder far outside the local light halo");
        NativeCubeSkyColumns.Certificate retained;
        NativeCubeSkyColumns.BoundarySnapshot before;
        var path = root.resolve("sky-cubes");
        try (var store = repository(path, source, palettes)) {
            var snapshots = new HashMap<CubePosition, NativeCubeSnapshot>();
            for (var key : CubeInterestWindow.around(source.definition(), center, 1, 1, 27)) {
                try (var lease = store.acquire(key).get(60, TimeUnit.SECONDS)) { snapshots.put(key, lease.value()); }
            }
            var sky = new NativeCubeSkyColumns(store, source);
            try { sky.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES - 1); throw new AssertionError("Unreserved sky scan accepted"); }
            catch (IllegalArgumentException expected) { }
            var columns = skyColumns(sky, cx, cz); retained = columns.get(4); before = sky.capture(bounds, columns).orElseThrow();
            require(sky.current(retained) && before.current(), "Actual untouched terrain produces a current sky certificate");
            int voidX = source.definition().width() / 2 + 64, voidY = source.definition().minimumY() - 32;
            var voidBounds = new CubeLightEngine.Bounds(voidX, voidY, site[1], 46, 46, 46);
            var voidCore = new CubeLightEngine.Bounds(voidX + 14, voidY + 14, site[1] + 14, 18, 18, 18);
            var voidExterior = sky.capture(voidBounds, List.of(retained)).orElseThrow();
            var voidInput = NativeCubeLightInput.prepareCertified(source.definition(), voidBounds, voidCore, Map.of(), voidExterior.exterior(), 14, 8L * 1048576);
            require(voidInput.supportCubes() == 0 && voidInput.solve().result().field().orElseThrow().sky(voidCore.x(), voidCore.y(), voidCore.z()) == 15,
                "Finite horizontal exterior remains explicit void air with clear sky even below the world floor, without requiring nonexistent footprints");
            var lit = NativeCubeLightInput.prepareCertified(source.definition(), bounds, core, snapshots, before.exterior(), 10, 8L * 1048576).solve();
            require(lit.result().field().orElseThrow().sky(site[0], sampleY, site[1]) == 15, "Actual geographic ceilings prove open surface sky without a synthetic boundary");
            try { sky.capture(bounds, columns.subList(0, 1)); throw new AssertionError("Missing exterior footprints accepted"); }
            catch (IllegalArgumentException expected) { }
            try (var lease = store.acquire(roofCube).get(60, TimeUnit.SECONDS)) {
                var stableBeforeWrite = sky.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES).orElseThrow();
                require(sky.current(stableBeforeWrite), "Current ray is established after loading the initial air roof cube");
                CompletableFuture<NativeCubeSnapshot> pending;
                try (var gate = CubeSkyWriteGate.arm(path, roofCube, false)) {
                    pending = store.setBlock(lease, roof, Blocks.STONE.getDefaultState());
                    require(gate.awaitEntered(), "Actual durable write enters the scoped physical IO gate");
                    require(!sky.current(stableBeforeWrite) && sky.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES).isEmpty(),
                        "A physically pending write prevents both retained and new sky certificates");
                }
                pending.get(60, TimeUnit.SECONDS);
            }
            require(!sky.current(retained) && !before.current() && sky.capture(bounds, columns).isEmpty(), "Durable distant edits invalidate old rays and boundary snapshots");
            var roofColumns = skyColumns(sky, cx, cz); var covered = sky.capture(bounds, roofColumns).orElseThrow();
            var mixed = new ArrayList<>(roofColumns); mixed.set(4, columns.get(4));
            require(sky.capture(bounds, mixed).isEmpty(), "Sky boundary rejects the stale footprint affected by a persisted edit");
            mixed.set(4, roofColumns.get(4)); mixed.set(0, columns.getFirst());
            require(sky.capture(bounds, mixed).isPresent() && sky.current(columns.getFirst()), "Unrelated horizontal sky certificates survive a distant edit in another footprint");
            require(roofColumns.get(4).highestBlockingY(Math.floorMod(site[0], 16), Math.floorMod(site[1], 16)) == roof.getY(), "Stored distant roof replaces the generated sky ceiling");
            var shadow = NativeCubeLightInput.prepareCertified(source.definition(), bounds, core, snapshots, covered.exterior(), 11, 8L * 1048576).solve();
            require(shadow.result().field().orElseThrow().sky(site[0], sampleY, site[1]) == 14, "A roof thousands of blocks above the unchanged local palettes casts the correct local sky shadow");
            require(lit.result().field().orElseThrow().sky(site[0], sampleY, site[1]) == 15, "Prior frozen sky field remains immutable after the edit");
            NeptuneMod.LOGGER.info("GEOGRAPHIC SKY COLUMN PASS: sample=[{},{},{}], distantRoofY={}, beforeSky15/afterSky14, beforeMetrics={}, roofMetrics={}, light={}",
                site[0], sampleY, site[1], roof.getY(), retained.metrics(), roofColumns.get(4).metrics(), shadow.result());
            require(store.storageMetrics().cubeCount() == 28 && store.generatedCubes() == 28, "Sky scans keep absent base cubes virtual; only27 support cubes and the requested roof are persisted");
        }
        require(!before.current(), "Repository shutdown invalidates outstanding sky provenance");
        try (var store = repository(path, source, palettes)) {
            var sky = new NativeCubeSkyColumns(store, source);
            require(!sky.current(retained), "A reopened repository cannot adopt the previous instance's ray certificate");
            var loaded = skyColumns(sky, cx, cz);
            require(loaded.get(4).highestBlockingY(Math.floorMod(site[0], 16), Math.floorMod(site[1], 16)) == roof.getY(), "Far roof occlusion survives actual disk reopen");
            try (var lease = store.acquire(roofCube).get(60, TimeUnit.SECONDS)) {
                store.setBlock(lease, roof, Blocks.AIR.getDefaultState()).get(60, TimeUnit.SECONDS);
            }
            require(sky.capture(bounds, loaded).isEmpty(), "Roof removal invalidates the persisted roof proof");
            var removed = skyColumns(sky, cx, cz); var exterior = sky.capture(bounds, removed).orElseThrow();
            require(removed.get(4).highestBlockingY(Math.floorMod(site[0], 16), Math.floorMod(site[1], 16)) < sampleY, "Removed roof returns to the actual geographic blocker");
            var snapshots = new HashMap<CubePosition, NativeCubeSnapshot>();
            for (var key : CubeInterestWindow.around(source.definition(), center, 1, 1, 27)) {
                try (var lease = store.acquire(key).get(60, TimeUnit.SECONDS)) { snapshots.put(key, lease.value()); }
            }
            var restored = NativeCubeLightInput.prepareCertified(source.definition(), bounds, core, snapshots, exterior.exterior(), 12, 8L * 1048576).solve();
            require(restored.result().field().orElseThrow().sky(site[0], sampleY, site[1]) == 15, "Removing the far persisted roof restores actual certified surface sky");
            try (var lease = store.acquire(roofCube).get(60, TimeUnit.SECONDS)) {
                CompletableFuture<NativeCubeSnapshot> pending;
                try (var gate = CubeSkyWriteGate.arm(path, roofCube, true)) {
                    pending = store.setBlock(lease, roof, Blocks.STONE.getDefaultState());
                    require(gate.awaitEntered() && sky.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES).isEmpty(), "Fault-injected pending writes also prevent sky publication");
                }
                try { pending.get(60, TimeUnit.SECONDS); throw new AssertionError("Injected sky commit unexpectedly succeeded"); }
                catch (ExecutionException expected) { require(expected.getCause() instanceof java.io.IOException, "Original sky IO failure reaches the caller"); }
                var recovered = sky.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES).orElseThrow();
                require(recovered.highestBlockingY(Math.floorMod(site[0], 16), Math.floorMod(site[1], 16)) < sampleY,
                    "Failed commits release write admission and preserve the actual pre-write sky geometry");
            }
            NeptuneMod.LOGGER.info("GEOGRAPHIC SKY REOPEN REMOVE PASS: durable roof restored from disk, then removal returns sky15; metrics={}", removed.get(4).metrics());
        }
        try (var store = repository(path, source, palettes)) {
            var sky = new NativeCubeSkyColumns(store, source); var again = skyColumns(sky, cx, cz);
            require(again.get(4).highestBlockingY(Math.floorMod(site[0], 16), Math.floorMod(site[1], 16)) < sampleY, "Roof removal survives another actual disk reopen");
        }
        Path record;
        try (var files = Files.walk(path)) { record = files.filter(value -> value.getFileName().toString().equals("c." + roofCube.x() + "." + roofCube.y() + "." + roofCube.z() + ".ncube")).findFirst().orElseThrow(); }
        byte[] original = Files.readAllBytes(record), corrupt = original.clone(); corrupt[0] ^= 1;
        try {
            Files.write(record, corrupt);
            try (var store = repository(path, source, palettes)) {
                try { new NativeCubeSkyColumns(store, source).scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES); throw new AssertionError("Corrupt saved cube was replaced by a base sky assumption"); }
                catch (java.io.IOException expected) { }
            }
        } finally { Files.write(record, original); }
        try (var store = repository(path, source, palettes)) {
            var sky = new NativeCubeSkyColumns(store, source);
            require(sky.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES).orElseThrow()
                .highestBlockingY(Math.floorMod(site[0], 16), Math.floorMod(site[1], 16)) < sampleY, "Restored workspace record retains the durable removed-roof result");
            verifySkyShaft(store, source, sky, site);
        }
        NeptuneMod.LOGGER.info("GEOGRAPHIC SKY FAILURE PASS: pending IO excludes publication, failed commit retains geometry, corrupt records fail closed, restored data reopens");
    }
    private static void verifySkyShaft(NativeCubeRepository store, NativeGeographicCubeGenerator source, NativeCubeSkyColumns sky, int[] site) throws Exception {
        int cx = Math.floorDiv(site[0], 16), cz = Math.floorDiv(site[1], 16), lx = Math.floorMod(site[0], 16), lz = Math.floorMod(site[1], 16);
        var original = sky.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES).orElseThrow(); int blocker = original.highestBlockingY(lx, lz);
        int top = source.highestPotentialBlocks(cx, cz)[lz * 16 + lx], bottom = blocker - 31, probeY = blocker - 16;
        var backups = new LinkedHashMap<CubePosition, List<NativeCubeRepository.BlockEdit>>(); boolean probedSolid = false;
        for (int cy = Math.floorDiv(top, 16); cy >= Math.floorDiv(bottom, 16); cy--) {
            var key = new CubePosition(cx, cy, cz);
            try (var lease = store.acquire(key).get(60, TimeUnit.SECONDS)) {
                var backup = new ArrayList<NativeCubeRepository.BlockEdit>(); var removal = new ArrayList<NativeCubeRepository.BlockEdit>();
                for (int y = Math.max(bottom, key.minBlockY()); y <= Math.min(top, key.minBlockY() + 15); y++) {
                    var state = lease.value().blockState(lx, Math.floorMod(y, 16), lz);
                    if (y == probeY) { probedSolid = state.getOpacity() > 0; }
                    backup.add(new NativeCubeRepository.BlockEdit(lx, Math.floorMod(y, 16), lz, state));
                    removal.add(new NativeCubeRepository.BlockEdit(lx, Math.floorMod(y, 16), lz, Blocks.AIR.getDefaultState()));
                }
                backups.put(key, List.copyOf(backup)); store.setBlocks(lease, removal).get(60, TimeUnit.SECONDS);
            }
        }
        require(probedSolid && backups.size() >= 2, "The shaft actually removes light-blocking generated material across independent vertical cubes");
        var center = CubePosition.fromBlock(site[0], probeY, site[1]); var snapshots = new HashMap<CubePosition, NativeCubeSnapshot>();
        for (var key : CubeInterestWindow.around(source.definition(), center, 1, 1, 27)) {
            try (var lease = store.acquire(key).get(60, TimeUnit.SECONDS)) { snapshots.put(key, lease.value()); }
        }
        var opened = skyColumns(sky, cx, cz);
        require(opened.get(4).highestBlockingY(lx, lz) < bottom && !sky.current(original), "Removed generated blockers are not retained as a stale base ceiling");
        var bounds = new CubeLightEngine.Bounds(center.minBlockX() - 15, center.minBlockY() - 15, center.minBlockZ() - 15, 46, 46, 46);
        var core = new CubeLightEngine.Bounds(center.minBlockX() - 1, center.minBlockY() - 1, center.minBlockZ() - 1, 18, 18, 18);
        var exterior = sky.capture(bounds, opened).orElseThrow();
        var solved = NativeCubeLightInput.prepareCertified(source.definition(), bounds, core, snapshots, exterior.exterior(), 13, 8L * 1048576).solve();
        require(solved.result().field().orElseThrow().sky(site[0], probeY, site[1]) == 15, "Actual removed shaft carries direct sky into previously opaque generated terrain");
        for (var entry : backups.entrySet()) {
            try (var lease = store.acquire(entry.getKey()).get(60, TimeUnit.SECONDS)) { store.setBlocks(lease, entry.getValue()).get(60, TimeUnit.SECONDS); }
        }
        require(sky.scan(cx, cz, NativeCubeSkyColumns.WORKING_BYTES).orElseThrow().highestBlockingY(lx, lz) == blocker
            && !exterior.current(), "Restoring the actual native shaft materials restores the original ray blocker and invalidates its open-sky proof");
        NeptuneMod.LOGGER.info("GEOGRAPHIC SKY SHAFT PASS: oldBlockerY={}, removedRange={}..{}, independentEditedCubes={}, priorOpaqueProbeY={}, newSky15, restoredBlockerY={}, light={}",
            blocker, bottom, top, backups.size(), probeY, blocker, solved.result());
    }
    private static List<NativeCubeSkyColumns.Certificate> skyColumns(NativeCubeSkyColumns sky, int cx, int cz) throws Exception {
        var result = new ArrayList<NativeCubeSkyColumns.Certificate>();
        for (int z = -1; z <= 1; z++) { for (int x = -1; x <= 1; x++) { result.add(sky.scan(cx + x, cz + z, NativeCubeSkyColumns.WORKING_BYTES).orElseThrow()); } }
        return List.copyOf(result);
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
