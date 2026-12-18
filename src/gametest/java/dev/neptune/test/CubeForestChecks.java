package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.block.*;
import net.minecraft.item.*;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.chunk.PalettesFactory;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

final class CubeForestChecks {
    record Proof(BlockPos mined, Item planks, CubeCraftingChecks.Proof crafting) { }
    private record Site(BlockPos log, BlockPos feet, Direction face) { }
    static Proof beforeQuit(ClientGameTestContext context, TestSingleplayerContext game) {
        var site = new AtomicReference<Site>(); var original = new double[3];
        game.getServer().runOnServer(server -> {
            var player = CubeSurvivalInputChecks.player(server); original[0] = player.getX(); original[1] = player.getY(); original[2] = player.getZ();
            require(player.getInventory().isEmpty(), "Natural wood progression begins with an empty native inventory");
            var repository = CubeSavedBootstrap.repository(server).orElseThrow(); var at = player.getBlockPos(); var center = CubePosition.fromBlock(at.getX(), at.getY(), at.getZ());
            for (int dy = -2; dy <= 1 && site.get() == null; dy++) { for (int dz = -3; dz <= 3 && site.get() == null; dz++) { for (int dx = -3; dx <= 3 && site.get() == null; dx++) {
                var cube = new CubePosition(center.x() + dx, center.y() + dy, center.z() + dz); var snapshot = repository.resident(cube).orElse(null); if (snapshot == null) { continue; }
                for (int index = 0; index < 4096 && site.get() == null; index++) {
                    int lx = index % 16, ly = index / 256, lz = index / 16 % 16;
                    if (!snapshot.blockState(lx, ly, lz).isIn(BlockTags.LOGS)) { continue; }
                    var log = new BlockPos(cube.minBlockX() + lx, cube.minBlockY() + ly, cube.minBlockZ() + lz);
                    if (!soil(state(repository, log.down()))) { continue; }
                    for (var direction : Direction.Type.HORIZONTAL) {
                        var feet = log.offset(direction);
                        if (soil(state(repository, feet.down())) && air(repository, feet) && air(repository, feet.up())) { site.set(new Site(log, feet, direction)); break; }
                    }
                }
            } } }
            require(site.get() != null, "The actual newly born geographic world contains a naturally rooted accessible tree");
        });
        verifyOrder(context, game, site.get().log);
        travel(context, game, site.get().feet.getX() + 0.5, site.get().feet.getY() + 0.01, site.get().feet.getZ() + 0.5);
        var target = site.get().log; var face = site.get().face;
        context.runOnClient(client -> {
            var hit = Vec3d.ofCenter(target).add(Vec3d.of(face.getVector()).multiply(0.5)); var delta = hit.subtract(client.player.getEyePos());
            client.player.setYaw((float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90));
            client.player.setPitch((float) -Math.toDegrees(Math.atan2(delta.y, Math.hypot(delta.x, delta.z))));
            client.crosshairTarget = new BlockHitResult(hit, face, target, false);
        });
        var targetCube = CubePosition.fromBlock(target.getX(), target.getY(), target.getZ());
        context.waitFor(client -> {
            var metrics = dev.neptune.client.cubic.ClientCubeStreams.meshMetrics().orElseThrow();
            require(metrics.failure().isEmpty(), "Natural tree rendering has no mesh failure: " + metrics.failure());
            var view = dev.neptune.client.cubic.ClientCubeStreams.view(CubeRole.VISUAL).orElseThrow();
            var known = dev.neptune.client.cubic.ClientCubeStreams.state().positions(CubeRole.VISUAL);
            var feet = site.get().feet;
            for (int dz = -1; dz <= 1; dz++) { for (int dx = -1; dx <= 1; dx++) {
                int x = Math.floorDiv(feet.getX(), 16) * 16 + dx * 16 + 8, z = Math.floorDiv(feet.getZ(), 16) * 16 + dz * 16 + 8;
                boolean surface = false;
                for (int y = feet.getY() + 32; y >= feet.getY() - 32; y--) {
                    var position = new BlockPos(x, y, z); var cube = CubePosition.fromBlock(x, y, z);
                    if (!known.contains(cube)) { return false; }
                    if (!view.getBlockState(position).isAir()) {
                        if (!dev.neptune.client.cubic.CubeSceneRenderer.hasMesh(cube)) { return false; }
                        surface = true; break;
                    }
                }
                if (!surface) { return false; }
            } }
            return dev.neptune.client.cubic.CubeSceneRenderer.hasMesh(targetCube);
        }, 6000);
        var surfaceChecks = new AtomicInteger();
        context.waitFor(client -> {
            var view = dev.neptune.client.cubic.ClientCubeStreams.view(CubeRole.VISUAL).orElseThrow();
            var known = dev.neptune.client.cubic.ClientCubeStreams.state().positions(CubeRole.VISUAL);
            var feet = site.get().feet; var missing = new LinkedHashSet<CubePosition>();
            for (int dz = -4; dz <= 4; dz++) { for (int dx = -4; dx <= 4; dx++) {
                int x = Math.floorDiv(feet.getX(), 16) * 16 + dx * 16 + 8, z = Math.floorDiv(feet.getZ(), 16) * 16 + dz * 16 + 8;
                boolean ground = false, unknown = false;
                for (int y = feet.getY() + 32; y >= feet.getY() - 32; y--) {
                    var cube = CubePosition.fromBlock(x, y, z);
                    if (!known.contains(cube)) { missing.add(cube); unknown = true; break; }
                    var state = view.getBlockState(new BlockPos(x, y, z));
                    if (!state.isAir() && !state.isIn(BlockTags.LEAVES) && !state.isIn(BlockTags.LOGS)) {
                        if (!dev.neptune.client.cubic.CubeSceneRenderer.hasMesh(cube)) { missing.add(cube); }
                        ground = true; break;
                    }
                }
                if (!ground && !unknown) { throw new AssertionError("Forest floor was absent from the bounded surface probe"); }
            } }
            if (surfaceChecks.getAndIncrement() % 100 == 0 || missing.isEmpty()) {
                NeptuneMod.LOGGER.info("CUBIC FOREST SURFACE CHECK: missing={} metrics={}", missing, dev.neptune.client.cubic.ClientCubeStreams.meshMetrics().orElseThrow());
            }
            return missing.isEmpty();
        }, 600);
        context.waitTicks(5); context.takeScreenshot("neptune-cubic-natural-forest-ready");
        var yaw = new float[2];
        context.runOnClient(client -> { yaw[0] = client.player.getYaw(); yaw[1] = client.player.getPitch(); client.player.setYaw(yaw[0] + 90); client.player.setPitch(5); });
        context.waitTicks(5); context.takeScreenshot("neptune-cubic-natural-forest-wide");
        context.runOnClient(client -> { client.player.setYaw(yaw[0]); client.player.setPitch(yaw[1]); }); context.waitTicks(3);
        context.runOnClient(client -> {
            client.options.attackKey.setPressed(true);
            require(client.interactionManager.attackBlock(target, face), "One native empty-hand attack begins gathering actual generated wood");
        });
        try { CubeSurvivalInputChecks.await(context, game, server -> server.getOverworld().getBlockState(target).isAir() && !CubeItemRuntime.of(server).orElseThrow().transferBusy()); }
        finally { context.runOnClient(client -> { client.options.attackKey.setPressed(false); client.interactionManager.cancelBlockBreaking(); }); }
        CubeSurvivalInputChecks.await(context, game, server -> logs(CubeSurvivalInputChecks.player(server)) == 1 && !CubeItemRuntime.of(server).orElseThrow().transferBusy());
        var slot = new AtomicInteger();
        game.getServer().runOnServer(server -> { var player = CubeSurvivalInputChecks.player(server); for (int index = 0; index < 36; index++) { if (log(player.getInventory().getStack(index))) { slot.set(player.currentScreenHandler.getSlotIndex(player.getInventory(), index).orElseThrow()); break; } } });
        click(context, slot.get(), SlotActionType.PICKUP); click(context, 1, SlotActionType.PICKUP);
        CubeSurvivalInputChecks.await(context, game, server -> planks(CubeSurvivalInputChecks.player(server).currentScreenHandler.getSlot(0).getStack()));
        click(context, 0, SlotActionType.QUICK_MOVE);
        var item = new AtomicReference<Item>();
        CubeSurvivalInputChecks.await(context, game, server -> {
            var player = CubeSurvivalInputChecks.player(server); int count = 0;
            for (int index = 0; index < 36; index++) { var stack = player.getInventory().getStack(index); if (planks(stack)) { count += stack.getCount(); item.set(stack.getItem()); } }
            return count == 4 && logs(player) == 0 && player.currentScreenHandler.getCursorStack().isEmpty() && player.currentScreenHandler.getSlot(1).getStack().isEmpty();
        });
        NeptuneMod.LOGGER.info("CUBIC NATURAL WOOD/CRAFT PASS: naturally generated {}, empty-hand native mining/loot/pickup -> actual2x2 vanilla recipe -> planks4, no supplied resources", target);
        var crafting = Boolean.getBoolean("neptune.test.cubeCraftingSmoke") ? CubeCraftingChecks.progress(context, game, target, site.get().feet, face, item.get()) : null;
        travel(context, game, original[0], original[1], original[2]);
        if (crafting != null) { CubeCraftingChecks.afterReturn(context, game, crafting); }
        return new Proof(target, item.get(), crafting);
    }
    private static void verifyOrder(ClientGameTestContext context, TestSingleplayerContext game, BlockPos tree) {
        var task = new AtomicReference<CompletableFuture<Void>>(); var pool = Executors.newSingleThreadExecutor();
        try {
            game.getServer().runOnServer(server -> {
                var generator = CubeSavedBootstrap.generator(server).orElseThrow(); var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                task.set(CompletableFuture.runAsync(() -> {
                    try {
                        var origin = CubePosition.fromBlock(tree.getX(), tree.getY(), tree.getZ()); var positions = new ArrayList<CubePosition>();
                        for (int y = 0; y < 2; y++) { for (int z = 0; z < 2; z++) { for (int x = 0; x < 2; x++) { positions.add(new CubePosition(origin.x() + x, origin.y() + y, origin.z() + z)); } } }
                        var expected = new HashMap<CubePosition, byte[]>();
                        for (var position : positions) { expected.put(position, generator.generate(position).encode(palettes)); }
                        Collections.reverse(positions);
                        for (var position : positions) { require(Arrays.equals(expected.get(position), generator.generate(position).encode(palettes)), "Native trees/biomes/terrain match byte-for-byte across reversed independent cube generation"); }
                        NeptuneMod.LOGGER.info("CUBIC TREE ORDER PASS: eight complete independent cubes, reversed generation, exact native palette/biome bytes");
                    } catch (Exception failure) { throw new CompletionException(failure); }
                }, pool));
            });
            context.waitFor(client -> task.get().isDone(), 6000); task.get().join();
        } finally {
            pool.shutdown();
            try { require(pool.awaitTermination(30, TimeUnit.SECONDS), "Reference generation drains before the world model closes"); }
            catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new AssertionError(failure); }
        }
    }
    static void recover(ClientGameTestContext context, TestSingleplayerContext game, Proof proof) {
        if (proof.crafting != null) { CubeCraftingChecks.recover(context, game, proof.crafting); return; }
        var saved = new AtomicReference<CompletableFuture<CubeResidency.Lease<NativeCubeSnapshot>>>();
        game.getServer().runOnServer(server -> {
            var player = CubeSurvivalInputChecks.player(server); int count = 0;
            for (int slot = 0; slot < 36; slot++) { if (player.getInventory().getStack(slot).isOf(proof.planks)) { count += player.getInventory().getStack(slot).getCount(); } }
            require(count == 4 && logs(player) == 0, "Actual crafted planks survive quit/reopen without duplicated logs");
            saved.set(CubeSavedBootstrap.repository(server).orElseThrow().acquire(CubePosition.fromBlock(proof.mined.getX(), proof.mined.getY(), proof.mined.getZ())));
        });
        context.waitFor(client -> saved.get().isDone(), 2400);
        try (var lease = saved.get().join()) { require(lease.value().blockState(Math.floorMod(proof.mined.getX(), 16), Math.floorMod(proof.mined.getY(), 16), Math.floorMod(proof.mined.getZ(), 16)).isAir(), "Mined natural trunk does not regrow on cube reload"); }
        NeptuneMod.LOGGER.info("CUBIC NATURAL WOOD REOPEN PASS: crafted planks4 retained, natural trunk AIR retained, no log duplication");
    }
    static Proof atHigh(ClientGameTestContext context, TestSingleplayerContext game, Proof proof) {
        return proof.crafting == null ? proof : new Proof(proof.mined, proof.planks, CubeCraftingChecks.atHigh(context, game, proof.crafting));
    }
    private static void click(ClientGameTestContext context, int slot, SlotActionType action) { context.runOnClient(client -> client.interactionManager.clickSlot(client.player.currentScreenHandler.syncId, slot, 0, action, client.player)); }
    private static void travel(ClientGameTestContext context, TestSingleplayerContext game, double x, double y, double z) {
        var result = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        game.getServer().runOnServer(server -> result.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(new CubeWorldSession.Target(x, y, z, 0, 0))));
        context.waitFor(client -> result.get().isDone(), 6000); result.get().join(); context.waitFor(client -> client.player.isOnGround(), 6000);
    }
    private static BlockState state(NativeCubeRepository repository, BlockPos position) { return repository.resident(CubePosition.fromBlock(position.getX(), position.getY(), position.getZ())).map(value -> value.blockState(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16))).orElse(null); }
    private static boolean air(NativeCubeRepository repository, BlockPos position) { var state = state(repository, position); return state != null && state.isAir(); }
    private static boolean soil(BlockState state) { return state != null && (state.isOf(Blocks.DIRT) || state.isOf(Blocks.GRASS_BLOCK)); }
    private static boolean log(ItemStack stack) { return stack.getItem() instanceof BlockItem item && item.getBlock().getDefaultState().isIn(BlockTags.LOGS); }
    private static boolean planks(ItemStack stack) { return stack.getItem() instanceof BlockItem item && item.getBlock().getDefaultState().isIn(BlockTags.PLANKS); }
    private static int logs(net.minecraft.server.network.ServerPlayerEntity player) { int count = 0; for (int slot = 0; slot < 36; slot++) { var item = player.getInventory().getStack(slot); if (log(item)) { count += item.getCount(); } } return count; }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
