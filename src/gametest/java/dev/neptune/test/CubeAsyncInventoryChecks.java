package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.item.Items;
import net.minecraft.nbt.*;
import net.minecraft.util.WorldSavePath;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.*;

final class CubeAsyncInventoryChecks {
    static CubeInventoryIoGate.Hold armQuit(ClientGameTestContext context, TestSingleplayerContext game) {
        var hold = new AtomicReference<CubeInventoryIoGate.Hold>();
        game.getServer().runOnServer(server -> {
            var player = CubeSurvivalInputChecks.player(server);
            require(((CubePlayerEditMetadata) player).neptune$inventoryEditPending(), "Actual full-inventory mining escrow remains owned before quit");
            hold.set(CubeInventoryIoGate.arm(server.getSavePath(WorldSavePath.PLAYERDATA), player.getUuid(), false));
            hold.get().quitSession = CubeSavedBootstrap.session(server).orElseThrow();
            server.getPlayerManager().saveAllPlayerData();
        });
        try {
            for (int tick = 0; tick < 300 && !hold.get().entered(); tick++) { context.waitTicks(1); }
            require(hold.get().entered(), "An actual native UUID save is paused before actual quit");
            return hold.get();
        } catch (Throwable failure) { hold.get().close(); throw failure; }
    }
    static void verifyQuit(CubeInventoryIoGate.Hold hold) {
        require(hold.entered() && hold.stopped, "Actual actor stop, not fixture cleanup, released the paused native writer");
        NeptuneMod.LOGGER.info("ASYNC INVENTORY ACTUAL QUIT PASS: matching actor stop released paused native UUID IO; actual world close returned");
    }
    static void verify(ClientGameTestContext context, TestSingleplayerContext game) {
        for (boolean fail : new boolean[]{false, true}) { verify(context, game, fail); }
    }
    private static void verify(ClientGameTestContext context, TestSingleplayerContext game, boolean fail) {
        var path = new AtomicReference<Path>(); var uuid = new AtomicReference<UUID>(); var slot = new AtomicInteger(-1);
        CubeSurvivalInputChecks.await(context, game, server -> {
            var metrics = CubeInventoryPersistence.metrics(server);
            return !metrics.writing() && metrics.pending() == 0 && !CubeItemRuntime.of(server).orElseThrow().transferBusy();
        });
        game.getServer().runOnServer(server -> {
            var player = CubeSurvivalInputChecks.player(server);
            for (int index = 0; index < 36; index++) { if (player.getInventory().getStack(index).isOf(Items.DIRT)) { slot.set(index); break; } }
            require(slot.get() >= 0 && count(player) == 1, "The actual gathered dirt is the resource used by the async test");
            player.getInventory().setSelectedSlot(slot.get()); player.currentScreenHandler.syncState();
            path.set(server.getSavePath(WorldSavePath.PLAYERDATA)); uuid.set(player.getUuid());
        });
        context.runOnClient(client -> { client.player.getInventory().setSelectedSlot(slot.get()); client.player.setPitch(90); }); context.waitTicks(3);
        try (var hold = CubeInventoryIoGate.arm(path.get(), uuid.get(), fail)) {
            context.runOnClient(client -> require(client.player.dropSelectedItem(false), "One native Q input starts the real resource reservation"));
            for (int tick = 0; tick < 300 && !hold.entered(); tick++) { context.waitTicks(1); }
            require(hold.entered(), "Native UUID writer reaches the worker-only delay");
            game.getServer().runOnServer(server -> {
                var player = CubeSurvivalInputChecks.player(server); var items = CubeItemRuntime.of(server).orElseThrow();
                require(count(player) == 0 && items.transferBusy() && items.metrics().items() == 0,
                    "Cost is escrowed but no dropped item publishes before its inventory receipt persists");
                server.getPlayerManager().saveAllPlayerData(); server.getPlayerManager().saveAllPlayerData();
                var metrics = CubeInventoryPersistence.metrics(server);
                require(metrics.writing() && metrics.pending() == 1, "Ordinary native autosaves coalesce behind, without replacing, the receipt");
            });
            context.waitTicks(20);
            require(hold.ticks.get() >= 5, "Server ticks continue while native UUID disk IO is paused");
            game.getServer().runOnServer(server -> require(CubeItemRuntime.of(server).orElseThrow().transferBusy()
                && CubeItemRuntime.of(server).orElseThrow().metrics().items() == 0, "Pending IO cannot become a free published drop"));
            NeptuneMod.LOGGER.info("ASYNC INVENTORY LIVE TICKS PASS: fail={} serverTicks={} ordinary saves queued behind actual native Q escrow", fail, hold.ticks.get());
        }
        CubeSurvivalInputChecks.await(context, game, server -> count(CubeSurvivalInputChecks.player(server)) == 1
            && !CubeItemRuntime.of(server).orElseThrow().transferBusy() && CubeItemRuntime.of(server).orElseThrow().metrics().items() == 0);
        var edit = new AtomicReference<UUID>(); var receipt = new AtomicReference<UUID>();
        game.getServer().runOnServer(server -> {
            var metadata = (CubePlayerEditMetadata) CubeSurvivalInputChecks.player(server);
            require(!metadata.neptune$inventoryEditPending(), "Success/pickup or failed-save refund settles the native marker");
            edit.set(metadata.neptune$lastInventoryEdit()); receipt.set(metadata.neptune$inventorySaveReceipt());
            server.getPlayerManager().saveAllPlayerData();
        });
        CubeSurvivalInputChecks.await(context, game, server -> !CubeInventoryPersistence.metrics(server).writing() && CubeInventoryPersistence.metrics(server).pending() == 0);
        try {
            var saved = NbtIo.readCompressed(path.get().resolve(uuid.get() + ".dat"), NbtSizeTracker.of(16L * 1048576));
            require(saved.getString("neptune_edit_id_v1", "").equals(edit.get().toString()) && !saved.getBoolean("neptune_edit_pending_v1", true)
                && saved.getString("neptune_inventory_save_v1", "").equals(receipt.get().toString()), "Later ordinary autosaves cannot roll back the settled UUID receipt");
        } catch (java.io.IOException failure) { throw new AssertionError(failure); }
        NeptuneMod.LOGGER.info("ASYNC INVENTORY RESOURCE/ORDER PASS: fail={} actual dirt1 restored once, no dropped entity, latest native receipt retained", fail);
    }
    private static int count(net.minecraft.server.network.ServerPlayerEntity player) {
        int result = 0; for (int slot = 0; slot < 36; slot++) { var stack = player.getInventory().getStack(slot); if (stack.isOf(Items.DIRT)) { result += stack.getCount(); } } return result;
    }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
