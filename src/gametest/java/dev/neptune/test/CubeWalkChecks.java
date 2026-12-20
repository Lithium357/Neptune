package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.client.cubic.CubeSceneRenderer;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeRole;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded route planning reads real resident terrain; execution uses only ordinary movement keys. */
final class CubeWalkChecks {
    static void verify(ClientGameTestContext context, TestSingleplayerContext game, double[] savedPosition) {
        int distance = Integer.getInteger("neptune.test.cubeWalkDistance", 64);
        require(distance == 64 || distance == 128, "Walking route has an explicit bounded test distance");
        var planned = new AtomicReference<Map<CubePosition, NativeCubeSnapshot>>(distance == 128 ? prepareRouteData(context, game) : Map.of());
        var route = new AtomicReference<List<BlockPos>>();
        game.getServer().runOnServer(server -> {
            verifyEmptySnapshots(net.minecraft.world.chunk.PalettesFactory.fromRegistryManager(server.getOverworld().getRegistryManager()));
            try { route.set(plan(CubeSavedBootstrap.repository(server).orElseThrow(), CubeSurvivalInputChecks.player(server).getBlockPos(), distance, planned.get())); }
            finally { planned.set(Map.of()); }
        });
        var points = route.get();
        require(points.size() > distance && points.size() <= 256, "A bounded natural route reaches its requested distance without fixture terrain");
        context.waitFor(client -> surfaceReady(client, points.getFirst()), 600);
        context.takeScreenshot("neptune-cubic-walk-start-ready");
        long started = System.nanoTime();
        var visited = new HashSet<CubePosition>();
        int[] samples = {0, 0};
        try {
            for (int index = 1; index < points.size(); index++) {
                var destination = points.get(index); boolean[] reached = {false};
                for (int tick = 0; tick < 100 && !reached[0]; tick++) {
                    context.runOnClient(client -> {
                        var actor = client.player;
                        require(actor != null && actor.isAlive() && !actor.getAbilities().flying && !actor.noClip && client.currentScreen == null,
                            "Ordinary survival actor remains alive and in world while walking");
                        double dx = destination.getX() + 0.5 - actor.getX(), dz = destination.getZ() + 0.5 - actor.getZ();
                        reached[0] = Math.hypot(dx, dz) < 0.22 && Math.abs(actor.getY() - destination.getY()) < 0.03 && actor.isOnGround();
                        client.options.forwardKey.setPressed(Math.hypot(dx, dz) >= 0.22);
                        client.options.jumpKey.setPressed(!reached[0] && destination.getY() > actor.getY() + 0.2);
                        if (!reached[0]) { actor.setYaw((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90)); actor.setPitch(10); }
                        var position = actor.getBlockPos(); visited.add(CubePosition.fromBlock(position.getX(), position.getY(), position.getZ()));
                        if (actor.isOnGround()) {
                            samples[0]++;
                            var ground = position.down();
                            if (!CubeSceneRenderer.hasMesh(CubePosition.fromBlock(ground.getX(), ground.getY(), ground.getZ()))) { samples[1]++; }
                        }
                        require(ClientCubeStreams.meshMetrics().orElseThrow().failure().isEmpty(), "Walking does not fail the mesh scheduler");
                    });
                    if (!reached[0]) { context.waitTicks(1); }
                }
                if (!reached[0]) {
                    context.runOnClient(client -> NeptuneMod.LOGGER.error("CUBIC WALK STUCK: destination{} actor={} velocity={} ground={} authority={} meshes={}",
                        destination, client.player.getEntityPos(), client.player.getVelocity(), client.player.isOnGround(),
                        CubeWorldAuthority.of(client.world).metrics(), ClientCubeStreams.meshMetrics()));
                    throw new AssertionError("Native movement cannot reach natural route waypoint " + destination);
                }
                if (index % 16 == 0) {
                    int step = index;
                    game.getServer().runOnServer(server -> NeptuneMod.LOGGER.info("CUBIC WALK PROGRESS: step={}/{} actor={} visual={} physics={} sky={}", step, points.size() - 1,
                        CubeSurvivalInputChecks.player(server).getEntityPos(), CubeSavedBootstrap.session(server).orElseThrow().interest().metrics(),
                        CubeSavedBootstrap.session(server).orElseThrow().interest().physicsMetrics(), CubeSavedBootstrap.session(server).orElseThrow().interest().skyMetrics()));
                }
            }
        } finally {
            context.runOnClient(client -> { client.options.forwardKey.setPressed(false); client.options.jumpKey.setPressed(false); });
        }
        var endpoint = points.getLast();
        long walkedNanos = System.nanoTime() - started;
        NeptuneMod.LOGGER.info("CUBIC WALK MOVEMENT SAMPLES: grounded={} missingGroundMeshes={} walkingMs={}", samples[0], samples[1], walkedNanos / 1_000_000.0);
        require(visited.stream().map(CubePosition::x).distinct().count() >= distance / 16 + 1, "Ordinary input crosses every requested horizontal cube boundary");
        context.takeScreenshot("neptune-cubic-walk-destination-immediate");
        context.waitFor(client -> surfaceReady(client, endpoint), 600);
        require(samples[1] == 0, "Every grounded movement sample has a real GPU mesh under the actor");
        context.takeScreenshot("neptune-cubic-walk-destination");
        context.runOnClient(client -> {
            var metrics = ClientCubeStreams.meshMetrics().orElseThrow();
            require(metrics.airSkipped() > 0 && metrics.certifiedLightBuilds() > 0, "Air bypass and certified nonempty lighting both execute in the real walking world");
            NeptuneMod.LOGGER.info("CUBIC WALK RENDER RESULT: walkingMs={} finalSurfaceWaitMs={} metrics={}", walkedNanos / 1_000_000.0,
                (System.nanoTime() - started - walkedNanos) / 1_000_000.0, metrics);
        });
        game.getServer().runOnServer(server -> {
            var actor = CubeSurvivalInputChecks.player(server); var authority = CubeWorldAuthority.of(server.getOverworld());
            require(actor.isAlive() && actor.isOnGround() && !CubeActorHolds.held(actor) && !actor.getAbilities().flying,
                "Native server movement reaches real support without flight or prepared actor relocation");
            require(Math.hypot(actor.getX() - endpoint.getX() - 0.5, actor.getZ() - endpoint.getZ() - 0.5) < 0.3
                && Math.abs(actor.getY() - endpoint.getY()) < 0.03 && authority.ready(actor.getBoundingBox(), Vec3d.ZERO, actor.getStepHeight()),
                "Server and client agree on the reached independently streamed endpoint");
            require(server.getOverworld().getChunk(actor.getBlockPos().down()).getBlockState(actor.getBlockPos().down()).isAir(),
                "The ordinary walk is supported by cubes, not native host terrain");
            savedPosition[0] = actor.getX(); savedPosition[1] = actor.getY(); savedPosition[2] = actor.getZ();
            NeptuneMod.LOGGER.info("CUBIC NATURAL WALK STREAM PASS: routeSteps={} visitedCubes={} samples={} missingGroundMeshSamples={} elapsedMs={} endpoint={} authority={}; no fixture blocks/items or actor velocity/flight/teleport writes during route; endpoint used for actual quit/reopen",
                points.size() - 1, visited.size(), samples[0], samples[1], (System.nanoTime() - started) / 1_000_000.0, actor.getEntityPos(), authority.metrics());
        });
    }

    private static void verifyEmptySnapshots(net.minecraft.world.chunk.PalettesFactory palettes) {
        var position = new CubePosition(0, 0, 0); var section = new net.minecraft.world.chunk.ChunkSection(palettes);
        section.setBlockState(0, 0, 0, net.minecraft.block.Blocks.CAVE_AIR.getDefaultState());
        section.setBlockState(1, 0, 0, net.minecraft.block.Blocks.VOID_AIR.getDefaultState());
        try {
            var air = new NativeCubeSnapshot(position, section);
            require(air.isEmpty() && NativeCubeSnapshot.decode(air.encode(palettes), palettes).isEmpty(), "All native air variants remain empty after palette serialization");
            for (var block : new net.minecraft.block.Block[]{net.minecraft.block.Blocks.STONE, net.minecraft.block.Blocks.WATER,
                net.minecraft.block.Blocks.LAVA, net.minecraft.block.Blocks.TORCH, net.minecraft.block.Blocks.OAK_LEAVES, net.minecraft.block.Blocks.CHEST}) {
                section.setBlockState(2, 0, 0, block.getDefaultState());
                var nonempty = new NativeCubeSnapshot(position, section);
                require(!nonempty.isEmpty() && !NativeCubeSnapshot.decode(nonempty.encode(palettes), palettes).isEmpty(), "Sparse material/fluid/model/block-entity palettes cannot take the air path: " + block);
                section.setBlockState(2, 0, 0, net.minecraft.block.Blocks.AIR.getDefaultState());
                require(!nonempty.isEmpty() && air.isEmpty() && new NativeCubeSnapshot(position, section).isEmpty(), "Defensive snapshots and recalculated counts survive removal of the last nonair block");
            }
        } catch (java.io.IOException failure) { throw new AssertionError(failure); }
        NeptuneMod.LOGGER.info("CUBIC EMPTY PALETTE PASS: mixed air, sparse solid/water/lava/torch/leaves/chest, serialized counts and immutable last-block removal");
    }

    private static boolean surfaceReady(net.minecraft.client.MinecraftClient client, BlockPos feet) {
        var view = ClientCubeStreams.view(CubeRole.VISUAL).orElseThrow();
        var known = ClientCubeStreams.state().positions(CubeRole.VISUAL);
        int missing = 0;
        for (int dz = -4; dz <= 4; dz++) { for (int dx = -4; dx <= 4; dx++) {
            int x = Math.floorDiv(feet.getX(), 16) * 16 + dx * 16 + 8, z = Math.floorDiv(feet.getZ(), 16) * 16 + dz * 16 + 8;
            boolean found = false;
            for (int y = feet.getY() + 32; y >= feet.getY() - 32; y--) {
                var cube = CubePosition.fromBlock(x, y, z);
                if (!known.contains(cube)) { missing++; found = true; break; }
                var state = view.getBlockState(new BlockPos(x, y, z));
                if (!state.isAir() && !state.isIn(net.minecraft.registry.tag.BlockTags.LEAVES) && !state.isIn(net.minecraft.registry.tag.BlockTags.LOGS)) {
                    if (!CubeSceneRenderer.hasMesh(cube)) { missing++; }
                    found = true; break;
                }
            }
            require(found, "Actual natural floor lies within the unchanged bounded surface probe");
        } }
        require(ClientCubeStreams.meshMetrics().orElseThrow().failure().isEmpty(), "Surface rendering has no scheduler failure");
        return missing == 0;
    }

    private static Map<CubePosition, NativeCubeSnapshot> prepareRouteData(ClientGameTestContext context, TestSingleplayerContext game) {
        var prepared = new AtomicReference<java.util.concurrent.CompletableFuture<Void>>();
        var snapshots = new HashMap<CubePosition, NativeCubeSnapshot>(); long[] bytes = {0};
        game.getServer().runOnServer(server -> {
            var origin = CubeSurvivalInputChecks.player(server).getBlockPos(); var repository = CubeSavedBootstrap.repository(server).orElseThrow();
            var chain = java.util.concurrent.CompletableFuture.<Void>completedFuture(null); int cubes = 0;
            for (int y = Math.floorDiv(origin.getY() - 33, 16); y <= Math.floorDiv(origin.getY() + 35, 16); y++) {
                for (int z = Math.floorDiv(origin.getZ() - 24, 16); z <= Math.floorDiv(origin.getZ() + 24, 16); z++) {
                    for (int x = Math.floorDiv(origin.getX() - 128, 16); x <= Math.floorDiv(origin.getX() + 8, 16); x++) {
                        var key = new CubePosition(x, y, z); cubes++;
                        chain = chain.thenCompose(ignored -> repository.acquire(key).thenAccept(lease -> {
                            try (lease) {
                                var snapshot = lease.value(); long next = Math.addExact(bytes[0], snapshot.estimatedResidentBytes());
                                require(next <= 64L * 1048576, "Detached route palettes stay within their explicit64MiB test budget");
                                snapshots.put(key, snapshot); bytes[0] = next;
                            }
                        }));
                    }
                }
            }
            require(cubes <= 256, "Route planning has a bounded server-only palette acquisition budget");
            prepared.set(chain);
            NeptuneMod.LOGGER.info("CUBIC LONG WALK PLANNING: {} server-only source cubes acquired sequentially for route discovery; client visual/physics/sky demands unchanged; not a cold-generation performance benchmark", cubes);
        });
        context.waitFor(client -> prepared.get().isDone(), 6000); prepared.get().join();
        NeptuneMod.LOGGER.info("CUBIC LONG WALK PALETTES: detached immutable snapshots={} chargedBytes={} maximumBytes=67108864; lease visibility is not used after release, references discarded after planning", snapshots.size(), bytes[0]);
        return Map.copyOf(snapshots);
    }
    private static List<BlockPos> plan(NativeCubeRepository repository, BlockPos origin, int distance, Map<CubePosition, NativeCubeSnapshot> planned) {
        int forward = distance == 128 ? -1 : 1;
        var parent = new HashMap<BlockPos, BlockPos>(); var queue = new ArrayDeque<BlockPos>();
        origin = origin.toImmutable(); queue.add(origin); parent.put(origin, origin);
        while (!queue.isEmpty() && parent.size() < 20000) {
            var current = queue.removeFirst();
            if ((current.getX() - origin.getX()) * forward >= distance) {
                var result = new ArrayList<BlockPos>();
                for (var position = current; !position.equals(origin); position = parent.get(position)) { result.add(position); }
                result.add(origin); Collections.reverse(result);
                NeptuneMod.LOGGER.info("CUBIC NATURAL WALK ROUTE: start{} end{} steps={} examined={}; actual immutable source palettes only", origin, current, result.size() - 1, parent.size());
                return List.copyOf(result);
            }
            for (var direction : new Direction[]{forward > 0 ? Direction.EAST : Direction.WEST, Direction.SOUTH, Direction.NORTH, forward > 0 ? Direction.WEST : Direction.EAST}) {
                for (int dy : new int[]{0, 1, -1, -2, -3, -4, -5, -6}) {
                    var next = current.offset(direction).up(dy);
                    int progress = (next.getX() - origin.getX()) * forward;
                    if (progress < -8 || progress > distance || Math.abs(next.getZ() - origin.getZ()) > 24
                        || Math.abs(next.getY() - origin.getY()) > (distance == 128 ? 32 : 12) || parent.containsKey(next)) { continue; }
                    if (!standable(repository, next, planned) || (dy > 0 && !air(repository, current.up(2), planned))) { continue; }
                    boolean descentClear = true;
                    for (int height = 2; height <= -dy + 1; height++) {
                        if (!air(repository, next.up(height), planned)) { descentClear = false; break; }
                    }
                    if (!descentClear) { continue; }
                    parent.put(next, current); queue.addLast(next); break;
                }
            }
        }
        throw new AssertionError("No bounded ordinary walking route across" + distance + " blocks of real forest; examined=" + parent.size());
    }
    private static boolean standable(NativeCubeRepository repository, BlockPos feet, Map<CubePosition, NativeCubeSnapshot> planned) {
        var support = state(repository, feet.down(), planned);
        return support != null && support.getFluidState().isEmpty() && support.isFullCube(repository.view(), feet.down())
            && air(repository, feet, planned) && air(repository, feet.up(), planned);
    }
    private static boolean air(NativeCubeRepository repository, BlockPos position, Map<CubePosition, NativeCubeSnapshot> planned) { var value = state(repository, position, planned); return value != null && value.isAir(); }
    private static BlockState state(NativeCubeRepository repository, BlockPos position, Map<CubePosition, NativeCubeSnapshot> planned) {
        var key = CubePosition.fromBlock(position.getX(), position.getY(), position.getZ());
        return Optional.ofNullable(planned.get(key)).or(() -> repository.resident(key))
            .map(value -> value.blockState(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16))).orElse(null);
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
