package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.block.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.*;
import net.minecraft.text.Text;
import net.minecraft.util.*;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Predicate;

/** Directed real-input survival tests on the automatically born geographic singleplayer world. */
final class CubeMiningChecks {
    record Proof(BlockPos natural, BlockPos stone, List<UUID> drops, List<ItemStack> stacks, double x, double y, double z, int damage, int dirt) { }
    private static final String TOOL = "Neptune mining tool";
    private static ItemStack tool() { var value = new ItemStack(Items.IRON_PICKAXE); value.set(DataComponentTypes.CUSTOM_NAME, Text.literal(TOOL)); return value; }
    static Proof beforeQuit(ClientGameTestContext context, TestSingleplayerContext game) {
        var natural = new AtomicReference<BlockPos>(); var stone = new AtomicReference<BlockPos>();
        game.getServer().runOnServer(server -> {
            var player = player(server); player.getInventory().setStack(2, tool()); player.getInventory().setSelectedSlot(2); player.currentScreenHandler.syncState();
            for (var offset : new int[][] {{1,0}, {-1,0}, {0,1}, {0,-1}, {0,0}}) {
                var position = player.getBlockPos().down().add(offset[0], 0, offset[1]); var state = server.getOverworld().getBlockState(position);
                var hit = Vec3d.ofCenter(position).add(0, 0.5, 0); var origin = player.getEyePos();
                var ray = server.getOverworld().raycast(new net.minecraft.world.RaycastContext(origin, hit.add(hit.subtract(origin).normalize().multiply(0.01)),
                    net.minecraft.world.RaycastContext.ShapeType.OUTLINE, net.minecraft.world.RaycastContext.FluidHandling.NONE, player));
                NeptuneMod.LOGGER.info("MINING NATURAL INPUT PROBE: target={} block={} class={} ray={}/{} delta={}", position, state, state.getBlock().getClass().getName(),
                    ray.getBlockPos(), ray.getSide(), state.calcBlockBreakingDelta(player, server.getOverworld(), position));
                if (!state.isAir() && state.getBlock().getClass() == Block.class && state.getHardness(server.getOverworld(), position) > 0
                    && state.isFullCube(server.getOverworld(), position) && ray.getBlockPos().equals(position) && ray.getSide() == Direction.UP) { natural.set(position); break; }
            }
            require(natural.get() != null, "Actual geographic mountain surface exposes a supported natural block");
            stone.set(player.getBlockPos().up().east());
        });
        select(context, 2);
        mine(context, game, natural.get(), Direction.UP, () -> false);
        game.getServer().runOnServer(server -> {
            require(player(server).getInventory().getStack(2).isOf(Items.IRON_PICKAXE) && player(server).getInventory().getStack(2).getDamage() == 1,
                "Mining actual geographic terrain wears the tool once and restores the original selected slot");
        });
        freezeDrops(game);
        NeptuneMod.LOGGER.info("CUBE NATURAL MINING PASS: actual mountain block{} removed by held native client input, original selected tool wear1", natural.get());

        setup(context, game, stone.get());
        var target = stone.get();
        aim(context, target, Direction.WEST);
        context.runOnClient(client -> {
            require(client.interactionManager.attackBlock(target, Direction.WEST), "Native initial attack begins mining");
            for (int packet = 0; packet < 100; packet++) { client.interactionManager.updateBlockBreakingProgress(target, Direction.WEST); }
        });
        context.waitTicks(1);
        game.getServer().runOnServer(server -> require(server.getOverworld().getBlockState(target).isOf(Blocks.STONE) && !items(server).transferBusy(), "One tick's packet burst cannot instantly mine stone"));
        context.runOnClient(client -> client.interactionManager.cancelBlockBreaking()); context.waitTicks(4);
        game.getServer().runOnServer(server -> require(server.getOverworld().getBlockState(target).isOf(Blocks.STONE) && player(server).getInventory().getStack(2).getDamage() == 1,
            "Released mining input leaves the block and durability unchanged"));

        var root = new AtomicReference<java.nio.file.Path>();
        game.getServer().runOnServer(server -> root.set(CubeBootstrapSelection.directory(server.getSavePath(WorldSavePath.ROOT))));
        try (var fault = CubeSkyWriteGate.arm(root.get(), cube(target), true)) {
            mine(context, game, target, Direction.WEST, fault::entered);
            game.getServer().runOnServer(server -> {
                require(player(server).getInventory().getStack(2).isEmpty(), "Original tool is escrowed before the physical terrain write");
                player(server).getInventory().setStack(2, new ItemStack(Items.DIRT, 64)); player(server).currentScreenHandler.syncState();
            });
        }
        await(context, game, server -> !items(server).transferBusy());
        game.getServer().runOnServer(server -> {
            require(server.getOverworld().getBlockState(target).isOf(Blocks.STONE) && namedTools(player(server)).size() == 1
                && namedTools(player(server)).getFirst().getDamage() == 1 && player(server).getInventory().getStack(2).isOf(Items.DIRT),
                "Failed terrain write returns the undamaged original tool without replacing the different held stack");
            var inventory = player(server).getInventory(); int slot = namedSlot(player(server));
            inventory.setStack(2, inventory.getStack(slot)); inventory.setStack(slot, ItemStack.EMPTY); player(server).currentScreenHandler.syncState();
        });
        select(context, 2); CubeLiveEditChecks.awaitSettled(context, game);
        NeptuneMod.LOGGER.info("CUBE MINING CANCEL/FAILURE PASS: packet flood/cancel no free break; failed palette write preserves terrain and original wear1 tool after held slot changed");

        game.getServer().runOnServer(server -> root.set(server.getSavePath(WorldSavePath.ROOT).resolve("neptune/cube-items-v2/records")));
        try (var fault = CubeSkyWriteGate.armAfterTransferIntent(root.get(), cube(target), true)) {
            mine(context, game, target, Direction.WEST, fault::entered);
            game.getServer().runOnServer(server -> require(CubeSavedBootstrap.repository(server).orElseThrow().resident(cube(target)).orElseThrow()
                .blockState(Math.floorMod(target.getX(), 16), Math.floorMod(target.getY(), 16), Math.floorMod(target.getZ(), 16)).isAir()
                && player(server).getInventory().getStack(2).isEmpty(),
                "Durable mining palette commits before its deliberately failed item-record write, while tool escrow remains owned; client application can still be pending"));
        }
        await(context, game, server -> !items(server).transferBusy()); freezeDrops(game);
        game.getServer().runOnServer(server -> require(player(server).getInventory().getStack(2).getDamage() == 2
            && drops(server).stream().filter(item -> item.getStack().isOf(Items.COBBLESTONE)).mapToInt(item -> item.getStack().getCount()).sum() >= 1,
            "Committed mining recovers its component redo decision and worn tool once"));
        NeptuneMod.LOGGER.info("CUBE MINING COMPONENT RECOVERY PASS: committed AIR, failed loot record replayed, selected tool wear2 and native cobblestone loot");

        setup(context, game, target);
        game.getServer().runOnServer(server -> {
            var registry = server.getRegistryManager().getOrThrow(net.minecraft.registry.RegistryKeys.ENCHANTMENT);
            player(server).getInventory().getStack(2).addEnchantment(registry.getOrThrow(net.minecraft.enchantment.Enchantments.SILK_TOUCH), 1); player(server).currentScreenHandler.syncState();
        });
        context.waitTicks(2); mine(context, game, target, Direction.WEST, () -> false); freezeDrops(game);
        game.getServer().runOnServer(server -> require(drops(server).stream().anyMatch(item -> item.getStack().isOf(Items.STONE))
            && player(server).getInventory().getStack(2).getDamage() == 3, "Native silk-touch loot and one further tool wear survive the same transaction path"));

        setup(context, game, target);
        game.getServer().runOnServer(server -> { player(server).getInventory().setStack(3, ItemStack.EMPTY); player(server).getInventory().setSelectedSlot(3); player(server).currentScreenHandler.syncState(); });
        select(context, 3); int before = countDrops(game);
        mine(context, game, target, Direction.WEST, () -> false); freezeDrops(game);
        require(countDrops(game) == before, "Wrong-tool bare-hand stone mining drops no resource");
        setup(context, game, target);
        game.getServer().runOnServer(server -> { player(server).getInventory().setStack(3, new ItemStack(Items.DIRT, 64)); player(server).currentScreenHandler.syncState(); });
        context.waitTicks(2); mine(context, game, target, Direction.WEST, () -> false); freezeDrops(game);
        game.getServer().runOnServer(server -> require(player(server).getInventory().getStack(3).isOf(Items.DIRT) && player(server).getInventory().getStack(3).getCount() == 64,
            "A whole held block stack returns to its original slot unchanged after wrong-tool mining"));
        require(countDrops(game) == before, "Holding dirt does not permit stone loot");
        setup(context, game, target);
        game.getServer().runOnServer(server -> {
            var breaking = new ItemStack(Items.IRON_PICKAXE); breaking.setDamage(breaking.getMaxDamage() - 1);
            breaking.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Neptune breaking tool")); player(server).getInventory().setStack(4, breaking);
            player(server).getInventory().setSelectedSlot(4); player(server).currentScreenHandler.syncState();
        });
        select(context, 4); mine(context, game, target, Direction.WEST, () -> false); freezeDrops(game);
        game.getServer().runOnServer(server -> require(player(server).getInventory().getStack(4).isEmpty()
            && namedTools(player(server)).size() == 1 && player(server).getInventory().getStack(2).getDamage() == 3,
            "The last durability point consumes only the breaking tool and preserves the other named tool"));
        game.getServer().runOnServer(server -> { player(server).getInventory().setSelectedSlot(2); player(server).currentScreenHandler.syncState(); }); select(context, 2);
        placeLog(context, game, target);
        game.getServer().runOnServer(server -> {
            player(server).getInventory().setStack(6, new ItemStack(Items.IRON_AXE)); player(server).getInventory().setSelectedSlot(6); player(server).currentScreenHandler.syncState();
        });
        select(context, 6); mine(context, game, target, Direction.WEST, () -> false); freezeDrops(game);
        game.getServer().runOnServer(server -> require(player(server).getInventory().getStack(6).isOf(Items.IRON_AXE)
            && player(server).getInventory().getStack(6).getDamage() == 1 && drops(server).stream().anyMatch(item -> item.getStack().isOf(Items.OAK_LOG)),
            "Native axe inheritance mines the log, yields its native item, and wears the original axe once"));
        NeptuneMod.LOGGER.info("CUBE NATIVE AXE MINING PASS: real placed axisX oak log -> AIR/native OAK_LOG, selected axe wear1");
        placeLog(context, game, target);
        game.getServer().runOnServer(server -> {
            var pendingAxe = new ItemStack(Items.IRON_AXE); pendingAxe.set(DataComponentTypes.CUSTOM_NAME, Text.literal(TOOL)); pendingAxe.setDamage(3);
            player(server).getInventory().setStack(2, pendingAxe); player(server).getInventory().setSelectedSlot(2); player(server).currentScreenHandler.syncState();
        }); select(context, 2);
        try (var hold = CubeSkyWriteGate.armAfterTransferIntent(root.get(), cube(target), false)) {
            mine(context, game, target, Direction.WEST, hold::entered);
            game.getServer().runOnServer(server -> {
                require(player(server).getInventory().getStack(2).isEmpty(), "Last mining tool is escrowed before filling its old slot");
                for (int slot = 0; slot < 36; slot++) { player(server).getInventory().setStack(slot, new ItemStack(Items.DIRT, slot >= 8 && slot <= 11 ? 1 : 64)); }
                player(server).setStackInHand(Hand.OFF_HAND, new ItemStack(Items.DIRT)); player(server).currentScreenHandler.syncState();
            });
        }
        await(context, game, server -> items(server).waitingForInventory() && !CubeSavedBootstrap.session(server).orElseThrow().interest().editing());
        freezeDrops(game);
        var proof = new AtomicReference<Proof>();
        game.getServer().runOnServer(server -> {
            var entities = drops(server).stream().sorted(Comparator.comparing(ItemEntity::getUuid)).toList();
            proof.set(new Proof(natural.get(), target, entities.stream().map(ItemEntity::getUuid).toList(), entities.stream().map(item -> item.getStack().copy()).toList(),
                player(server).getX(), player(server).getY(), player(server).getZ(), 4, dirt(player(server))));
            require(namedTools(player(server)).isEmpty() && ((CubePlayerEditMetadata) player(server)).neptune$inventoryEditPending(),
                "The original wear3 tool remains owned by the pending committed mine, rather than being lost in a full inventory");
        });
        NeptuneMod.LOGGER.info("CUBE MINING NATIVE RULES PASS: silk-touch STONE, ordinary COBBLESTONE, bare-hand/dirt no stone loot, held dirt64 retained, last-durability tool consumed; resources retained for cold reload");
        NeptuneMod.LOGGER.info("CUBE MINING FULL INVENTORY OWNERSHIP PASS: committed AIR and native log loot, named iron axe fixture owed with wear4, all{} dirt retained through actual quit", proof.get().dirt());
        return proof.get();
    }
    static void recover(ClientGameTestContext context, TestSingleplayerContext game, Proof proof) {
        game.getServer().runOnServer(server -> require(items(server).waitingForInventory() && namedTools(player(server)).isEmpty()
            && dirt(player(server)) == proof.dirt(), "The mining journal reopens with the original tool still owed and the full inventory preserved"));
        click(context, game, 8);
        await(context, game, server -> !items(server).transferBusy() && namedTools(player(server)).size() == 1);
        click(context, game, 40);
        await(context, game, server -> player(server).currentScreenHandler.getCursorStack().isEmpty());
        for (int slot = 9; slot <= 11; slot++) { click(context, game, slot); click(context, game, 40); await(context, game, server -> player(server).currentScreenHandler.getCursorStack().isEmpty()); }
        game.getServer().runOnServer(server -> require(dirt(player(server)) == proof.dirt() && namedTools(player(server)).getFirst().isOf(Items.IRON_AXE) && namedTools(player(server)).getFirst().getDamage() == proof.damage(),
            "Native cursor/merge recovery returns the worn original tool once, preserving every dirt item"));
        var travel = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        game.getServer().runOnServer(server -> travel.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(new CubeWorldSession.Target(proof.x(), proof.y(), proof.z(), 0, 0))));
        context.waitFor(client -> travel.get().isDone(), 6000); travel.get().join();
        await(context, game, server -> drops(server).size() == proof.drops().size());
        game.getServer().runOnServer(server -> {
            require(server.getOverworld().getBlockState(proof.natural()).isAir() && server.getOverworld().getBlockState(proof.stone()).isAir(), "Actual geographic and fixture mining survive cold reopen");
            require(namedTools(player(server)).size() == 1 && namedTools(player(server)).getFirst().getDamage() == proof.damage(), "The original worn tool survives without duplication");
            for (int index = 0; index < proof.drops().size(); index++) {
                int slot = index; var entity = drops(server).stream().filter(item -> item.getUuid().equals(proof.drops().get(slot))).findFirst().orElseThrow();
                require(ItemStack.areEqual(entity.getStack(), proof.stacks().get(index)), "Each independently saved mining drop keeps its UUID and exact native stack");
                entity.resetPickupDelay(); entity.setNoGravity(false); entity.setVelocity(Vec3d.ZERO); entity.setPosition(player(server).getX(), player(server).getY(), player(server).getZ());
            }
        });
        await(context, game, server -> drops(server).isEmpty() && !items(server).transferBusy());
        game.getServer().runOnServer(server -> verifyInventory(player(server), proof));
        NeptuneMod.LOGGER.info("CUBE MINING REOPEN/PICKUP PASS: natural/fixture AIR, original tool wear{}, {} exact UUID/stack loot entities cold-loaded and picked up", proof.damage(), proof.drops().size());
    }
    static void noReplay(TestSingleplayerContext game, Proof proof) {
        game.getServer().runOnServer(server -> {
            verifyInventory(player(server), proof);
            require(drops(server).isEmpty() && !items(server).transferBusy() && !((CubePlayerEditMetadata) player(server)).neptune$inventoryEditPending(), "Third open has no mining replay or world loot duplicate");
        });
        NeptuneMod.LOGGER.info("CUBE MINING THIRD OPEN PASS: tool wear{}, all loot collected once, all{} dirt, no pending transaction", proof.damage(), proof.dirt());
    }
    private static void verifyInventory(net.minecraft.server.network.ServerPlayerEntity player, Proof proof) {
        require(namedTools(player).size() == 1 && namedTools(player).getFirst().isOf(Items.IRON_AXE) && namedTools(player).getFirst().getDamage() == proof.damage() && dirt(player) == proof.dirt(), "Worn original axe and full-inventory resources persist exactly");
        for (var stack : proof.stacks()) {
            int expected = proof.stacks().stream().filter(other -> ItemStack.areItemsAndComponentsEqual(other, stack)).mapToInt(ItemStack::getCount).sum();
            int actual = 0; for (int slot = 0; slot < player.getInventory().size(); slot++) { var value = player.getInventory().getStack(slot); if (ItemStack.areItemsAndComponentsEqual(value, stack)) { actual += value.getCount(); } }
            require(actual == expected, "Native pickup inventory contains exactly the saved mining loot");
        }
    }
    private static void click(ClientGameTestContext context, TestSingleplayerContext game, int inventorySlot) {
        var slot = new AtomicInteger(); game.getServer().runOnServer(server -> slot.set(player(server).currentScreenHandler.getSlotIndex(player(server).getInventory(), inventorySlot).orElseThrow()));
        context.runOnClient(client -> client.interactionManager.clickSlot(client.player.currentScreenHandler.syncId, slot.get(), 0, net.minecraft.screen.slot.SlotActionType.PICKUP, client.player));
    }
    private static int dirt(net.minecraft.server.network.ServerPlayerEntity player) {
        int count = player.currentScreenHandler.getCursorStack().isOf(Items.DIRT) ? player.currentScreenHandler.getCursorStack().getCount() : 0;
        for (int slot = 0; slot < player.getInventory().size(); slot++) { var stack = player.getInventory().getStack(slot); if (stack.isOf(Items.DIRT)) { count += stack.getCount(); } } return count;
    }
    private static void setup(ClientGameTestContext context, TestSingleplayerContext game, BlockPos target) {
        CubeLiveEditChecks.awaitSettled(context, game); var edit = CubeLiveEditChecks.admit(context, game, cube(target), target, Blocks.STONE.getDefaultState());
        context.waitFor(client -> edit.applied().isDone(), 2400); edit.applied().join(); CubeLiveEditChecks.awaitSettled(context, game);
    }
    private static void placeLog(ClientGameTestContext context, TestSingleplayerContext game, BlockPos target) {
        var support = target.east(); setup(context, game, support);
        game.getServer().runOnServer(server -> { player(server).getInventory().setStack(5, new ItemStack(Items.OAK_LOG)); player(server).currentScreenHandler.syncState(); });
        context.waitTicks(2); CubeSurvivalInputChecks.place(context, game, support, 5);
        await(context, game, server -> !CubeSurvivalEdits.of(server).orElseThrow().busy() && server.getOverworld().getBlockState(target).isOf(Blocks.OAK_LOG));
        game.getServer().runOnServer(server -> require(server.getOverworld().getBlockState(target).get(PillarBlock.AXIS) == Direction.Axis.X
            && player(server).getInventory().getStack(5).isEmpty(), "Native log placement derives its axis and consumes one original log"));
        NeptuneMod.LOGGER.info("CUBE NATIVE LOG PLACEMENT PASS: one real survival item interaction, OAK_LOG axisX at{} and original log consumed once", target);
    }
    private static void mine(ClientGameTestContext context, TestSingleplayerContext game, BlockPos target, Direction side, java.util.function.BooleanSupplier stopped) {
        game.getServer().runOnServer(server -> {
            var player = player(server); var scene = CubeSavedBootstrap.session(server).orElseThrow();
            var hit = Vec3d.ofCenter(target).add(Vec3d.of(side.getVector()).multiply(0.5)); var origin = player.getEyePos();
            var ray = server.getOverworld().raycast(new net.minecraft.world.RaycastContext(origin, hit.add(hit.subtract(origin).normalize().multiply(0.01)),
                net.minecraft.world.RaycastContext.ShapeType.OUTLINE, net.minecraft.world.RaycastContext.FluidHandling.NONE, player));
            NeptuneMod.LOGGER.info("MINING INPUT SETUP: target={} side={} nativeRay={}/{} actor={} mode={} selected={} held={} editReady={} itemReady={} sourceMining={} scene={}", target, side,
                ray.getBlockPos(), ray.getSide(), new Vec3d(player.getX(), player.getY(), player.getZ()), player.interactionManager.getGameMode(), player.getInventory().getSelectedSlot(), player.getMainHandStack(),
                scene.interest().editReady(), items(server).ready(cube(target)), items(server).supportsMining(), scene.phase());
            require(ray.getBlockPos().equals(target) && ray.getSide() == side, "The mining input targets an actual visible native block face");
        });
        aim(context, target, side); context.runOnClient(client -> {
            client.options.attackKey.setPressed(true);
            require(client.interactionManager.attackBlock(target, side), "One native attack starts held survival mining");
        });
        var done = new AtomicBoolean();
        try {
            for (int tick = 0; tick < 1800 && !done.get() && !stopped.getAsBoolean(); tick++) {
                context.waitTicks(1);
                game.getServer().runOnServer(server -> done.set(server.getOverworld().getBlockState(target).isAir() && !items(server).transferBusy()));
            }
        } finally {
            context.runOnClient(client -> { client.options.attackKey.setPressed(false); if (client.interactionManager != null) { client.interactionManager.cancelBlockBreaking(); } });
        }
        require(done.get() || stopped.getAsBoolean(), "Held input reaches a committed break or the scoped physical write gate");
    }
    private static void aim(ClientGameTestContext context, BlockPos target, Direction side) {
        context.runOnClient(client -> {
            var hit = Vec3d.ofCenter(target).add(Vec3d.of(side.getVector()).multiply(0.5));
            client.crosshairTarget = new BlockHitResult(hit, side, target, false);
            var delta = hit.subtract(client.player.getEyePos());
            client.player.setYaw((float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90));
            client.player.setPitch((float) -Math.toDegrees(Math.atan2(delta.y, Math.hypot(delta.x, delta.z))));
        });
    }
    private static void select(ClientGameTestContext context, int slot) { context.waitTicks(2); context.runOnClient(client -> client.player.getInventory().setSelectedSlot(slot)); context.waitTicks(2); }
    private static int countDrops(TestSingleplayerContext game) { var count = new AtomicInteger(); game.getServer().runOnServer(server -> count.set(drops(server).stream().mapToInt(item -> item.getStack().getCount()).sum())); return count.get(); }
    private static void freezeDrops(TestSingleplayerContext game) { game.getServer().runOnServer(server -> drops(server).forEach(item -> { item.setPickupDelayInfinite(); item.setVelocity(Vec3d.ZERO); })); }
    private static List<ItemEntity> drops(net.minecraft.server.MinecraftServer server) { return server.getOverworld().getEntitiesByClass(ItemEntity.class, player(server).getBoundingBox().expand(24), item -> true); }
    private static List<ItemStack> namedTools(net.minecraft.server.network.ServerPlayerEntity player) { var values = new ArrayList<ItemStack>(); for (int i = 0; i < player.getInventory().size(); i++) { var stack = player.getInventory().getStack(i); if ((stack.isOf(Items.IRON_PICKAXE) || stack.isOf(Items.IRON_AXE)) && stack.getName().getString().equals(TOOL)) { values.add(stack); } } return values; }
    private static int namedSlot(net.minecraft.server.network.ServerPlayerEntity player) { for (int i = 0; i < player.getInventory().size(); i++) { if (player.getInventory().getStack(i).isOf(Items.IRON_PICKAXE)) { return i; } } throw new AssertionError("Missing escrowed tool"); }
    private static CubePosition cube(BlockPos position) { return CubePosition.fromBlock(position.getX(), position.getY(), position.getZ()); }
    private static CubeItemRuntime items(net.minecraft.server.MinecraftServer server) { return CubeItemRuntime.of(server).orElseThrow(); }
    private static net.minecraft.server.network.ServerPlayerEntity player(net.minecraft.server.MinecraftServer server) { return server.getPlayerManager().getPlayerList().getFirst(); }
    private static void await(ClientGameTestContext context, TestSingleplayerContext game, Predicate<net.minecraft.server.MinecraftServer> condition) { CubeSurvivalInputChecks.await(context, game, condition); }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
