package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.math.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Predicate;

final class CubeItemChecks {
    record Proof(UUID id, UUID book, CubePosition itemCube, double x, double y, double z, int age, int dirt) { }
    private static final String NAME = "Neptune cube drop";
    static void prepareCornerTravel(ClientGameTestContext context, TestSingleplayerContext game) {
        var ray = new AtomicReference<CompletableFuture<Optional<RefreshingCubeCache.Lease<NativeCubeSkyColumns.Certificate>>>>();
        var corner = new int[2];
        game.getServer().runOnServer(server -> {
            corner[0] = Math.floorDiv(player(server).getBlockX(), 16) * 16 + 15;
            corner[1] = Math.floorDiv(player(server).getBlockZ(), 16) * 16 + 15;
            ray.set(CubeSavedBootstrap.sky(server).orElseThrow().acquire(Math.floorDiv(corner[0], 16), Math.floorDiv(corner[1], 16)));
        });
        context.waitFor(client -> ray.get().isDone(), 6000);
        int ground;
        try (var lease = ray.get().join().orElseThrow()) { ground = lease.value().highestBlockingY(15, 15); }
        var travel = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        game.getServer().runOnServer(server -> travel.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(
            new CubeWorldSession.Target(corner[0] + 0.95, ground + 2, corner[1] + 0.95, 0, 0))));
        context.waitFor(client -> travel.get().isDone(), 6000); travel.get().join();
        context.waitFor(client -> client.player.isOnGround(), 6000);
        game.getServer().runOnServer(server -> {
            var box = player(server).getBoundingBox();
            var support = CubeReadinessWindow.required(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ,
                0, 0, 0, player(server).getStepHeight(), 512).orElseThrow();
            require(support.size() >= 4, "The actual native actor straddles four horizontal cubes before long-distance travel");
            CubeBootstrapSelection selection;
            try { selection = CubeBootstrapSelection.read(server.getSavePath(WorldSavePath.ROOT)).orElseThrow(); }
            catch (java.io.IOException failure) { throw new AssertionError("Cannot read the actual saved simulation allowance", failure); }
            require(27 + support.size() > selection.items().maximumCubes() / 2,
                "Negative control: remote body support plus destination window exceeds the item's simulation-window allowance");
            NeptuneMod.LOGGER.info("CUBE ITEM CORNER TRAVEL SETUP: actual source support{} plus destination27 exceeds simulation allowance{}; support must remain available without becoming item simulation demand",
                support.size(), selection.items().maximumCubes() / 2);
        });
    }
    static Proof beforeQuit(ClientGameTestContext context, TestSingleplayerContext game) {
        game.getServer().runOnServer(server -> {
            var player = player(server); var stack = new ItemStack(Items.DIAMOND, 7); stack.set(DataComponentTypes.CUSTOM_NAME, Text.literal(NAME));
            player.getInventory().setStack(2, stack); player.getInventory().setSelectedSlot(2); player.currentScreenHandler.syncState();
        });
        context.runOnClient(client -> { client.player.getInventory().setSelectedSlot(2); client.player.setPitch(90); });
        context.waitTicks(3);
        await(context, game, server -> CubeItemRuntime.of(server).orElseThrow().ready(CubePosition.fromBlock(player(server).getBlockX(), player(server).getBlockY(), player(server).getBlockZ())));
        oversizedDrop(context, game);
        UUID book = largeBook(context, game);
        context.runOnClient(client -> { require(client.player.dropSelectedItem(false), "One native client Q action sends the drop"); });
        await(context, game, server -> count(player(server)) == 6 && !CubeItemRuntime.of(server).orElseThrow().transferBusy() && dropped(server).size() == 1);
        await(context, game, server -> count(player(server)) == 7 && !CubeItemRuntime.of(server).orElseThrow().transferBusy() && dropped(server).isEmpty());
        NeptuneMod.LOGGER.info("CUBE NATIVE DROP/PICKUP PASS: one normal Q input, native thrown physics/delay/collision, inventory7->6->7, item component deleted without duplicate");
        failedDrop(context, game, false);
        failedDrop(context, game, true);
        checkpointDrop(context, game);
        await(context, game, server -> count(player(server)) == 0 && !CubeItemRuntime.of(server).orElseThrow().transferBusy() && dropped(server).size() == 1);
        var proof = new AtomicReference<Proof>(); var time = new AtomicLong(); var age = new AtomicInteger();
        game.getServer().runOnServer(server -> {
            var item = dropped(server).getFirst();
            item.setPickupDelayInfinite(); item.setVelocity(Vec3d.ZERO); item.setPosition(player(server).getX(), player(server).getY() + 0.3, player(server).getZ());
            require(((CubeItemOwnership) item).neptune$cubeItem() && !item.shouldSave(), "Independent ownership excludes native column saves");
            require(item.getStack().getCount() == 7 && named(item.getStack()), "Native drop retains the complete named stack");
            age.set(item.getItemAge()); time.set(server.getOverworld().getTime());
        });
        context.waitTicks(20);
        game.getServer().runOnServer(server -> {
            var item = dropped(server).getFirst();
            require(item.getItemAge() - age.get() == server.getOverworld().getTime() - time.get(), "Cube owner ticks the native item exactly once per server tick");
            require(item.isOnGround() && item.getY() > 8000, "Native dropped item lands on actual geographic cube terrain above the host height");
            proof.set(new Proof(item.getUuid(), book, CubePosition.fromBlock(item.getBlockX(), item.getBlockY(), item.getBlockZ()), player(server).getX(), player(server).getY(), player(server).getZ(), item.getItemAge(), 0));
            NeptuneMod.LOGGER.info("CUBE ITEM PHYSICS PASS: uuid={} itemY={} ageDelta={} worldTicks={} owner={}", item.getUuid(), item.getY(), item.getItemAge() - age.get(), server.getOverworld().getTime() - time.get(), CubeItemRuntime.of(server).orElseThrow().metrics());
        });
        context.runOnClient(client -> require(client.world.getEntitiesByClass(ItemEntity.class, client.player.getBoundingBox().expand(8), item -> item.getUuid().equals(proof.get().id())).size() == 1,
            "Native entity tracking delivers one full-height client item"));
        context.takeScreenshot("neptune-cube-item-high");
        crossCube(context, game, proof);
        int dirt = fullInventoryFailure(context, game);
        var value = proof.get(); return new Proof(value.id(), value.book(), value.itemCube(), value.x(), value.y(), value.z(), value.age(), dirt);
    }
    private static void checkpointDrop(ClientGameTestContext context, TestSingleplayerContext game) {
        var root = new AtomicReference<java.nio.file.Path>(); var cube = new AtomicReference<CubePosition>();
        game.getServer().runOnServer(server -> {
            var item = books(server).getFirst();
            root.set(server.getSavePath(WorldSavePath.ROOT).resolve("neptune/cube-items-v2"));
            cube.set(CubePosition.fromBlock(item.getBlockX(), item.getBlockY(), item.getBlockZ()));
        });
        try (var hold = CubeSkyWriteGate.arm(root.get(), cube.get(), false)) {
            game.getServer().runOnServer(server -> {
                books(server).getFirst().setCustomName(Text.literal("Neptune checkpoint input control"));
                try { CubeItemRuntime.of(server).orElseThrow().checkpoint(); }
                catch (java.io.IOException failure) { throw new AssertionError("Cannot start the real checkpoint", failure); }
            });
            for (int tick = 0; tick < 300 && !hold.entered(); tick++) { context.waitTicks(1); }
            require(hold.entered(), "A real background item checkpoint reaches its paused writer");
            game.getServer().runOnServer(server -> require(CubeItemRuntime.of(server).orElseThrow().metrics().writing()
                && !CubeItemRuntime.of(server).orElseThrow().transferBusy() && count(player(server)) == 7, "Checkpoint is the sole admission pressure before one Ctrl-Q input"));
            context.runOnClient(client -> require(client.player.dropSelectedItem(true), "One native client Ctrl-Q action sends the full stack during checkpoint IO"));
            var accepted = new AtomicBoolean();
            for (int tick = 0; tick < 20 && !accepted.get(); tick++) {
                context.waitTicks(1); game.getServer().runOnServer(server -> accepted.set(CubeItemRuntime.of(server).orElseThrow().transferBusy()));
            }
            require(accepted.get(), "One Ctrl-Q intent remains queued behind a background checkpoint");
            game.getServer().runOnServer(server -> require(count(player(server)) == 7 && dropped(server).isEmpty(), "Queued checkpoint input does not escrow or publish prematurely"));
        }
        NeptuneMod.LOGGER.info("CUBE ITEM CHECKPOINT INPUT PASS: one native Ctrl-Q queued without retries or early cost while real checkpoint IO was paused");
    }
    static void recover(ClientGameTestContext context, TestSingleplayerContext game, Proof proof) {
        game.getServer().runOnServer(server -> require(CubeItemRuntime.of(server).orElseThrow().waitingForInventory()
            && ((CubePlayerEditMetadata) player(server)).neptune$inventoryEditPending(), "Full-inventory failed drop remains owned after actual quit/reopen"));
        click(context, game, 7);
        await(context, game, server -> !CubeItemRuntime.of(server).orElseThrow().transferBusy() && owed(player(server)) == 1
            && player(server).currentScreenHandler.getCursorStack().isOf(Items.DIRT) && player(server).currentScreenHandler.getCursorStack().getCount() == 64);
        click(context, game, 8); await(context, game, server -> cursor(server) == 1);
        click(context, game, 40); await(context, game, server -> cursor(server) == 0);
        click(context, game, 8); await(context, game, server -> cursor(server) == 64);
        click(context, game, 40); await(context, game, server -> cursor(server) == 2);
        click(context, game, 9); await(context, game, server -> cursor(server) == 0);
        game.getServer().runOnServer(server -> {
            require(player(server).getInventory().getStack(8).isEmpty() && dirt(player(server)) == proof.dirt() && owed(player(server)) == 1,
                "Real native inventory clicks free capacity without deleting a fixture stack or duplicating the owed item");
            NeptuneMod.LOGGER.info("CUBE ITEM FULL REFUND REOPEN PASS: native click/cursor recovery, owed named stone1, all{} dirt preserved", proof.dirt());
        });
        var travel = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        game.getServer().runOnServer(server -> travel.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(new CubeWorldSession.Target(proof.x(), proof.y(), proof.z(), 0, 90))));
        context.waitFor(client -> travel.get().isDone(), 6000); travel.get().join();
        await(context, game, server -> CubeSavedBootstrap.session(server).orElseThrow().phase() == CubeActorTransition.Phase.LIVE && dropped(server).size() == 1);
        game.getServer().runOnServer(server -> {
            var item = dropped(server).getFirst();
            require(item.getUuid().equals(proof.id()) && item.getItemAge() >= proof.age() && item.cannotPickup() && item.getStack().getCount() == 7
                && count(player(server)) == 0 && !item.shouldSave(), "Independent item record restores UUID, age, pickup delay, components and quantity without inventory duplication");
            require(CubePosition.fromBlock(item.getBlockX(), item.getBlockY(), item.getBlockZ()).equals(proof.itemCube()), "A real cross-cube move reopens in the destination cube");
            var bookItem = books(server).stream().filter(value -> value.getUuid().equals(proof.book())).findFirst().orElseThrow();
            require(bookItem.getCustomName() != null && bookItem.getCustomName().getString().equals("Neptune neighboring item changed"), "Unrelated entity metadata changed while the refund was pending survives saving");
            require(validBook(bookItem.getStack()), "All100 multibyte book pages survive cold independent-cube reload");
            item.resetPickupDelay(); item.setNoGravity(false); item.setVelocity(Vec3d.ZERO); item.setPosition(player(server).getX(), player(server).getY(), player(server).getZ());
        });
        await(context, game, server -> count(player(server)) == 7 && dropped(server).isEmpty() && !CubeItemRuntime.of(server).orElseThrow().transferBusy());
        NeptuneMod.LOGGER.info("CUBE ITEM SAVE/REOPEN/PICKUP PASS: {} loaded from its independent high cube, native collision delivered all7 once, tombstone persisted", proof.id());
    }
    private static void oversizedDrop(ClientGameTestContext context, TestSingleplayerContext game) {
        var original = new AtomicReference<ItemStack>();
        game.getServer().runOnServer(server -> {
            original.set(player(server).getInventory().getStack(2).copy());
            try {
                int limit = CubeBootstrapSelection.read(server.getSavePath(WorldSavePath.ROOT)).orElseThrow().items().itemBytes();
                var compound = new net.minecraft.nbt.NbtCompound(); compound.putByteArray("budget_fixture", new byte[limit + 4096]);
                player(server).getInventory().getStack(2).set(DataComponentTypes.CUSTOM_DATA, net.minecraft.component.type.NbtComponent.of(compound)); player(server).currentScreenHandler.syncState();
            } catch (java.io.IOException failure) { throw new AssertionError(failure); }
        });
        context.waitFor(client -> client.player.getInventory().getStack(2).contains(DataComponentTypes.CUSTOM_DATA), 600);
        context.runOnClient(client -> { require(client.player.dropSelectedItem(false), "Native Q predicts an oversized candidate"); require(client.player.getInventory().getStack(2).getCount() == 6, "Native client prediction is observable before correction"); });
        context.waitFor(client -> client.player.getInventory().getStack(2).getCount() == 7, 600);
        game.getServer().runOnServer(server -> {
            require(count(player(server)) == 7 && dropped(server).isEmpty() && !CubeItemRuntime.of(server).orElseThrow().transferBusy()
                && ((CubePlayerEditMetadata) player(server)).neptune$lastInventoryEdit() == null, "Oversized data is rejected before any inventory reservation or world item");
            player(server).getInventory().setStack(2, original.get()); player(server).currentScreenHandler.syncState();
        });
        context.waitFor(client -> !client.player.getInventory().getStack(2).contains(DataComponentTypes.CUSTOM_DATA), 600);
        NeptuneMod.LOGGER.info("CUBE ITEM BYTE BUDGET PASS: oversized native Q candidate rejected before escrow, predicted client count corrected7, no world copy");
    }
    private static final String PAGE = "\u5c9a".repeat(1024);
    private static boolean validBook(ItemStack stack) {
        var book = stack.get(DataComponentTypes.WRITTEN_BOOK_CONTENT);
        return stack.isOf(Items.WRITTEN_BOOK) && book != null && book.getPages(false).size() == 100 && book.getPages(false).stream().allMatch(page -> page.getString().equals(PAGE));
    }
    private static UUID largeBook(ClientGameTestContext context, TestSingleplayerContext game) {
        game.getServer().runOnServer(server -> {
            var book = new ItemStack(Items.WRITTEN_BOOK);
            book.set(DataComponentTypes.WRITTEN_BOOK_CONTENT, new net.minecraft.component.type.WrittenBookContentComponent(net.minecraft.text.RawFilteredPair.of("Neptune native book"), "Neptune test", 0,
                java.util.stream.IntStream.range(0, 100).mapToObj(index -> net.minecraft.text.RawFilteredPair.<Text>of(Text.literal(PAGE))).toList(), true));
            player(server).getInventory().setStack(3, book); player(server).currentScreenHandler.syncState();
        });
        context.runOnClient(client -> client.player.getInventory().setSelectedSlot(3)); context.waitTicks(3);
        context.runOnClient(client -> require(client.player.dropSelectedItem(false), "One native Q drops the large ordinary book"));
        await(context, game, server -> books(server).size() == 1 && !CubeItemRuntime.of(server).orElseThrow().transferBusy());
        await(context, game, server -> books(server).isEmpty() && inventoryBookSlot(player(server)) >= 0 && !CubeItemRuntime.of(server).orElseThrow().transferBusy());
        var slot = new AtomicInteger(); game.getServer().runOnServer(server -> { slot.set(inventoryBookSlot(player(server))); require(validBook(player(server).getInventory().getStack(slot.get())), "All100 Unicode pages return through the native pickup"); });
        context.runOnClient(client -> client.player.getInventory().setSelectedSlot(slot.get())); context.waitTicks(3);
        context.runOnClient(client -> require(client.player.dropSelectedItem(true), "Native Q leaves the complete book in the world for cold reload"));
        await(context, game, server -> books(server).size() == 1 && inventoryBookSlot(player(server)) == -1 && !CubeItemRuntime.of(server).orElseThrow().transferBusy());
        var id = new AtomicReference<UUID>(); game.getServer().runOnServer(server -> { var item = books(server).getFirst(); item.setPickupDelayInfinite(); item.setVelocity(Vec3d.ZERO); item.setPosition(player(server).getX(), player(server).getY() + 0.3, player(server).getZ()); id.set(item.getUuid()); });
        context.runOnClient(client -> client.player.getInventory().setSelectedSlot(2)); context.waitTicks(3);
        NeptuneMod.LOGGER.info("CUBE LARGE VANILLA BOOK PASS: native Q/drop/pickup preserves100 pages of1024 Unicode characters; second drop retained for actual cold reload");
        return id.get();
    }
    private static int inventoryBookSlot(net.minecraft.server.network.ServerPlayerEntity player) { for (int slot = 0; slot < player.getInventory().size(); slot++) { if (validBook(player.getInventory().getStack(slot))) { return slot; } } return -1; }
    private static List<ItemEntity> books(net.minecraft.server.MinecraftServer server) { return server.getOverworld().getEntitiesByClass(ItemEntity.class, player(server).getBoundingBox().expand(24), item -> validBook(item.getStack())); }
    private static void crossCube(ClientGameTestContext context, TestSingleplayerContext game, AtomicReference<Proof> proof) {
        var original = new LinkedHashMap<ChunkPos, net.minecraft.world.entity.EntityTrackingStatus>();
        var start = new AtomicReference<CubePosition>(); var age = new AtomicInteger(); var time = new AtomicLong();
        game.getServer().runOnServer(server -> {
            var item = dropped(server).getFirst(); int x = Math.floorDiv(player(server).getBlockX(), 16) * 16;
            double y = Math.floorDiv(player(server).getBlockY(), 16) * 16 + 15.4;
            require(server.getOverworld().getBlockState(BlockPos.ofFloored(x + 15.4, y, player(server).getZ())).isAir()
                && server.getOverworld().getBlockState(BlockPos.ofFloored(x + 22, y + 6, player(server).getZ())).isAir(), "Crossing probe uses existing geographic air");
            item.setNoGravity(true); item.setPosition(x + 15.4, y, player(server).getZ()); item.setOnGround(false); item.setVelocity(0.35, 0.35, 0);
            start.set(CubePosition.fromBlock(item.getBlockX(), item.getBlockY(), item.getBlockZ())); age.set(item.getItemAge()); time.set(server.getOverworld().getTime());
            var manager = ((dev.neptune.mixin.CubeWorldEntityManagerAccess) server.getOverworld()).neptune$entityManager();
            var access = (dev.neptune.mixin.CubeEntityManagerAccess) manager;
            for (int offset = 0; offset <= 1; offset++) {
                var column = new ChunkPos(start.get().x() + offset, start.get().z());
                var previous = access.neptune$trackingStatuses().get(column.toLong()); original.put(column, previous == null ? net.minecraft.world.entity.EntityTrackingStatus.HIDDEN : previous);
                manager.updateTrackingStatus(column, net.minecraft.world.entity.EntityTrackingStatus.HIDDEN);
            }
        });
        try {
            context.waitTicks(20);
            game.getServer().runOnServer(server -> {
                var manager = ((dev.neptune.mixin.CubeWorldEntityManagerAccess) server.getOverworld()).neptune$entityManager();
                var access = (dev.neptune.mixin.CubeEntityManagerAccess) manager;
                for (var column : original.keySet()) { require(access.neptune$trackingStatuses().get(column.toLong()) == net.minecraft.world.entity.EntityTrackingStatus.HIDDEN, "Native entity columns remain hidden throughout the independent motion"); }
                var item = dropped(server).getFirst(); var now = CubePosition.fromBlock(item.getBlockX(), item.getBlockY(), item.getBlockZ());
                require(now.x() == start.get().x() + 1 && now.y() == start.get().y() + 1, "Native physics crosses both horizontal and vertical16-block cube boundaries");
                require(item.getItemAge() - age.get() == server.getOverworld().getTime() - time.get(), "Independent item ticks continue once per world tick with hidden native columns");
                var raw = new AtomicInteger(); manager.getLookup().forEachIntersects(item.getBoundingBox().expand(0.1), entity -> { if (entity.getUuid().equals(item.getUuid())) { raw.incrementAndGet(); } });
                require(raw.get() == 0, "Negative control: the native hidden-section spatial query cannot find this item");
                require(server.getOverworld().getEntitiesByClass(ItemEntity.class, item.getBoundingBox().expand(0.1), entity -> entity.getUuid().equals(item.getUuid())).size() == 1,
                    "Cube-owned spatial query supplies exactly one item without native section visibility");
                item.setVelocity(Vec3d.ZERO); var value = proof.get(); proof.set(new Proof(value.id(), value.book(), now, value.x(), value.y(), value.z(), item.getItemAge(), value.dirt()));
                NeptuneMod.LOGGER.info("CUBE ITEM INDEPENDENT CROSSING PASS: {} -> {}, native columns HIDDEN, raw spatial results0 versus cube results1, ageDelta={}", start.get(), now, item.getItemAge() - age.get());
            });
        } finally {
            game.getServer().runOnServer(server -> { var manager = ((dev.neptune.mixin.CubeWorldEntityManagerAccess) server.getOverworld()).neptune$entityManager(); original.forEach(manager::updateTrackingStatus); });
        }
        var frozen = new AtomicBoolean(); var frozenAge = new AtomicInteger();
        game.getServer().runOnServer(server -> { frozen.set(server.getTickManager().isFrozen()); frozenAge.set(dropped(server).getFirst().getItemAge()); server.getTickManager().setFrozen(true); });
        try {
            context.waitTicks(8);
            game.getServer().runOnServer(server -> require(dropped(server).getFirst().getItemAge() == frozenAge.get(), "Independent item simulation honors vanilla tick freeze"));
        } finally { game.getServer().runOnServer(server -> server.getTickManager().setFrozen(frozen.get())); }
        NeptuneMod.LOGGER.info("CUBE ITEM TICK FREEZE PASS: native tick-manager freeze preserves the cube-owned item age");
    }
    static void noReplay(ClientGameTestContext context, TestSingleplayerContext game) {
        await(context, game, server -> CubeItemRuntime.of(server).orElseThrow().metrics().pendingLoads() == 0);
        game.getServer().runOnServer(server -> {
            require(count(player(server)) == 7 && dropped(server).isEmpty() && owed(player(server)) == 1 && !CubeItemRuntime.of(server).orElseThrow().transferBusy(), "A third open retains inventory7 and does not resurrect picked-up items or repeat the escrow refund");
            NeptuneMod.LOGGER.info("CUBE ITEM THIRD OPEN PASS: named inventory7, zero world copies, no pending transfer");
        });
    }
    private static void failedDrop(ClientGameTestContext context, TestSingleplayerContext game, boolean afterDecision) {
        try (var gate = gate(game, afterDecision)) {
            context.runOnClient(client -> require(client.player.dropSelectedItem(false), "One native drop reaches the fault case"));
            for (int tick = 0; tick < 1200 && !gate.entered(); tick++) { context.waitTicks(1); }
            require(gate.entered(), "Drop reaches the scoped physical failure point");
            game.getServer().runOnServer(server -> {
                require(count(player(server)) == 6 && ((CubePlayerEditMetadata) player(server)).neptune$inventoryEditPending(), "Original item is native-saved in escrow before component IO");
                if (!afterDecision) {
                    var inventory = player(server).getInventory(); inventory.setStack(4, inventory.getStack(2)); inventory.setStack(2, new ItemStack(Items.DIRT, 64));
                    player(server).currentScreenHandler.syncState();
                }
            });
        }
        if (afterDecision) {
            await(context, game, server -> count(player(server)) == 6 && dropped(server).size() == 1 && !CubeItemRuntime.of(server).orElseThrow().transferBusy());
            await(context, game, server -> count(player(server)) == 7 && dropped(server).isEmpty() && !CubeItemRuntime.of(server).orElseThrow().transferBusy());
            NeptuneMod.LOGGER.info("CUBE ITEM DECIDED WRITE RECOVERY PASS: record write failed after durable redo decision, drop completed/paid once, native pickup restored7");
        } else {
            await(context, game, server -> count(player(server)) == 7 && dropped(server).isEmpty() && !CubeItemRuntime.of(server).orElseThrow().transferBusy());
            game.getServer().runOnServer(server -> {
                var inventory = player(server).getInventory(); require(inventory.getStack(2).isOf(Items.DIRT) && inventory.getStack(2).getCount() == 64, "Refund does not overwrite the newly held dirt");
                inventory.setStack(2, inventory.getStack(4)); inventory.setStack(4, ItemStack.EMPTY); player(server).currentScreenHandler.syncState();
            });
            context.waitFor(client -> named(client.player.getInventory().getStack(2)) && client.player.getInventory().getStack(2).getCount() == 7, 600);
            NeptuneMod.LOGGER.info("CUBE ITEM UNDECIDED WRITE REFUND PASS: pre-decision IO failed, original named item returned to moved stack, different held dirt unchanged");
        }
    }
    private static int fullInventoryFailure(ClientGameTestContext context, TestSingleplayerContext game) {
        game.getServer().runOnServer(server -> {
            var inventory = player(server).getInventory();
            for (int slot = 0; slot < 36; slot++) { inventory.setStack(slot, new ItemStack(Items.DIRT, 64)); }
            inventory.setStack(8, new ItemStack(Items.DIRT, 1)); inventory.setStack(9, new ItemStack(Items.DIRT, 1)); inventory.setStack(40, new ItemStack(Items.DIRT, 1));
            var stone = new ItemStack(Items.STONE, 1); stone.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Neptune owed drop")); inventory.setStack(0, stone);
            inventory.setSelectedSlot(0); player(server).currentScreenHandler.syncState();
        });
        context.runOnClient(client -> client.player.getInventory().setSelectedSlot(0)); context.waitTicks(3);
        try (var gate = gate(game, false)) {
            context.runOnClient(client -> require(client.player.dropSelectedItem(false), "One native Q action reserves the final stone"));
            for (int tick = 0; tick < 1200 && !gate.entered(); tick++) { context.waitTicks(1); }
            require(gate.entered(), "Final-item drop reaches its pre-decision failure point");
            game.getServer().runOnServer(server -> { require(owed(player(server)) == 0, "The only stone is reserved"); player(server).getInventory().setStack(0, new ItemStack(Items.DIRT, 64)); player(server).currentScreenHandler.syncState(); });
        }
        await(context, game, server -> CubeItemRuntime.of(server).orElseThrow().waitingForInventory());
        var count = new AtomicInteger(); game.getServer().runOnServer(server -> {
            require(owed(player(server)) == 0 && dropped(server).size() == 1, "Full inventory retains the owed stone separately from the earlier durable diamond drop");
            books(server).getFirst().setCustomName(Text.literal("Neptune neighboring item changed"));
            count.set(dirt(player(server)));
        });
        NeptuneMod.LOGGER.info("CUBE ITEM FULL REFUND OWNERSHIP PASS: one named stone remains journal-owned, native inventory full, independent high diamond7 retained across pending quit");
        return count.get();
    }
    private static CubeSkyWriteGate.Hold gate(TestSingleplayerContext game, boolean afterDecision) {
        var root = new AtomicReference<java.nio.file.Path>(); var cube = new AtomicReference<CubePosition>();
        game.getServer().runOnServer(server -> { root.set(server.getSavePath(WorldSavePath.ROOT).resolve(afterDecision ? "neptune/cube-items-v2/records" : "neptune/cube-items-v2")); cube.set(CubePosition.fromBlock(player(server).getBlockX(), player(server).getBlockY(), player(server).getBlockZ())); });
        return CubeSkyWriteGate.armAfterTransferIntent(root.get(), cube.get(), true);
    }
    private static void click(ClientGameTestContext context, TestSingleplayerContext game, int inventorySlot) {
        var slot = new AtomicInteger(); game.getServer().runOnServer(server -> slot.set(player(server).currentScreenHandler.getSlotIndex(player(server).getInventory(), inventorySlot).orElseThrow()));
        context.runOnClient(client -> client.interactionManager.clickSlot(client.player.currentScreenHandler.syncId, slot.get(), 0, SlotActionType.PICKUP, client.player));
    }
    private static int cursor(net.minecraft.server.MinecraftServer server) { return player(server).currentScreenHandler.getCursorStack().getCount(); }
    private static int dirt(net.minecraft.server.network.ServerPlayerEntity player) {
        int count = player.currentScreenHandler.getCursorStack().isOf(Items.DIRT) ? player.currentScreenHandler.getCursorStack().getCount() : 0;
        for (int slot = 0; slot < player.getInventory().size(); slot++) { var item = player.getInventory().getStack(slot); if (item.isOf(Items.DIRT)) { count += item.getCount(); } } return count;
    }
    private static int owed(net.minecraft.server.network.ServerPlayerEntity player) {
        int count = 0; for (int slot = 0; slot < player.getInventory().size(); slot++) { var item = player.getInventory().getStack(slot); if (item.isOf(Items.STONE) && item.getName().getString().equals("Neptune owed drop")) { count += item.getCount(); } } return count;
    }
    private static boolean named(ItemStack stack) { return stack.isOf(Items.DIAMOND) && stack.getName().getString().equals(NAME); }
    private static int count(net.minecraft.server.network.ServerPlayerEntity player) {
        int count = 0; for (int slot = 0; slot < player.getInventory().size(); slot++) { var item = player.getInventory().getStack(slot); if (named(item)) { count += item.getCount(); } } return count;
    }
    private static List<ItemEntity> dropped(net.minecraft.server.MinecraftServer server) {
        return server.getOverworld().getEntitiesByClass(ItemEntity.class, player(server).getBoundingBox().expand(24), item -> named(item.getStack()));
    }
    private static net.minecraft.server.network.ServerPlayerEntity player(net.minecraft.server.MinecraftServer server) { return server.getPlayerManager().getPlayerList().getFirst(); }
    private static void await(ClientGameTestContext context, TestSingleplayerContext game, Predicate<net.minecraft.server.MinecraftServer> predicate) {
        var done = new AtomicBoolean();
        for (int tick = 0; tick < 2400 && !done.get(); tick++) {
            game.getServer().runOnServer(server -> done.set(predicate.test(server)));
            if (!done.get()) { context.waitTicks(1); }
        }
        require(done.get(), "Real cube item lifecycle reaches its expected state");
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
