package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.block.*;
import net.minecraft.item.*;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.screen.CraftingScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual gathered resources and native crafting/menu/input paths, with no supplied items or terrain. */
final class CubeCraftingChecks {
    record Proof(BlockPos table, List<BlockPos> mined, Item planks, Item rock, BlockPos highTable, Map<Item, Integer> forage) { }

    static Proof progress(ClientGameTestContext context, TestSingleplayerContext game, BlockPos trunk, BlockPos feet, Direction face, Item planks) {
        fill(context, game, planks, 1, 2, 3, 4); take(context, game, Items.CRAFTING_TABLE);
        select(context, game, Items.CRAFTING_TABLE);
        use(context, trunk.down(), Direction.UP, Hand.MAIN_HAND);
        CubeSurvivalInputChecks.await(context, game, server -> server.getOverworld().getBlockState(trunk).isOf(Blocks.CRAFTING_TABLE) && idle(server));
        game.getServer().runOnServer(server -> require(count(player(server), Items.CRAFTING_TABLE) == 0, "Crafted table placement consumes its only actual item"));
        use(context, trunk, face, Hand.MAIN_HAND); awaitMenu(context, game);
        context.runOnClient(client -> client.player.closeHandledScreen()); awaitClosed(context, game);
        var mined = new ArrayList<BlockPos>(); mined.add(trunk);
        Item log = gameLog(game, trunk.up()); requireLog(game, trunk.up()); mine(context, game, trunk.up(), face); mined.add(trunk.up());
        var leaf = new BlockPos(feet.getX(), trunk.getY() + 2, feet.getZ());
        game.getServer().runOnServer(server -> require(server.getOverworld().getBlockState(leaf).isIn(BlockTags.LEAVES), "Actual canopy obscures the upper trunk and is cleared through normal mining"));
        mine(context, game, leaf, Direction.DOWN); mined.add(leaf);
        requireLog(game, trunk.up(2)); mine(context, game, trunk.up(2), Direction.DOWN); mined.add(trunk.up(2));
        collect(context, game);
        CubeSurvivalInputChecks.await(context, game, server -> count(player(server), log) == 2 && idle(server));
        var forage = new AtomicReference<Map<Item, Integer>>();
        game.getServer().runOnServer(server -> { var harvested = contents(player(server)); require(Objects.equals(harvested.remove(log), 2), "Both naturally gathered logs remain after canopy clearing and actual collection"); forage.set(Map.copyOf(harvested)); });
        logsToPlanks(context, game, log, planks, 8);
        fill(context, game, planks, 1, 3); take(context, game, Items.STICK);
        CubeSurvivalInputChecks.await(context, game, server -> count(player(server), planks) == 6 && count(player(server), Items.STICK) == 4 + forage.get().getOrDefault(Items.STICK, 0));
        travel(context, game, feet); select(context, game, planks);
        context.runOnClient(client -> client.options.sneakKey.setPressed(true));
        CubeSurvivalInputChecks.await(context, game, server -> player(server).shouldCancelInteraction());
        try {
            use(context, trunk, face, Hand.MAIN_HAND); context.waitTicks(3);
            game.getServer().runOnServer(server -> require(player(server).currentScreenHandler == player(server).playerScreenHandler && count(player(server), planks) == 6,
                "Sneak with held planks skips table activation; placement into actor collision consumes nothing"));
        } finally { context.runOnClient(client -> client.options.sneakKey.setPressed(false)); }
        CubeSurvivalInputChecks.await(context, game, server -> !player(server).shouldCancelInteraction());
        use(context, trunk, face, Hand.OFF_HAND); context.waitTicks(3);
        game.getServer().runOnServer(server -> require(player(server).currentScreenHandler == player(server).playerScreenHandler, "Offhand default table use does not open the main-hand menu"));
        use(context, trunk, face, Hand.MAIN_HAND); awaitMenu(context, game);
        game.getServer().runOnServer(server -> require(count(player(server), planks) == 6, "Ordinary use opens the native table before held block placement"));
        fill(context, game, planks, 1, 2, 3); fill(context, game, Items.STICK, 5, 8); take(context, game, Items.WOODEN_PICKAXE);
        fill(context, game, planks, 1, 2, 4); fill(context, game, Items.STICK, 5, 8); take(context, game, Items.WOODEN_AXE);
        game.getServer().runOnServer(server -> require(count(player(server), planks) == 0 && count(player(server), Items.STICK) == forage.get().getOrDefault(Items.STICK, 0)
            && tool(player(server), Items.WOODEN_PICKAXE).getDamage() == 0 && tool(player(server), Items.WOODEN_AXE).getDamage() == 0,
            "Native3x3 recipes consume six planks/four sticks and create exactly two unworn wooden tools"));
        context.takeScreenshot("neptune-cubic-native-wooden-tools");
        context.runOnClient(client -> client.player.closeHandledScreen()); awaitClosed(context, game);
        travel(context, game, trunk.up()); select(context, game, Items.WOODEN_AXE); requireLog(game, trunk.up(3)); mine(context, game, trunk.up(3), Direction.DOWN); mined.add(trunk.up(3));
        collect(context, game);
        CubeSurvivalInputChecks.await(context, game, server -> count(player(server), log) == 1 && tool(player(server), Items.WOODEN_AXE).getDamage() == 1 && idle(server));

        travel(context, game, feet); var shaft = new AtomicReference<BlockPos>();
        game.getServer().runOnServer(server -> {
            for (var direction : new Direction[]{Direction.EAST, Direction.WEST, Direction.NORTH, Direction.SOUTH}) {
                var ground = feet.offset(direction).down(); var world = server.getOverworld();
                if (world.getBlockState(ground).isOf(Blocks.GRASS_BLOCK) && world.getBlockState(ground.up()).isAir() && world.getBlockState(ground.up(2)).isAir()) { shaft.set(ground); break; }
            }
            require(shaft.get() != null, "Natural soil beside the tree supplies an accessible shaft without fixture blocks");
        });
        emptyHand(context, game); mine(context, game, shaft.get(), Direction.UP); mined.add(shaft.get());
        var destination = Vec3d.ofCenter(shaft.get());
        context.runOnClient(client -> {
            var delta = destination.subtract(client.player.getX(), client.player.getY(), client.player.getZ()); client.player.setYaw((float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90)); client.player.setPitch(0);
            client.options.forwardKey.setPressed(true);
        });
        try { context.waitFor(client -> Math.hypot(client.player.getX() - destination.x, client.player.getZ() - destination.z) < 0.3, 120); }
        finally { context.runOnClient(client -> client.options.forwardKey.setPressed(false)); }
        onFloor(context, shaft.get().getY());
        game.getServer().runOnServer(server -> NeptuneMod.LOGGER.info("CUBIC NATURAL WALK PASS: actual forward input from{} to{} on dug soil, actor=({}, {}, {}), no teleport for this movement",
            feet, shaft.get(), player(server).getX(), player(server).getY(), player(server).getZ()));
        CubeSurvivalInputChecks.await(context, game, server -> count(player(server), Items.DIRT) == 1 && CubeItemRuntime.of(server).orElseThrow().metrics().items() == 0 && idle(server));
        var pickup = new AtomicReference<CubeInventoryIoGate.Hold>();
        game.getServer().runOnServer(server -> pickup.set(CubeInventoryIoGate.armSettledDirt(server.getSavePath(net.minecraft.util.WorldSavePath.PLAYERDATA), player(server).getUuid(), 2)));
        try {
            for (int offset = 1; offset <= 3; offset++) {
                var position = shaft.get().down(offset);
                game.getServer().runOnServer(server -> require(server.getOverworld().getBlockState(position).isOf(Blocks.DIRT), "The actual soil profile supplies the next dirt layer"));
                mine(context, game, position, Direction.UP, offset == 2 ? pickup.get() : null); mined.add(position); onFloor(context, position.getY());
            }
        } finally { pickup.get().close(); }
        select(context, game, Items.WOODEN_PICKAXE); var rockPosition = shaft.get().down(4); var rock = new AtomicReference<Item>();
        game.getServer().runOnServer(server -> {
            var state = server.getOverworld().getBlockState(rockPosition);
            require(state.isIn(BlockTags.PICKAXE_MINEABLE) && tool(player(server), Items.WOODEN_PICKAXE).isSuitableFor(state), "Crafted wooden pickaxe is suitable for natural geological rock beneath the soil");
            rock.set(state.isOf(Blocks.STONE) ? Items.COBBLESTONE : state.isOf(Blocks.DEEPSLATE) ? Items.COBBLED_DEEPSLATE : state.getBlock().asItem());
        });
        mine(context, game, rockPosition, Direction.UP); mined.add(rockPosition); onFloor(context, rockPosition.getY()); collect(context, game);
        CubeSurvivalInputChecks.await(context, game, server -> count(player(server), rock.get()) == 1 && count(player(server), Items.DIRT) == 4
            && tool(player(server), Items.WOODEN_PICKAXE).getDamage() == 1 && idle(server));
        logsToPlanks(context, game, log, planks, 4);
        travel(context, game, feet); use(context, trunk, face, Hand.MAIN_HAND); awaitMenu(context, game);
        int inventorySlot = slot(game, planks); click(context, inventorySlot, 0, SlotActionType.PICKUP); click(context, 1, 1, SlotActionType.PICKUP);
        game.getServer().runOnServer(server -> NeptuneMod.LOGGER.info("CUBIC NATIVE GRID CLOSE READINESS: input={} cursor={} output={}",
            player(server).currentScreenHandler.getSlot(1).getStack(), player(server).currentScreenHandler.getCursorStack(), player(server).currentScreenHandler.getSlot(0).getStack()));
        CubeSurvivalInputChecks.await(context, game, server -> player(server).currentScreenHandler.getSlot(1).getStack().getCount() == 1
            && player(server).currentScreenHandler.getCursorStack().getCount() == 3 && player(server).currentScreenHandler.getSlot(0).getStack().isOf(Items.BIRCH_BUTTON));
        NeptuneMod.LOGGER.info("CUBIC NATIVE CRAFTING/TOOLS PASS: gathered wood -> native2x2 table/sticks -> durable table{} -> native3x3 wooden pickaxe/axe -> actual trunk/soil/rock{}, each tool wear1; no supplied resources", trunk, rockPosition);
        return new Proof(trunk, List.copyOf(mined), planks, rock.get(), null, forage.get());
    }

    static void afterReturn(ClientGameTestContext context, TestSingleplayerContext game, Proof proof) {
        awaitClosed(context, game);
        CubeSurvivalInputChecks.await(context, game, server -> count(player(server), proof.planks) == 4 && idle(server));
        game.getServer().runOnServer(server -> inventory(player(server), proof));
        NeptuneMod.LOGGER.info("CUBIC CRAFTING DISTANCE CLOSE PASS: native canUse closes the table after actual travel; grid1+cursor3 return as planks4, untaken output absent");
    }
    static void recover(ClientGameTestContext context, TestSingleplayerContext game, Proof proof) {
        game.getServer().runOnServer(server -> inventory(player(server), proof));
        var pending = new AtomicReference<CompletableFuture<Void>>();
        game.getServer().runOnServer(server -> {
            var repository = CubeSavedBootstrap.repository(server).orElseThrow();
            var byCube = new LinkedHashMap<CubePosition, List<BlockPos>>();
            for (var position : proof.mined) { byCube.computeIfAbsent(CubePosition.fromBlock(position.getX(), position.getY(), position.getZ()), ignored -> new ArrayList<>()).add(position); }
            pending.set(CompletableFuture.allOf(byCube.entrySet().stream().map(entry -> repository.acquire(entry.getKey()).thenAccept(lease -> {
                try (lease) { for (var position : entry.getValue()) {
                    var state = lease.value().blockState(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16));
                    require(position.equals(proof.table) || position.equals(proof.highTable) ? state.isOf(Blocks.CRAFTING_TABLE) : state.isAir(), "Actual placed table/mined natural blocks survive cold reopen at " + position);
                } }
            })).toArray(CompletableFuture[]::new)));
        });
        context.waitFor(client -> pending.get().isDone(), 2400); pending.get().join();
        NeptuneMod.LOGGER.info("CUBIC CRAFTING/TOOLS REOPEN PASS: native tables low{}/high{}, natural mining edits, two wooden tools wear1, dirt4/rock1 retained without recipe output duplication", proof.table, proof.highTable);
    }
    static Proof atHigh(ClientGameTestContext context, TestSingleplayerContext game, Proof proof) {
        fill(context, game, proof.planks, 1, 2, 3, 4); take(context, game, Items.CRAFTING_TABLE); select(context, game, Items.CRAFTING_TABLE);
        var ground = new AtomicReference<BlockPos>(); var face = new AtomicReference<Direction>();
        game.getServer().runOnServer(server -> {
            var world = server.getOverworld(); var actor = player(server); require(actor.getY() > 8000, "The second natural table is tested beyond native host height");
            for (var direction : Direction.Type.HORIZONTAL) {
                for (int dy = -1; dy <= 1; dy++) {
                    var candidate = actor.getBlockPos().down().offset(direction).up(dy); var state = world.getBlockState(candidate);
                    if (!state.isAir() && state.getFluidState().isEmpty() && state.isFullCube(world, candidate) && world.getBlockState(candidate.up()).isAir()) {
                        ground.set(candidate); face.set(candidate.up().getY() <= actor.getBlockPos().getY() ? Direction.UP : direction.getOpposite()); break;
                    }
                }
                if (ground.get() != null) { break; }
            }
            require(ground.get() != null, "Actual mountain terrain supplies a clear table location without a fixture platform");
        });
        var table = ground.get().up(); use(context, ground.get(), Direction.UP, Hand.MAIN_HAND);
        CubeSurvivalInputChecks.await(context, game, server -> server.getOverworld().getBlockState(table).isOf(Blocks.CRAFTING_TABLE) && idle(server));
        select(context, game, Items.WOODEN_PICKAXE); use(context, table, face.get(), Hand.MAIN_HAND); awaitMenu(context, game);
        context.takeScreenshot("neptune-cubic-high-native-crafting");
        context.runOnClient(client -> client.player.closeHandledScreen()); awaitClosed(context, game);
        var positions = new ArrayList<>(proof.mined); positions.add(table); var result = new Proof(proof.table, List.copyOf(positions), proof.planks, proof.rock, table, proof.forage);
        game.getServer().runOnServer(server -> inventory(player(server), result));
        NeptuneMod.LOGGER.info("CUBIC HIGH CRAFTING MENU PASS: naturally crafted second table{}, native menu/canUse with held wooden pickaxe above host top319, exact four-plank cost", table);
        return result;
    }
    private static void inventory(ServerPlayerEntity player, Proof proof) {
        var expected = new HashMap<>(proof.forage); expected.merge(Items.WOODEN_PICKAXE, 1, Integer::sum); expected.merge(Items.WOODEN_AXE, 1, Integer::sum);
        expected.merge(Items.DIRT, 4, Integer::sum); expected.merge(proof.rock, 1, Integer::sum);
        if (proof.highTable == null) { expected.merge(proof.planks, 4, Integer::sum); }
        require(count(player, Items.WOODEN_PICKAXE) == 1 && count(player, Items.WOODEN_AXE) == 1 && tool(player, Items.WOODEN_PICKAXE).getDamage() == 1
            && tool(player, Items.WOODEN_AXE).getDamage() == 1 && count(player, proof.planks) == (proof.highTable == null ? 4 : 0) && count(player, Items.DIRT) == 4 && count(player, proof.rock) == 1
            && contents(player).equals(expected)
            && player.currentScreenHandler.getCursorStack().isEmpty(), "Exact naturally earned resources/tools remain without leftover inputs or free output");
    }
    private static void fill(ClientGameTestContext context, TestSingleplayerContext game, Item item, int... cells) {
        int slot = slot(game, item); click(context, slot, 0, SlotActionType.PICKUP);
        for (int cell : cells) { click(context, cell, 1, SlotActionType.PICKUP); }
        click(context, slot, 0, SlotActionType.PICKUP);
    }
    private static void take(ClientGameTestContext context, TestSingleplayerContext game, Item output) {
        CubeSurvivalInputChecks.await(context, game, server -> player(server).currentScreenHandler.getSlot(0).getStack().isOf(output));
        click(context, 0, 0, SlotActionType.QUICK_MOVE);
        CubeSurvivalInputChecks.await(context, game, server -> count(player(server), output) > 0 && player(server).currentScreenHandler.getSlot(0).getStack().isEmpty());
    }
    private static void logsToPlanks(ClientGameTestContext context, TestSingleplayerContext game, Item log, Item planks, int expected) {
        int slot = slot(game, log); click(context, slot, 0, SlotActionType.PICKUP); click(context, 1, 0, SlotActionType.PICKUP); take(context, game, planks);
        CubeSurvivalInputChecks.await(context, game, server -> count(player(server), planks) == expected && count(player(server), log) == 0);
    }
    private static void select(ClientGameTestContext context, TestSingleplayerContext game, Item item) {
        click(context, slot(game, item), 0, SlotActionType.SWAP);
        context.runOnClient(client -> client.player.getInventory().setSelectedSlot(0));
        CubeSurvivalInputChecks.await(context, game, server -> player(server).getInventory().getStack(0).isOf(item));
    }
    private static void emptyHand(ClientGameTestContext context, TestSingleplayerContext game) {
        var selected = new AtomicInteger(-1);
        game.getServer().runOnServer(server -> { for (int index = 0; index < 9; index++) { if (player(server).getInventory().getStack(index).isEmpty()) { selected.set(index); break; } } });
        require(selected.get() >= 0, "Naturally earned inventory leaves a free hotbar slot"); context.runOnClient(client -> client.player.getInventory().setSelectedSlot(selected.get()));
    }
    private static int slot(TestSingleplayerContext game, Item item) {
        var result = new AtomicInteger(-1);
        game.getServer().runOnServer(server -> { var actor = player(server); for (int index = 0; index < 36; index++) { if (actor.getInventory().getStack(index).isOf(item)) {
            result.set(actor.currentScreenHandler.getSlotIndex(actor.getInventory(), index).orElseThrow()); break;
        } } }); require(result.get() >= 0, "Actual native inventory contains " + item); return result.get();
    }
    private static void click(ClientGameTestContext context, int slot, int button, SlotActionType action) {
        context.runOnClient(client -> client.interactionManager.clickSlot(client.player.currentScreenHandler.syncId, slot, button, action, client.player));
    }
    private static void use(ClientGameTestContext context, BlockPos position, Direction face, Hand hand) {
        context.runOnClient(client -> { var hit = aim(client, position, face); require(client.interactionManager.interactBlock(client.player, hand, hit).isAccepted(), "One native block interaction is admitted"); });
    }
    private static BlockHitResult aim(net.minecraft.client.MinecraftClient client, BlockPos position, Direction face) {
        var hit = Vec3d.ofCenter(position).add(Vec3d.of(face.getVector()).multiply(0.5)); var delta = hit.subtract(client.player.getEyePos());
        client.player.setYaw((float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90)); client.player.setPitch((float) -Math.toDegrees(Math.atan2(delta.y, Math.hypot(delta.x, delta.z))));
        var result = new BlockHitResult(hit, face, position, false); client.crosshairTarget = result; return result;
    }
    private static void mine(ClientGameTestContext context, TestSingleplayerContext game, BlockPos position, Direction face) {
        mine(context, game, position, face, null);
    }
    private static void mine(ClientGameTestContext context, TestSingleplayerContext game, BlockPos position, Direction face, CubeInventoryIoGate.Hold pickup) {
        if (pickup == null) { CubeSurvivalInputChecks.await(context, game, CubeCraftingChecks::idle); }
        else {
            context.waitFor(client -> pickup.entered(), 1200);
            context.waitFor(client -> client.player.getMainHandStack().isOf(Items.DIRT) && client.player.getMainHandStack().getCount() == 2, 1200);
            game.getServer().runOnServer(server -> require(CubeItemRuntime.of(server).orElseThrow().transferBusy() && count(player(server), Items.DIRT) == 2,
                "Pickup publishes actual dirt2 while its final native UUID receipt is paused"));
        }
        context.runOnClient(client -> NeptuneMod.LOGGER.info("CRAFTING MINING INPUT READINESS: target{} screen={} nativeAttackCooldown={} held={}", position,
            client.currentScreen, client.attackCooldown, client.player.getMainHandStack()));
        context.waitFor(client -> client.currentScreen == null && client.attackCooldown == 0, 1200);
        game.getServer().runOnServer(server -> {
            var actor = player(server); var hit = Vec3d.ofCenter(position).add(Vec3d.of(face.getVector()).multiply(0.5)); var origin = actor.getEyePos();
            var ray = server.getOverworld().raycast(new net.minecraft.world.RaycastContext(origin, hit.add(hit.subtract(origin).normalize().multiply(0.01)),
                net.minecraft.world.RaycastContext.ShapeType.OUTLINE, net.minecraft.world.RaycastContext.FluidHandling.NONE, actor));
            NeptuneMod.LOGGER.info("CRAFTING MINING NATIVE PROBE: target{} side={} ray={}/{} block={} actor={} held={} menu={}", position, face,
                ray.getBlockPos(), ray.getSide(), server.getOverworld().getBlockState(position), actor.getEntityPos(), actor.getMainHandStack(), actor.currentScreenHandler.getClass().getSimpleName());
            require(ray.getBlockPos().equals(position) && ray.getSide() == face, "The natural mining target has a genuinely exposed face before one attack; no reach bypass");
        });
        context.runOnClient(client -> { aim(client, position, face); client.options.attackKey.setPressed(true); require(client.interactionManager.attackBlock(position, face), "One native held attack mines " + position); });
        var removed = new java.util.concurrent.atomic.AtomicBoolean();
        int pausedAtAttack = pickup == null ? 0 : pickup.ticks.get(); boolean released = false;
        try {
            for (int tick = 0; tick < 2400 && !removed.get(); tick++) {
                game.getServer().runOnServer(server -> removed.set(server.getOverworld().getBlockState(position).isAir()));
                if (pickup != null && !released && pickup.ticks.get() - pausedAtAttack >= 20) {
                    game.getServer().runOnServer(server -> require(CubeItemRuntime.of(server).orElseThrow().transferBusy() && !server.getOverworld().getBlockState(position).isAir()
                        && count(player(server), Items.DIRT) == 2, "Twenty actual server ticks retain one held start with no terrain break or extra dirt before pickup settlement"));
                    NeptuneMod.LOGGER.info("CUBIC PICKUP/MINING WAIT PASS: native dirt2 credited, settlement writer paused20 server ticks, one held START and unchanged target{}; releasing receipt with no attack retries", position);
                    pickup.close(); released = true;
                }
                if (!removed.get()) {
                    if (tick % 20 == 0) { context.runOnClient(client -> NeptuneMod.LOGGER.info("CRAFT MINING CLIENT TRACE: target{} pose=({},{},{}) held={} pressed={} cooldown={} screen={} crosshair={}",
                        position, client.player.getX(), client.player.getY(), client.player.getZ(), client.player.getMainHandStack(), client.options.attackKey.isPressed(), client.attackCooldown,
                        client.currentScreen, client.crosshairTarget instanceof BlockHitResult hit ? hit.getBlockPos() + "/" + hit.getSide() : client.crosshairTarget)); }
                    context.waitTicks(1);
                }
            }
            require(removed.get(), "One native held attack completes the naturally reachable mining target");
            require(pickup == null || released, "Held mining waits for the controlled pickup receipt before breaking terrain");
        }
        finally { if (pickup != null) { pickup.close(); } context.runOnClient(client -> { client.options.attackKey.setPressed(false); client.interactionManager.cancelBlockBreaking(); }); }
        CubeSurvivalInputChecks.await(context, game, CubeCraftingChecks::idle);
    }
    private static boolean idle(net.minecraft.server.MinecraftServer server) { return !CubeItemRuntime.of(server).orElseThrow().transferBusy()
        && !CubeSurvivalEdits.of(server).orElseThrow().busy() && CubeSavedBootstrap.session(server).orElseThrow().interest().editReady(); }
    private static void awaitMenu(ClientGameTestContext context, TestSingleplayerContext game) {
        CubeSurvivalInputChecks.await(context, game, server -> player(server).currentScreenHandler instanceof CraftingScreenHandler && player(server).currentScreenHandler.canUse(player(server)));
        context.waitFor(client -> client.player.currentScreenHandler instanceof CraftingScreenHandler, 1200);
    }
    private static void awaitClosed(ClientGameTestContext context, TestSingleplayerContext game) {
        CubeSurvivalInputChecks.await(context, game, server -> player(server).currentScreenHandler == player(server).playerScreenHandler);
        context.waitFor(client -> !(client.player.currentScreenHandler instanceof CraftingScreenHandler), 1200);
    }
    private static void onFloor(ClientGameTestContext context, int y) { context.waitFor(client -> client.player.isOnGround() && Math.abs(client.player.getY() - y) < 0.02, 1200); }
    private static Item gameLog(TestSingleplayerContext game, BlockPos position) { var item = new AtomicReference<Item>(); game.getServer().runOnServer(server -> item.set(server.getOverworld().getBlockState(position).getBlock().asItem())); return item.get(); }
    private static void requireLog(TestSingleplayerContext game, BlockPos position) { game.getServer().runOnServer(server -> require(server.getOverworld().getBlockState(position).isIn(BlockTags.LOGS), "The next trunk block is naturally generated")); }
    private static void travel(ClientGameTestContext context, TestSingleplayerContext game, BlockPos feet) {
        var task = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        game.getServer().runOnServer(server -> task.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(new CubeWorldSession.Target(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0))));
        context.waitFor(client -> task.get().isDone(), 6000); task.get().join(); context.waitFor(client -> client.player.isOnGround(), 1200);
    }
    private static void collect(ClientGameTestContext context, TestSingleplayerContext game) {
        context.waitTicks(20);
        for (int attempt = 0; attempt < 8; attempt++) {
            var target = new AtomicReference<CubeWorldSession.Target>(); var empty = new java.util.concurrent.atomic.AtomicBoolean();
            game.getServer().runOnServer(server -> {
                var runtime = CubeItemRuntime.of(server).orElseThrow(); empty.set(runtime.metrics().items() == 0); if (empty.get()) { return; }
                var actor = player(server); var world = server.getOverworld(); var authority = CubeWorldAuthority.of(world);
                var items = world.getEntitiesByClass(net.minecraft.entity.ItemEntity.class, actor.getBoundingBox().expand(16), item -> !item.isRemoved());
                for (var item : items) {
                    for (int dy : new int[]{1, 0, -1, -2, -3, -4}) { for (int dx = -2; dx <= 2; dx++) { for (int dz = -2; dz <= 2; dz++) {
                        int cellX = net.minecraft.util.math.MathHelper.floor(item.getX()) + dx, cellZ = net.minecraft.util.math.MathHelper.floor(item.getZ()) + dz;
                        double x = Math.clamp(item.getX(), cellX + 0.301, cellX + 0.699), y = Math.floor(item.getY()) + dy,
                            z = Math.clamp(item.getZ(), cellZ + 0.301, cellZ + 0.699);
                        var ground = BlockPos.ofFloored(x, y - 0.01, z); var box = new Box(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
                        if (!box.expand(1, 2, 1).intersects(item.getBoundingBox()) || !world.getBlockState(ground).isFullCube(world, ground)
                            || !authority.ready(box, Vec3d.ZERO, 0) || !world.isSpaceEmpty(actor, box)) { continue; }
                        target.set(new CubeWorldSession.Target(x, y, z, 0, 0));
                        NeptuneMod.LOGGER.info("CUBIC NATURAL COLLECTION: native item{} at{} approached via existing prepared actor movement to{}; item velocity is unchanged", item.getStack(), item.getEntityPos(), target.get());
                        break;
                    } if (target.get() != null) { break; } } if (target.get() != null) { break; } }
                    if (target.get() != null) { break; }
                }
                require(target.get() != null, "Native drops have nearby clear solid-supported pickup space");
            });
            if (empty.get()) { return; }
            var movement = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
            game.getServer().runOnServer(server -> movement.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(target.get())));
            context.waitFor(client -> movement.get().isDone(), 6000); movement.get().join(); context.waitTicks(20);
            CubeSurvivalInputChecks.await(context, game, CubeCraftingChecks::idle);
        }
        game.getServer().runOnServer(server -> require(CubeItemRuntime.of(server).orElseThrow().metrics().items() == 0, "All actual natural drops are collected without item injection"));
    }
    private static ServerPlayerEntity player(net.minecraft.server.MinecraftServer server) { return CubeSurvivalInputChecks.player(server); }
    private static Map<Item, Integer> contents(ServerPlayerEntity player) { var result = new HashMap<Item, Integer>(); for (int index = 0; index < 36; index++) {
        var stack = player.getInventory().getStack(index); if (!stack.isEmpty()) { result.merge(stack.getItem(), stack.getCount(), Integer::sum); }
    } return result; }
    private static int count(ServerPlayerEntity player, Item item) { int total = 0; for (int index = 0; index < 36; index++) { var stack = player.getInventory().getStack(index); if (stack.isOf(item)) { total += stack.getCount(); } } return total; }
    private static ItemStack tool(ServerPlayerEntity player, Item item) { for (int index = 0; index < 36; index++) { var stack = player.getInventory().getStack(index); if (stack.isOf(item)) { return stack; } } return ItemStack.EMPTY; }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
