package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeInterestController;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.ServerCubeStreams;
import dev.neptune.world.cubic.CubeWorldAuthority;
import dev.neptune.world.cubic.NativeCubeRepository;
import dev.neptune.world.cubic.ServerCubeInterest;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.entity.MovementType;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Actual native world/actor reads and collision over independent cubes, without changing column height. */
public final class CubePhysicsGameTest implements FabricClientGameTest {
    private static final CubePosition HIGH = CubePosition.fromBlock(0, 9048, 0), LOW = CubePosition.fromBlock(0, -10952, 0);

    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubePhysicsSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-cube-physics-diagnostic-v1");
        var repository = new AtomicReference<NativeCubeRepository>(); var interest = new AtomicReference<ServerCubeInterest>();
        var closed = new AtomicBoolean();
        var meshCache = new AtomicReference<CubeMeshScheduler>();
        var previousOwnership = new AtomicReference<java.util.Set<CubePosition>>(java.util.Set.of());
        var ownershipChecks = new java.util.concurrent.atomic.AtomicInteger();
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Independent Cube Physics Diagnostic"); creator.setSeed("1313165396");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow()
                .getValue().equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            var ready = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
                game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
                if (!ready.get()) { context.waitTicks(1); }
            }
            require(ready.get(), "Viewer negotiated native cube delivery");
            game.getServer().runOnServer(server -> {
                try {
                    var directory = Path.of(System.getProperty("neptune.test.project"), "build", "cube-physics-diagnostics"); Files.createDirectories(directory);
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biome = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS);
                    var store = new NativeCubeRepository(Files.createTempDirectory(directory, "physics-"), definition, 32L * 1048576,
                        new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), palettes,
                        position -> fixture(position, position.y() > 0 ? HIGH : LOW, palettes, biome));
                    repository.set(store);
                    interest.set(new ServerCubeInterest(server, server.getPlayerManager().getPlayerList().getFirst(), store, palettes,
                        new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16),
                        new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16),
                        new dev.neptune.cubic.CubeRoleBudgets(256, 16L * 1048576, 256, 16L * 1048576)));
                    net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(current -> {
                        if (current != server) { return; }
                        var authority = CubeWorldAuthority.of(current.getOverworld());
                        if (authority == null) { previousOwnership.set(java.util.Set.of()); return; }
                        var positions = interest.get().physicsPositions();
                        for (var key : positions) { require(authority.contains(new BlockPos(key.minBlockX(), key.minBlockY(), key.minBlockZ())), "New source ownership is published before the next world tick"); }
                        for (var key : previousOwnership.get()) {
                            if (!positions.contains(key)) { require(!authority.contains(new BlockPos(key.minBlockX(), key.minBlockY(), key.minBlockZ())), "Retired source ownership cannot outlive its domain for a world tick"); }
                        }
                        previousOwnership.set(positions); ownershipChecks.incrementAndGet();
                    });
                } catch (IOException problem) { throw new AssertionError("Create cube physics repository", problem); }
            });
            for (var center : java.util.List.of(HIGH, LOW)) {
                game.getServer().runOnServer(server -> {
                    interest.get().movePhysics(center, 2, 2);
                    CubeWorldAuthority.attach(server.getOverworld(), authority(server.getOverworld(), definition, center,
                        server.getPlayerManager().getPlayerList().getFirst().getUuid(), interest.get().physicsSource()));
                    interest.get().move(center, 2, 2);
                });
                settle(context, game, interest.get(), 125);
                game.getServer().runOnServer(server -> {
                    var world = server.getOverworld(); var floor = new BlockPos(8, center.minBlockY() + 7, 8);
                    var before = dev.neptune.test.CubeColumnProbe.snapshot();
                    for (int query = 0; query < 1000; query++) {
                        require(world.getBlockState(floor).isOf(Blocks.GRASS_BLOCK), "Server full-Y cube block read");
                        require(world.getFluidState(new BlockPos(2, center.minBlockY() + 8, 2)).isOf(net.minecraft.fluid.Fluids.WATER), "Server full-Y cube water read");
                        require(world.getChunkAsView(0, 0).getBlockState(floor).isOf(Blocks.GRASS_BLOCK), "Native collision view routes full-Y query");
                    }
                    var after = dev.neptune.test.CubeColumnProbe.snapshot();
                    require(after.requests() == before.requests() && after.createRequests() == before.createRequests()
                        && after.loaders() == before.loaders(), "3000 direct cube queries issue zero native column requests or loader admissions");
                    require(after.maximumVerticalSections() <= 254, "No native column container constructed at expanded cube height");
                    NeptuneMod.LOGGER.info("CUBE PHYSICS COLUMN QUERY PASS: center={},3000 reads,no request/loader delta; before={}, after={}, holders={}", center, before, after, world.getChunkManager().getLoadedChunkCount());
                });
                context.runOnClient(client -> {
                    require(ClientCubeStreams.state().metrics(dev.neptune.cubic.CubeRole.PHYSICS).residentCubes() == 125, "All125 independently owned physics cubes received");
                    CubeWorldAuthority.attach(client.world, authority(client.world, definition, center, client.player.getUuid(), ClientCubeStreams.physicsSource()));
                    var floor = new BlockPos(8, center.minBlockY() + 7, 8);
                    require(client.world.getBlockState(floor).isOf(Blocks.GRASS_BLOCK), "Client world full-Y authoritative read");
                    require(client.world.getFluidState(new BlockPos(2, center.minBlockY() + 8, 2)).isOf(net.minecraft.fluid.Fluids.WATER), "Client world authoritative water read");
                    meshCache.set(CubeMeshScheduler.activate(position -> new CubeRenderRegion.Light(15, 0, true)));
                    meshCache.get().move(center, 1, 1);
                });
                game.getServer().runCommand("tp @a 8.5 " + (center.minBlockY() + 8) + " 8.5 0 0");
                game.getServer().runCommand("gamemode survival @a");
                context.waitFor(client -> client.player != null && Math.abs(client.player.getY() - center.minBlockY() - 8) < 0.01 && client.player.isOnGround(), 1200);
                context.waitTicks(25);
                verifyStanding(context, game, center, "initial");
                var editLease = new AtomicReference<CubeResidency.Lease<dev.neptune.world.cubic.NativeCubeSnapshot>>();
                var edit = new AtomicReference<java.util.concurrent.CompletableFuture<dev.neptune.world.cubic.NativeCubeSnapshot>>();
                game.getServer().runOnServer(server -> {
                    var request = repository.get().acquire(center);
                    require(request.isDone() && !request.isCompletedExceptionally(), "Already pinned physics cube acquires without blocking");
                    editLease.set(request.getNow(null));
                    edit.set(repository.get().setBlock(editLease.get(), new BlockPos(8, center.minBlockY() + 7, 8), Blocks.AIR.getDefaultState()));
                });
                context.waitFor(client -> edit.get().isDone(), 1200); edit.get().join();
                game.getServer().runOnServer(server -> {
                    var floor = new BlockPos(8, center.minBlockY() + 7, 8);
                    require(repository.get().resident(center).orElseThrow().blockState(8, 7, 8).isAir(), "Unpublished durable palette really changed");
                    require(server.getOverworld().getBlockState(floor).isOf(Blocks.GRASS_BLOCK), "Server physics exposes the ACKed palette, not a newer repository version");
                    edit.set(repository.get().setBlock(editLease.get(), floor, Blocks.GRASS_BLOCK.getDefaultState()));
                });
                context.runOnClient(client -> require(client.world.getBlockState(new BlockPos(8, center.minBlockY() + 7, 8)).isOf(Blocks.GRASS_BLOCK),
                    "Client physics retains the same acknowledged version during an unpublished durable replacement"));
                context.waitFor(client -> edit.get().isDone(), 1200); edit.get().join();
                game.getServer().runOnServer(server -> {
                    editLease.get().close();
                    NeptuneMod.LOGGER.info("CUBE PHYSICS ACK VERSION PASS: newer durable floor removal stays unpublished on both physics peers until explicit acknowledged refresh");
                });
                verifyStanding(context, game, center, "after unpublished version probe");
                game.getServer().runOnServer(server -> {
                    int rejected = 0;
                    try { interest.get().movePhysics(new CubePosition(center.x() + 10, center.y(), center.z()), 2, 2); }
                    catch (IllegalStateException expected) { rejected++; }
                    try { interest.get().closeGracefully(); }
                    catch (IllegalStateException expected) { rejected++; }
                    try { ServerCubeStreams.open(server, server.getPlayerManager().getPlayerList().getFirst(), net.minecraft.world.World.OVERWORLD.getValue(), definition); }
                    catch (IllegalStateException expected) { rejected++; }
                    require(rejected == 3 && interest.get().physicsMetrics().status() == CubeInterestController.Status.RUNNING
                        && interest.get().physicsMetrics().desiredCubes() == 125, "Unsafe retirement/End/replacement reject before changing current support");
                    NeptuneMod.LOGGER.info("CUBE PHYSICS SAFE WITHDRAWAL PASS: current support cannot be retired, ended or replaced under a live survival actor");
                });
                context.runOnClient(client -> client.options.forwardKey.setPressed(true));
                context.waitTicks(8);
                context.runOnClient(client -> client.options.forwardKey.setPressed(false));
                context.waitTicks(10);
                verifyStanding(context, game, center, "walk");
                context.runOnClient(client -> require(client.player.getZ() > 9, "Real client input advances native player over cube floor"));
                context.runOnClient(client -> client.getNetworkHandler().sendPacket(new net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket.PositionAndOnGround(
                    client.player.getX() + 80, client.player.getY(), client.player.getZ(), true, false)));
                context.waitTicks(10);
                verifyStanding(context, game, center, "after unavailable network move");
                game.getServer().runOnServer(server -> {
                    var world = server.getOverworld(); var player = server.getPlayerManager().getPlayerList().getFirst();
                    var before = player.getEntityPos(); var authority = CubeWorldAuthority.of(world);
                    player.move(MovementType.SELF, new Vec3d(0, -1, 0));
                    require(Math.abs(player.getY() - before.y) < 0.001, "Native collision prevents movement through independently stored floor");
                    long blocked = authority.metrics().blockedMoves();
                    player.move(MovementType.SELF, new Vec3d(80, 0, 0));
                    require(player.getEntityPos().squaredDistanceTo(before) < 0.001 && authority.metrics().blockedMoves() == blocked + 1,
                        "Swept movement into unavailable support is held without fabricated air");
                    require(authority.metrics().networkHolds() > 0, "Actual C2S movement packet held using native teleport handshake");
                    float health = player.getHealth();
                    player.setPosition(before.x, definition.minimumY() - 65, before.z);
                    player.attemptTickInVoid();
                    require(player.getHealth() <= health - 4, "Native void damage still applies below dataset minimum minus64");
                    player.setPosition(before); player.setHealth(health);
                    require(world.getHeight() == 4064 && world.getBottomY() == -2032, "No dense 1536-section world height substitution");
                    require(CubeWorldAuthority.of(server.getWorld(net.minecraft.world.World.NETHER)) == null
                        && CubeWorldAuthority.of(server.getWorld(net.minecraft.world.World.END)) == null, "Vanilla Nether/End have no cube authority");
                    NeptuneMod.LOGGER.info("CUBE PHYSICS NATIVE COLLISION PASS: center={}, playerY={}, nativeColumns={}, authority={}", center, player.getY(), world.getChunkManager().getLoadedChunkCount(), authority.metrics());
                    NeptuneMod.LOGGER.info("CUBE PHYSICS COLUMN CARRIER OBSERVATION: {}", dev.neptune.test.CubeColumnProbe.snapshot());
                });
                game.getServer().runCommand("tp @a 0.5 " + (center.minBlockY() + 8.5) + " 13.5 -90 0");
                context.waitFor(client -> Math.abs(client.player.getX() - 0.5) < 0.1 && client.player.isOnGround(), 1200);
                game.getServer().runOnServer(server -> interest.get().followPlayer(true));
                context.runOnClient(client -> meshCache.get().followPlayer(true));
                context.runOnClient(client -> client.options.forwardKey.setPressed(true));
                context.waitFor(client -> client.player.getX() > 17, 240);
                context.runOnClient(client -> client.options.forwardKey.setPressed(false));
                context.waitTicks(4);
                context.runOnClient(client -> require(client.player.getY() >= center.minBlockY() + 16 && client.player.isOnGround(), "Client crosses horizontal and vertical16-block boundaries using native slab stepping"));
                game.getServer().runOnServer(server -> {
                    var player = server.getPlayerManager().getPlayerList().getFirst();
                    require(player.getX() > 16 && player.getY() >= center.minBlockY() + 16 && player.isOnGround(), "Server validates stepped movement across two cube axes");
                    NeptuneMod.LOGGER.info("CUBE PHYSICS CROSS-BOUNDARY STEP PASS: center={}, nativePlayer={}", center, player.getEntityPos());
                });
                context.runOnClient(client -> client.options.forwardKey.setPressed(true));
                context.waitFor(client -> client.player.getX() > 65, 1200);
                context.runOnClient(client -> client.options.forwardKey.setPressed(false));
                context.waitTicks(4);
                settle(context, game, interest.get(), 125);
                context.runOnClient(client -> {
                    require(client.player.getY() >= center.minBlockY() + 16 && client.player.isOnGround(), "Automatic client support crosses the former fixed domain boundary");
                    client.player.setYaw(90);
                    client.options.forwardKey.setPressed(true);
                });
                context.waitFor(client -> client.player.getX() < 18, 1200);
                context.runOnClient(client -> client.options.forwardKey.setPressed(false));
                context.waitTicks(4);
                settle(context, game, interest.get(), 125);
                game.getServer().runOnServer(server -> {
                    var player = server.getPlayerManager().getPlayerList().getFirst();
                    require(player.getX() < 19 && player.getX() > 16 && player.getY() >= center.minBlockY() + 16 && player.isOnGround(),
                        "Native server validates an automatic outward/reverse multi-cube walk");
                    interest.get().followPlayer(false);
                    NeptuneMod.LOGGER.info("CUBE PHYSICS AUTOMATIC FOLLOW PASS: center={}, walked pastX65 and returned, nativePlayer={}, visual={}, physics={}",
                        center, player.getEntityPos(), interest.get().metrics(), interest.get().physicsMetrics());
                });
                context.runOnClient(client -> meshCache.get().followPlayer(false));
                context.waitFor(client -> {
                    require(meshCache.get().metrics().failure().isEmpty(), "Expanded native mesh cache remains healthy");
                    return CubeSceneRenderer.meshes() >= 3 && meshCache.get().metrics().globalClaims() == 0;
                }, 1200);
                context.runOnClient(client -> { client.player.setYaw(90); client.player.setPitch(60); });
                context.waitTicks(4);
                context.takeScreenshot(center.equals(HIGH) ? "neptune-cube-physics-high" : "neptune-cube-physics-low");
                game.getServer().runCommand("tp @a 2.5 " + (center.minBlockY() + 8) + " 2.5 0 0");
                context.waitFor(client -> client.player.isTouchingWater(), 1200);
                context.waitTicks(5);
                game.getServer().runOnServer(server -> {
                    var player = server.getPlayerManager().getPlayerList().getFirst();
                    require(player.isTouchingWater(), "Native server fluid movement scans independent cube water at full Y");
                    NeptuneMod.LOGGER.info("CUBE PHYSICS FLUID CONTACT PASS: center={}, nativePlayer={}", center, player.getEntityPos());
                });
                game.getServer().runCommand("tp @a 8.5 " + (center.minBlockY() + 8) + " 8.5 0 0");
                context.waitFor(client -> Math.abs(client.player.getX() - 8.5) < 0.1 && Math.abs(client.player.getY() - center.minBlockY() - 8) < 0.01 && client.player.isOnGround(), 1200);
                game.getServer().runOnServer(server -> interest.get().move(new CubePosition(center.x() + 2, center.y(), center.z()), 0, 0));
                settle(context, game, interest.get(), 1);
                context.waitTicks(20);
                verifyStanding(context, game, center, "after visual Forget");
                context.runOnClient(client -> {
                    require(ClientCubeStreams.state().metrics(dev.neptune.cubic.CubeRole.VISUAL).residentCubes() == 1
                        && ClientCubeStreams.state().metrics(dev.neptune.cubic.CubeRole.PHYSICS).residentCubes() == 125,
                        "Visual unload leaves125 independently streamed physics memberships");
                    require(client.world.getBlockState(new BlockPos(8, center.minBlockY() + 7, 8)).isOf(Blocks.GRASS_BLOCK), "Independent client physics pin retains the floor after visual Forget");
                    NeptuneMod.LOGGER.info("CUBE PHYSICS ROLE CLIENT PASS: center={}, visual={}, physics={}, aggregate={}", center,
                        ClientCubeStreams.state().metrics(dev.neptune.cubic.CubeRole.VISUAL), ClientCubeStreams.state().metrics(dev.neptune.cubic.CubeRole.PHYSICS),
                        ClientCubeStreams.state().metrics());
                    CubeMeshScheduler.reset();
                });
                game.getServer().runOnServer(server -> {
                    require(repository.get().residencyMetrics().activeLeases() == 126, "Exactly125 physics and one visual lease survive independent visual retirement");
                    NeptuneMod.LOGGER.info("CUBE PHYSICS ROLE SERVER PASS: center={}, visual={}, physics={}, residency={}", center,
                        interest.get().metrics(), interest.get().physicsMetrics(), repository.get().residencyMetrics());
                });
                game.getServer().runCommand("gamemode creative @a");
                game.getServer().runCommand("tp @a 0 48 0");
                context.waitFor(client -> client.player != null && client.player.getY() > 40 && client.player.getY() < 80, 1200);
                context.runOnClient(client -> {
                    CubeWorldAuthority.of(client.world).close();
                    require(CubeWorldAuthority.of(client.world) == null, "Direct owner close removes client world hooks as well as physics pins");
                });
                game.getServer().runOnServer(server -> CubeWorldAuthority.detach(server.getOverworld()));
            }
            game.getServer().runOnServer(server -> interest.get().closeGracefully());
            context.waitFor(client -> interest.get().closed().isDone(), 1200); interest.get().closed().join();
            game.getServer().runOnServer(server -> {
                require(ownershipChecks.get() > 100, "Dynamic source/domain publication is checked throughout actual walking and role retirement");
                NeptuneMod.LOGGER.info("CUBE DYNAMIC OWNERSHIP PUBLICATION PASS: {} owner-tick comparisons of pending/applied/retired keys", ownershipChecks.get());
                require(repository.get().residencyMetrics().activeLeases() == 0, "All visual and physics leases released");
                try { repository.get().close(); closed.set(true); } catch (IOException problem) { throw new AssertionError(problem); }
            });
        } finally {
            context.runOnClient(client -> { client.options.forwardKey.setPressed(false); CubeMeshScheduler.reset(); CubeWorldAuthority.detachClientWorldsExcept(null); });
            if (repository.get() != null && !closed.get()) { try { repository.get().close(); } catch (IOException problem) { throw new AssertionError(problem); } }
        }
        NeptuneMod.LOGGER.info("CUBE PHYSICS LIFECYCLE PASS: native World reads, survival player support/walking/collision at9048/-10952, independent visual/physics lifetime");
    }
    private static dev.neptune.world.cubic.NativeCubeSnapshot fixture(CubePosition position, CubePosition center, PalettesFactory palettes, net.minecraft.registry.entry.RegistryEntry<net.minecraft.world.biome.Biome> biome) {
        net.minecraft.world.chunk.ChunkSection section;
        if (Math.abs(position.x() - center.x()) <= 2 && Math.abs(position.y() - center.y()) <= 1 && Math.abs(position.z() - center.z()) <= 2) {
            section = CubeMeshGameTest.fixture(position, center, palettes, biome).copySection();
        }
        else {
            var biomes = palettes.getBiomeContainer();
            for (int y = 0; y < 4; y++) { for (int z = 0; z < 4; z++) { for (int x = 0; x < 4; x++) { biomes.set(x, y, z, biome); } } }
            section = new net.minecraft.world.chunk.ChunkSection(palettes.getBlockStateContainer(), biomes);
        }
        for (int y = 0; y < 16; y++) { for (int z = 0; z < 16; z++) { for (int x = 0; x < 16; x++) {
            int px = (position.x() - center.x()) * 16 + x, py = (position.y() - center.y()) * 16 + y, pz = (position.z() - center.z()) * 16 + z;
            if (px >= 18 && px <= 96 && pz >= 12 && pz <= 14 && py == 16) { section.setBlockState(x, y, z, Blocks.STONE.getDefaultState()); }
            if (px >= 0 && px <= 17 && pz >= 12 && pz <= 14) {
                int surface = 8 + px / 2;
                if (py >= 7 && py < surface) { section.setBlockState(x, y, z, Blocks.STONE.getDefaultState()); }
                else if (py == surface) { section.setBlockState(x, y, z, px % 2 == 0 ? Blocks.OAK_SLAB.getDefaultState() : Blocks.STONE.getDefaultState()); }
            }
        } } }
        return new dev.neptune.world.cubic.NativeCubeSnapshot(position, section);
    }
    private static CubeWorldAuthority authority(net.minecraft.world.World world, CubeWorldDefinition definition, CubePosition center, java.util.UUID actor, CubeWorldAuthority.Source source) {
        return new CubeWorldAuthority(world, definition, Set.of(actor), source);
    }
    private static void verifyStanding(ClientGameTestContext context, TestSingleplayerContext game, CubePosition center, String phase) {
        context.runOnClient(client -> {
            require(client.player.isAlive() && !client.player.noClip && !client.player.getAbilities().flying && !client.player.getAbilities().invulnerable,
                "Ordinary survival client actor " + phase);
            require(Math.abs(client.player.getY() - center.minBlockY() - 8) < 0.01 && client.player.isOnGround(), "Client native floor at " + phase + ": " + client.player.getY());
        });
        game.getServer().runOnServer(server -> {
            var player = server.getPlayerManager().getPlayerList().getFirst();
            require(player.isAlive() && !player.noClip && !player.getAbilities().invulnerable && Math.abs(player.getY() - center.minBlockY() - 8) < 0.01 && player.isOnGround(),
                "Server survival actor remains supported at " + phase + ": " + player.getY());
            require(CubeWorldAuthority.of(server.getOverworld()).metrics().voidQueries() > 0, "Native void logic queries the dataset bottom");
        });
    }
    private static void settle(ClientGameTestContext context, TestSingleplayerContext game, ServerCubeInterest visual, int visualCount) {
        var settled = new AtomicBoolean();
        for (int tick = 0; tick < 2400 && !settled.get(); tick++) {
            game.getServer().runOnServer(server -> {
                var render = visual.metrics(); var body = visual.physicsMetrics();
                require(render.status() == CubeInterestController.Status.RUNNING && body.status() == CubeInterestController.Status.RUNNING, "Live physics/visual interest");
                settled.set(render.visibleDesiredCubes() == visualCount && render.trackedCubes() == visualCount && render.pendingTransfers() == 0
                    && body.visibleDesiredCubes() == 125 && body.trackedCubes() == 125 && body.queuedCompletions() == 0
                    && body.pendingLoads() == 0 && body.pendingTransfers() == 0);
            });
            if (!settled.get()) { context.waitTicks(1); }
        }
        require(settled.get(), "Bounded125-cube physics and requested visual window settle");
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
