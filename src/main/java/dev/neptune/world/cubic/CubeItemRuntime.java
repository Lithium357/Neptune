package dev.neptune.world.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeItemSettings;
import dev.neptune.cubic.*;
import dev.neptune.mixin.CubeEntityManagerAccess;
import dev.neptune.mixin.CubeWorldEntityManagerAccess;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.item.ItemStack;
import dev.neptune.mixin.CubeNativeDropAccess;
import dev.neptune.mixin.CubeItemAccess;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/** Independent item component persistence and 3D simulation; native trackers are a transport adapter. */
public final class CubeItemRuntime implements AutoCloseable {
    private static final Map<MinecraftServer, CubeItemRuntime> worlds = new ConcurrentHashMap<>();
    private final MinecraftServer server;
    private final ServerWorld world;
    private final NativeCubeRepository repository;
    private final CubeItemSettings limits;
    private final CubeBatchStore store;
    private final CubeItemTransferJournal journal;
    private final long playerNbtBytes;
    private final boolean miningSupported;
    private final CubeResourceRules resourceRules;
    private final ThreadPoolExecutor io;
    private final Map<CubePosition, CompletableFuture<Optional<byte[]>>> loading = new LinkedHashMap<>();
    private final Map<CubePosition, byte[]> saved = new LinkedHashMap<>();
    private final Map<CubePosition, UUID> receipts = new HashMap<>();
    private final Map<UUID, Owned> items = new LinkedHashMap<>();
    private Set<CubePosition> desired = Set.of();
    private CompletableFuture<Void> writing;
    private Map<CubePosition, byte[]> written;
    private boolean ownTick, closed, stopping, failed;
    private Transfer transfer;
    private net.minecraft.world.entity.EntityLookup<Entity> nativeLookup, itemLookup;
    private long ticks, commits, loads;
    private long lastWorldTime;
    private long inventorySaves, inventorySaveNanos, maximumInventorySaveNanos, settledTransfers;
    private static final class Owned {
        final ItemEntity entity;
        boolean tracked, removing;
        Owned(ItemEntity entity) { this.entity = entity; }
    }
    private enum TransferPhase { FLUSH, PREPARING, RESERVING, MINING_ADMIT, MINING_WRITE, WRITING, RESOLVING, CLEARING }
    private static final class Transfer {
        CubeItemTransferJournal.Intent intent;
        final CubeItemTransferJournal.Kind kind;
        final ItemStack item;
        final int slot;
        final CubePosition cube;
        final UUID entity;
        ItemEntity detached;
        ServerPlayerEntity player;
        TransferPhase phase;
        CompletableFuture<Void> preparing, clearing, reservationSave, settlementSave;
        CompletableFuture<TransferOutcome> truth;
        byte[] before, after;
        boolean inventoryApplied, liveApplied, waiting, awardEffects, effectsApplied;
        int effectQuantity;
        int miningRetries;
        volatile IOException rejected;
        CubeMiningPlan mining;
        List<ItemEntity> drops;
        java.util.function.BooleanSupplier valid;
        NativeCubeRepository.MutationTicket ticket;
        ServerCubeInterest.Edit edit;
        Transfer(CubeItemTransferJournal.Kind kind, ServerPlayerEntity player, int slot, ItemEntity target, ItemStack item) {
            this.kind = kind; this.player = player; this.slot = slot; this.detached = target; this.item = item;
            cube = cube(target); entity = target.getUuid(); phase = TransferPhase.FLUSH;
        }
        Transfer(CubeItemTransferJournal.Intent intent, ItemStack item, byte[] before, byte[] after) {
            this.intent = intent; kind = intent.kind(); slot = intent.slot(); cube = intent.cube(); entity = intent.entity(); this.item = item;
            this.before = before; this.after = after; phase = TransferPhase.RESOLVING;
        }
        Transfer(ServerPlayerEntity player, CubeMiningPlan mining, ItemStack tool, List<ItemEntity> drops, java.util.function.BooleanSupplier valid) {
            kind = CubeItemTransferJournal.Kind.MINE; this.player = player; slot = player.getInventory().getSelectedSlot(); item = tool;
            this.mining = mining; this.drops = drops; this.valid = valid;
            cube = CubePosition.fromBlock(mining.position.getX(), mining.position.getY(), mining.position.getZ());
            entity = UUID.randomUUID(); phase = TransferPhase.FLUSH;
        }
    }
    private record TransferOutcome(boolean committed, byte[] component) { }
    public record Metrics(int cubes, int items, int pendingLoads, boolean writing, long loads, long commits) { }
    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var owner = worlds.get(server); if (owner != null) { owner.tick(); }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var owner = worlds.get(server);
            if (owner != null) {
                try { owner.close(); worlds.remove(server); }
                catch (IOException failure) { throw new IllegalStateException("Cube item persistence did not drain; data retained", failure); }
            }
        });
    }
    public static void open(MinecraftServer server, CubeBootstrapSelection selection) throws IOException {
        if (selection.items() == null) { return; }
        if (worlds.containsKey(server)) { throw new IllegalStateException("Cube item world already open"); }
        worlds.put(server, new CubeItemRuntime(server, selection));
    }
    public static Optional<CubeItemRuntime> of(MinecraftServer server) { return Optional.ofNullable(worlds.get(server)); }
    public static net.minecraft.world.entity.EntityLookup<Entity> lookup(ServerWorld world, net.minecraft.world.entity.EntityLookup<Entity> original) {
        var runtime = worlds.get(world.getServer());
        if (runtime == null || runtime.world != world || runtime.closed) { return original; }
        runtime.owner();
        if (runtime.nativeLookup != original) {
            runtime.nativeLookup = original;
            runtime.itemLookup = new CubeItemLookup(original, () -> runtime.items.values().stream()
                .filter(value -> value.tracked && !value.removing && runtime.simulates(value.entity)).map(value -> value.entity).toList(),
                entity -> { var item = runtime.items.get(entity.getUuid()); return item == null || item.tracked && !item.removing && runtime.simulates(item.entity); });
        }
        return runtime.itemLookup;
    }
    private CubeItemRuntime(MinecraftServer server, CubeBootstrapSelection selection) throws IOException {
        this.server = server; world = server.getOverworld(); repository = CubeSavedBootstrap.repository(server).orElseThrow();
        limits = selection.items(); miningSupported = selection.format() == 5 || selection.format() == 6 || selection.format() == 7;
        resourceRules = new CubeResourceRules(selection.format() == 6 || selection.format() == 7);
        lastWorldTime = world.getTime();
        playerNbtBytes = selection.playerEdits().playerNbtBytes();
        if (java.nio.file.Files.exists(server.getSavePath(WorldSavePath.ROOT).resolve("neptune/cube-items-v1/records/world.json"))) {
            throw new IOException("Prototype item component v1 requires its matching build; no automatic conversion");
        }
        store = new CubeBatchStore(server.getSavePath(WorldSavePath.ROOT).resolve("neptune/cube-items-v2"), selection.definition(),
            limits.diskBytes() - CubeItemTransferJournal.diskBytes(limits.payloadBytes(), miningSupported), limits.payloadBytes(), limits.batchBytes(), limits.maximumCubes());
        try { journal = new CubeItemTransferJournal(server.getSavePath(WorldSavePath.ROOT).resolve("neptune/item-transfers-v1"), selection.definition(), limits.payloadBytes(), miningSupported); }
        catch (IOException | RuntimeException failure) { store.close(); throw failure; }
        io = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(limits.maximumCubes() + 2),
            job -> { var thread = new Thread(job, "neptune-cube-items-io"); thread.setDaemon(true); return thread; }, new ThreadPoolExecutor.AbortPolicy());
        try {
            var pending = journal.pending();
            if (pending.isPresent()) {
                if (CubeSurvivalEdits.of(server).orElseThrow().busy()) { throw new IOException("Two inventory journals claim this world; refusing a guess"); }
                var intent = pending.orElseThrow();
                byte[] before = componentBytes(intent.before()), after = componentBytes(intent.after());
                transfer = new Transfer(intent, intent.kind() == CubeItemTransferJournal.Kind.MINE ? CubeNativeItemCodec.decodeOptional(server, intent.item(), limits.itemBytes())
                    : CubeNativeItemCodec.decode(server, intent.item(), limits.itemBytes()), before, after);
                if (intent.kind() == CubeItemTransferJournal.Kind.MINE) { transfer.mining = new CubeMiningPlan(server, intent.mining(), transfer.item, limits.itemBytes(), resourceRules); }
                validateTransfer(transfer);
                if (transfer.mining != null) { transfer.ticket = repository().reserveMutation(intent.id(), transfer.mining.position, transfer.mining.block, net.minecraft.block.Blocks.AIR.getDefaultState()); }
                transfer.truth = work(() -> outcome(transfer));
            }
        } catch (IOException | RuntimeException failure) { io.shutdown(); journal.close(); store.close(); throw failure; }
    }
    private byte[] componentBytes(String encoded) throws IOException {
        if (encoded.length() > (long) limits.payloadBytes() * 4 / 3 + 4) { throw new IOException("Oversized transfer component"); }
        try { byte[] bytes = Base64.getDecoder().decode(encoded); if (bytes.length > limits.payloadBytes()) { throw new IOException("Oversized transfer component"); } return bytes; }
        catch (IllegalArgumentException failure) { throw new IOException("Invalid transfer component", failure); }
    }
    private void validateTransfer(Transfer operation) throws IOException {
        if (NativeCubeItems.receipt(operation.before, limits).isPresent()
            || !NativeCubeItems.receipt(operation.after, limits).filter(operation.intent.id()::equals).isPresent()) { throw new IOException("Invalid component transfer receipt"); }
        var before = NativeCubeItems.restore(world, operation.cube, operation.before, limits);
        var after = NativeCubeItems.restore(world, operation.cube, operation.after, limits);
        if (operation.kind == CubeItemTransferJournal.Kind.MINE) {
            var newById = new HashMap<UUID, ItemEntity>(); after.forEach(item -> newById.put(item.getUuid(), item));
            for (var previous : before) {
                var next = newById.get(previous.getUuid());
                if (next == null || !ItemStack.areEqual(previous.getStack(), next.getStack())) { throw new IOException("Mining changes an unrelated saved item"); }
            }
            if (after.size() < before.size()) { throw new IOException("Invalid mining component outcome"); }
            return;
        }
        var old = before.stream().filter(item -> item.getUuid().equals(operation.entity)).findFirst();
        var next = after.stream().filter(item -> item.getUuid().equals(operation.entity)).findFirst();
        operation.effectQuantity = operation.kind == CubeItemTransferJournal.Kind.DROP ? operation.item.getCount() : old.map(item -> item.getStack().getCount()).orElse(0);
        if (operation.detached == null && operation.kind == CubeItemTransferJournal.Kind.PICKUP) { operation.detached = old.orElse(null); }
        if (operation.kind == CubeItemTransferJournal.Kind.DROP) {
            if (old.isPresent() || next.isEmpty() || !ItemStack.areItemsAndComponentsEqual(next.orElseThrow().getStack(), operation.item)
                || next.orElseThrow().getStack().getCount() != operation.item.getCount()) { throw new IOException("Invalid reserved drop component"); }
        } else {
            if (old.isEmpty() || !ItemStack.areItemsAndComponentsEqual(old.orElseThrow().getStack(), operation.item)) { throw new IOException("Invalid reserved pickup component"); }
            int remainder = old.orElseThrow().getStack().getCount() - operation.item.getCount();
            if (remainder < 0 || remainder == 0 && next.isPresent() || remainder > 0 && (next.isEmpty()
                || !ItemStack.areItemsAndComponentsEqual(next.orElseThrow().getStack(), operation.item) || next.orElseThrow().getStack().getCount() != remainder)) {
                throw new IOException("Invalid pickup remainder");
            }
        }
    }
    public boolean transferBusy() { owner(); return transfer != null; }
    public boolean waitingForInventory() { owner(); return transfer != null && transfer.waiting; }
    public boolean ownsPending(ServerPlayerEntity player) { owner(); return transfer != null && transfer.intent != null && transfer.intent.player().equals(player.getUuid()); }
    private NativeCubeRepository repository() { return repository; }
    public boolean supportsMining() { return miningSupported; }
    public boolean supportsMiningBlock(net.minecraft.block.BlockState state) { owner(); return resourceRules.block(state, false); }
    public void mine(ServerPlayerEntity player, net.minecraft.util.math.BlockPos position, net.minecraft.block.BlockState block,
                     java.util.function.BooleanSupplier valid) throws IOException {
        owner(); var cube = CubePosition.fromBlock(position.getX(), position.getY(), position.getZ());
        if (!miningSupported || transfer != null || writing != null || failed || !ready(cube)
            || CubeSurvivalEdits.of(server).orElseThrow().busy() || !CubeSavedBootstrap.session(server).orElseThrow().interest().editReady()) {
            throw new CubeResidency.CapacityException("Mining is waiting for terrain or an earlier inventory edit");
        }
        if (!valid.getAsBoolean() || !resourceRules.block(block, false) || block.isAir()
            || block.hasBlockEntity() || !block.getFluidState().isEmpty() || !block.isFullCube(world, position)) { throw new IOException("Unsupported/changed mining target"); }
        var plan = new CubeMiningPlan(player, position, block, resourceRules); var tool = player.getMainHandStack().copy();
        CubeNativeItemCodec.encodeOptional(server, tool, limits.itemBytes()); plan.encode(server, limits.itemBytes());
        var drops = new ArrayList<ItemEntity>();
        if (player.canHarvest(block) && world.getGameRules().getValue(net.minecraft.world.rule.GameRules.DO_TILE_DROPS)) {
            for (var stack : net.minecraft.block.Block.getDroppedStacks(block, world, position, null, player, tool)) {
                if (stack.isEmpty()) { continue; }
                var entity = new ItemEntity(world, position.getX() + 0.5, position.getY() + 0.5, position.getZ() + 0.5, stack.copy());
                entity.setToDefaultPickupDelay(); drops.add(entity);
            }
        }
        if (items.size() + drops.size() > limits.maximumEntities()) { throw new CubeResidency.CapacityException("Mining drops exceed item residency"); }
        var prospective = new ArrayList<>(componentEntities(cube)); prospective.addAll(drops);
        NativeCubeItems.withReceipt(NativeCubeItems.capture(cube, prospective, limits), UUID.randomUUID(), limits);
        transfer = new Transfer(player, plan, tool, drops, valid);
    }
    public static boolean dropSelected(ServerPlayerEntity player, boolean all) {
        var runtime = runtime(player); if (runtime == null || player.getEntityWorld() != runtime.world) { return false; }
        runtime.owner();
        try {
            var scene = CubeSavedBootstrap.session(runtime.server).orElse(null);
            var selected = player.getInventory().getSelectedStack();
            if (runtime.transfer != null || runtime.failed || CubeSurvivalEdits.of(runtime.server).orElseThrow().busy()
                || scene == null || scene.phase() != CubeActorTransition.Phase.LIVE || CubeActorHolds.held(player) || selected.isEmpty()) {
                player.currentScreenHandler.syncState(); return true;
            }
            var item = selected.copyWithCount(all ? selected.getCount() : 1); CubeNativeItemCodec.encode(runtime.server, item, runtime.limits.itemBytes());
            var entity = ((CubeNativeDropAccess) player).neptune$createItemEntity(item.copy(), false, true);
            if (entity == null || !runtime.ready(cube(entity)) || runtime.items.size() >= runtime.limits.maximumEntities()) { player.currentScreenHandler.syncState(); return true; }
            var prospective = new ArrayList<>(runtime.componentEntities(cube(entity))); prospective.add(entity);
            NativeCubeItems.withReceipt(NativeCubeItems.capture(cube(entity), prospective, runtime.limits), UUID.randomUUID(), runtime.limits);
            runtime.transfer = new Transfer(CubeItemTransferJournal.Kind.DROP, player, player.getInventory().getSelectedSlot(), entity, item);
        } catch (IOException failure) { NeptuneMod.LOGGER.warn("Cannot prepare bounded item drop; inventory retained", failure); player.currentScreenHandler.syncState(); }
        return true;
    }
    public static boolean pickup(ItemEntity item, net.minecraft.entity.player.PlayerEntity actor) {
        var runtime = runtime(item); var owned = owned(item);
        if (owned == null || !(actor instanceof ServerPlayerEntity player)) { return false; }
        if (runtime.transfer != null || runtime.writing != null || runtime.failed || item.isRemoved() || item.cannotPickup()
            || CubeSurvivalEdits.of(runtime.server).orElseThrow().busy() || !runtime.ready(cube(item))) { return true; }
        var exclusive = ((CubeItemAccess) item).neptune$pickupOwner();
        if (exclusive != null && !exclusive.equals(player.getUuid())) { return true; }
        int fits = CubeInventoryDelivery.fits(player, item.getStack());
        if (fits > 0) { runtime.transfer = new Transfer(CubeItemTransferJournal.Kind.PICKUP, player, player.getInventory().getSelectedSlot(), item, item.getStack().copyWithCount(fits)); }
        return true;
    }
    private List<ItemEntity> componentEntities(CubePosition cube) {
        return items.values().stream().map(value -> value.entity).filter(entity -> !entity.isRemoved() && cube(entity).equals(cube)).toList();
    }
    private void prepareTransfer(Transfer operation) throws IOException {
        var actor = server.getPlayerManager().getPlayer(operation.player.getUuid());
        if (stopping || actor != operation.player || !actor.isAlive()) { transfer = null; return; }
        if (operation.kind != CubeItemTransferJournal.Kind.PICKUP) {
            var selected = actor.getInventory().getStack(operation.slot);
            if (actor.getInventory().getSelectedSlot() != operation.slot || (operation.kind == CubeItemTransferJournal.Kind.MINE
                ? !ItemStack.areEqual(selected, operation.item) || !operation.valid.getAsBoolean()
                : selected.getCount() < operation.item.getCount() || !ItemStack.areItemsAndComponentsEqual(selected, operation.item))) {
                actor.currentScreenHandler.syncState(); transfer = null; return;
            }
        }
        operation.before = saved.get(operation.cube);
        if (operation.before == null) { throw new IOException("Transfer lost its loaded component"); }
        var entities = new ArrayList<>(componentEntities(operation.cube));
        if (operation.kind == CubeItemTransferJournal.Kind.MINE) { entities.addAll(operation.drops); }
        else if (operation.kind == CubeItemTransferJournal.Kind.DROP) { entities.add(operation.detached); }
        else {
            if (!entities.remove(operation.detached)) { throw new IOException("Pickup lost its native item"); }
            int remainder = operation.detached.getStack().getCount() - operation.item.getCount();
            if (remainder > 0) {
                var copy = NativeCubeItems.restore(world, operation.cube, NativeCubeItems.capture(operation.cube, List.of(operation.detached), limits), limits).getFirst();
                copy.setStack(operation.item.copyWithCount(remainder)); entities.add(copy);
            }
        }
        var id = UUID.randomUUID();
        operation.after = NativeCubeItems.withReceipt(NativeCubeItems.capture(operation.cube, entities, limits), id, limits);
        operation.intent = new CubeItemTransferJournal.Intent(operation.mining == null ? 1 : 2, id, actor.getUuid(), operation.kind, operation.slot, operation.cube, operation.entity,
            operation.mining == null ? CubeNativeItemCodec.encode(server, operation.item, limits.itemBytes()) : CubeNativeItemCodec.encodeOptional(server, operation.item, limits.itemBytes()),
            Base64.getEncoder().encodeToString(operation.before), Base64.getEncoder().encodeToString(operation.after), operation.mining == null ? null : operation.mining.encode(server, limits.itemBytes()));
        validateTransfer(operation);
        if (operation.mining != null) { operation.ticket = repository().reserveMutation(id, operation.mining.position, operation.mining.block, net.minecraft.block.Blocks.AIR.getDefaultState()); }
        operation.preparing = work(() -> {
            try {
                var prior = store.read(operation.cube);
                if (prior.isEmpty()) { store.write(Map.of(operation.cube, operation.before)); }
                else if (!Arrays.equals(prior.orElseThrow(), operation.before)) { throw new IOException("Transfer source changed before reservation"); }
                store.requireWriteCapacity(Map.of(operation.cube, operation.after)); journal.prepare(operation.intent);
            } catch (CubeFileStore.DiskCapacityException capacity) { operation.rejected = capacity; }
            return null;
        }); operation.phase = TransferPhase.PREPARING;
    }
    private TransferOutcome outcome(Transfer operation) throws IOException {
        if (operation.mining != null) {
            var position = operation.mining.position;
            var block = repository().savedForSky(operation.cube).orElseThrow(() -> new IOException("Mining's durable terrain is missing"))
                .blockState(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16));
            store.recoverPending(); var actual = store.read(operation.cube).orElseThrow(() -> new IOException("Mining component is missing"));
            var receipt = NativeCubeItems.receipt(actual, limits);
            if (block.equals(operation.mining.block) && receipt.isEmpty()) { return new TransferOutcome(false, actual); }
            if (!block.equals(net.minecraft.block.Blocks.AIR.getDefaultState())) { throw new IOException("Mining has neither its old terrain nor its recorded AIR outcome"); }
            if (receipt.filter(operation.intent.id()::equals).isPresent()) { return new TransferOutcome(true, actual); }
            if (receipt.isPresent() || !Arrays.equals(actual, operation.before)) { throw new IOException("Mining component has an unrelated outcome; refusing a guess"); }
            store.write(Map.of(operation.cube, operation.after)); return new TransferOutcome(true, operation.after);
        }
        store.recoverPending(); var actual = store.read(operation.cube).orElseThrow(() -> new IOException("Transfer component is missing"));
        var receipt = NativeCubeItems.receipt(actual, limits);
        if (receipt.isEmpty()) { return new TransferOutcome(false, actual); }
        if (receipt.orElseThrow().equals(operation.intent.id())) { return new TransferOutcome(true, actual); }
        throw new IOException("Item component receipt belongs to another transfer");
    }
    private void transferTick(boolean stopping) throws IOException {
        var operation = transfer; if (operation == null || operation.player == null) { return; }
        var current = server.getPlayerManager().getPlayer(operation.player.getUuid());
        if (current != null && current != operation.player) { operation.player = current; }
        switch (operation.phase) {
            case FLUSH -> {
                if (writing != null) { return; }
                var dirty = snapshot();
                if (!dirty.isEmpty()) { written = dirty; writing = work(() -> { store.write(dirty); return null; }); return; }
                prepareTransfer(operation);
            }
            case PREPARING -> {
                if (!operation.preparing.isDone()) { return; }
                operation.preparing.join();
                if (operation.rejected != null) {
                    if (operation.ticket != null) { operation.ticket.close(); }
                    operation.player.sendMessage(Text.literal("Neptune's item storage budget is full; this action was not applied."), true);
                    operation.player.currentScreenHandler.syncState(); transfer = null; return;
                }
                var selected = operation.player.getInventory().getStack(operation.slot);
                if (operation.kind != CubeItemTransferJournal.Kind.PICKUP) {
                    if (stopping || server.getPlayerManager().getPlayer(operation.player.getUuid()) != operation.player || !operation.player.isAlive()
                        || operation.player.getInventory().getSelectedSlot() != operation.slot || (operation.mining != null
                            ? !operation.valid.getAsBoolean() || !ItemStack.areEqual(selected, operation.item)
                            : selected.getCount() < operation.item.getCount() || !ItemStack.areItemsAndComponentsEqual(selected, operation.item))) {
                        operation.truth = CompletableFuture.completedFuture(new TransferOutcome(false, operation.before)); operation.phase = TransferPhase.RESOLVING; return;
                    }
                    selected.decrement(operation.item.getCount()); metadata(operation.player).neptune$inventoryEdit(operation.intent.id(), true);
                    operation.player.getInventory().markDirty(); operation.player.currentScreenHandler.sendContentUpdates();
                    try { operation.reservationSave = saveInventory(operation, true); operation.phase = TransferPhase.RESERVING; return; }
                    catch (IOException | RuntimeException failure) {
                        NeptuneMod.LOGGER.warn("Drop inventory reservation did not save; retaining the original item for recovery", failure);
                        operation.truth = CompletableFuture.completedFuture(new TransferOutcome(false, operation.before)); operation.phase = TransferPhase.RESOLVING; return;
                    }
                }
                startTransferWrite(operation);
            }
            case RESERVING -> {
                if (!operation.reservationSave.isDone()) { return; }
                try { operation.reservationSave.join(); }
                catch (CompletionException failure) {
                    NeptuneMod.LOGGER.warn("Inventory reservation failed; inspecting the unchanged resource outcome", failure);
                    operation.truth = CompletableFuture.completedFuture(new TransferOutcome(false, operation.before)); operation.phase = TransferPhase.RESOLVING; return;
                }
                startTransferWrite(operation);
            }
            case MINING_ADMIT -> {
                if (stopping || !operation.player.isAlive() || current != operation.player || !operation.valid.getAsBoolean()) {
                    operation.truth = CompletableFuture.completedFuture(new TransferOutcome(false, operation.before)); operation.phase = TransferPhase.RESOLVING; return;
                }
                try {
                    var position = operation.mining.position;
                    operation.edit = CubeSavedBootstrap.session(server).orElseThrow().interest().edit(operation.cube, List.of(new NativeCubeRepository.BlockEdit(
                        Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16), net.minecraft.block.Blocks.AIR.getDefaultState())), operation.ticket);
                    operation.phase = TransferPhase.MINING_WRITE;
                } catch (CubeResidency.CapacityException pressure) { /* The durable intent still owns the reserved tool. */ }
            }
            case MINING_WRITE -> {
                if (!operation.edit.committed().isDone()) { return; }
                if (operation.edit.committed().isCompletedExceptionally()) {
                    try { operation.edit.committed().join(); } catch (CompletionException failure) { NeptuneMod.LOGGER.warn("Mining palette write failed; inspecting durable outcome", failure); }
                }
                operation.truth = work(() -> outcome(operation)); operation.phase = TransferPhase.WRITING;
            }
            case WRITING -> {
                if (!operation.truth.isDone()) { return; }
                if (operation.mining != null && operation.truth.isCompletedExceptionally() && operation.miningRetries++ < 3) {
                    try { operation.truth.join(); } catch (CompletionException failure) { NeptuneMod.LOGGER.warn("Mining resource write failed; retaining escrow and retrying its durable decision", failure); }
                    operation.truth = work(() -> outcome(operation)); return;
                }
                operation.phase = TransferPhase.RESOLVING;
            }
            case RESOLVING -> {
                if (!operation.truth.isDone()) { return; }
                var outcome = operation.truth.join();
                if (!resolveTransfer(operation, outcome)) { return; }
                operation.clearing = work(() -> { journal.clear(operation.intent.id()); return null; }); operation.phase = TransferPhase.CLEARING;
            }
            case CLEARING -> {
                if (operation.clearing.isDone()) {
                    operation.clearing.join();
                    if (!stopping && operation.edit != null && !operation.edit.applied().isDone()) { return; }
                    if (operation.ticket != null) { operation.ticket.close(); }
                    transfer = null; settledTransfers++;
                }
            }
        }
    }
    private void startTransferWrite(Transfer operation) {
        if (operation.mining != null) { operation.phase = TransferPhase.MINING_ADMIT; return; }
        operation.truth = work(() -> {
            try { store.write(Map.of(operation.cube, operation.after)); }
            catch (IOException failure) { NeptuneMod.LOGGER.warn("Item transfer write failed; inspecting/recovering its durable component decision", failure); }
            return outcome(operation);
        }); operation.phase = TransferPhase.WRITING;
    }
    private boolean resolveTransfer(Transfer operation, TransferOutcome outcome) throws IOException {
        boolean committed = outcome.committed();
        var marker = metadata(operation.player); boolean same = operation.intent.id().equals(marker.neptune$lastInventoryEdit());
        if (committed && (operation.kind != CubeItemTransferJournal.Kind.PICKUP ? same && marker.neptune$inventoryEditPending() : !same)) { operation.awardEffects = true; }
        boolean give = operation.mining != null ? same && marker.neptune$inventoryEditPending()
            : operation.kind == CubeItemTransferJournal.Kind.DROP ? !committed && same && marker.neptune$inventoryEditPending() : committed && !same;
        if (operation.kind != CubeItemTransferJournal.Kind.PICKUP && committed && !same || operation.kind == CubeItemTransferJournal.Kind.PICKUP && same && marker.neptune$inventoryEditPending()
            || !same && marker.neptune$inventoryEditPending()) { throw new IOException("Item component outcome and native inventory disagree"); }
        if (give && !operation.inventoryApplied) {
            var returning = operation.mining != null && committed ? operation.mining.toolAfter : operation.item;
            if (!returning.isEmpty() && !(operation.mining == null ? CubeInventoryDelivery.give(operation.player, returning)
                : CubeInventoryDelivery.give(operation.player, returning, operation.slot))) {
                if (!operation.liveApplied && saved.containsKey(operation.cube)) { applyTransferComponent(operation, outcome.component()); operation.liveApplied = true; }
                if (!operation.waiting) { operation.player.sendMessage(Text.literal("Free inventory space to recover the pending Neptune item transfer."), true); }
                operation.waiting = true; return false;
            }
            operation.inventoryApplied = true;
        }
        if (same || committed || operation.inventoryApplied) {
            operation.waiting = false;
            marker.neptune$inventoryEdit(operation.intent.id(), false);
            if (operation.settlementSave == null) { operation.settlementSave = saveInventory(operation, false); }
            if (!operation.settlementSave.isDone()) { return false; }
            operation.settlementSave.join();
            operation.player.currentScreenHandler.sendContentUpdates();
        }
        if (!committed && operation.kind == CubeItemTransferJournal.Kind.DROP) { operation.player.currentScreenHandler.syncState(); }
        if (!operation.liveApplied) {
            if (saved.containsKey(operation.cube)) {
                if (committed && operation.kind == CubeItemTransferJournal.Kind.PICKUP && operation.detached != null) { operation.player.sendPickup(operation.detached, operation.item.getCount()); }
                applyTransferComponent(operation, outcome.component());
            }
            operation.liveApplied = true;
        }
        if (operation.awardEffects && !operation.effectsApplied) {
                if (operation.mining != null) {
                    operation.player.incrementStat(net.minecraft.stat.Stats.MINED.getOrCreateStat(operation.mining.block.getBlock()));
                    operation.player.addExhaustion(0.005F);
                    if (operation.item.contains(net.minecraft.component.DataComponentTypes.TOOL)) { operation.player.incrementStat(net.minecraft.stat.Stats.USED.getOrCreateStat(operation.item.getItem())); }
                    if (operation.mining.damage > 0) {
                        var effects = operation.item.copy();
                        ((dev.neptune.mixin.CubeMiningDamageAccess) (Object) effects).neptune$miningWearEffects(
                            (int) Math.min(Integer.MAX_VALUE, (long) effects.getDamage() + operation.mining.damage), operation.player,
                            broken -> operation.player.sendEquipmentBreakStatus(broken, net.minecraft.entity.EquipmentSlot.MAINHAND));
                    }
                } else if (operation.kind == CubeItemTransferJournal.Kind.DROP) {
                    operation.player.increaseStat(net.minecraft.stat.Stats.DROPPED.getOrCreateStat(operation.item.getItem()), operation.effectQuantity);
                    operation.player.incrementStat(net.minecraft.stat.Stats.DROP);
                } else {
                    operation.player.increaseStat(net.minecraft.stat.Stats.PICKED_UP.getOrCreateStat(operation.item.getItem()), operation.effectQuantity);
                    if (operation.detached != null) { operation.player.triggerItemPickedUpByEntityCriteria(operation.detached); }
                }
            operation.effectsApplied = true;
        }
        operation.waiting = false; return true;
    }
    private void applyTransferComponent(Transfer operation, byte[] payload) throws IOException {
        remember(operation.cube, payload);
        if (operation.mining != null) {
            for (var created : NativeCubeItems.restore(world, operation.cube, payload, limits)) {
                if (items.containsKey(created.getUuid())) { continue; }
                adopt(created); if (!stopping && !world.spawnEntity(created)) { throw new IOException("Cannot publish committed mining loot"); }
            }
            return;
        }
        var entity = NativeCubeItems.restore(world, operation.cube, payload, limits).stream().filter(item -> item.getUuid().equals(operation.entity)).findFirst();
        var previous = items.get(operation.entity);
        if (entity.isEmpty()) { if (previous != null && !previous.entity.isRemoved()) { previous.entity.discard(); } return; }
        if (previous != null) { previous.entity.setStack(entity.orElseThrow().getStack()); return; }
        var created = entity.orElseThrow(); adopt(created);
        if (!stopping && !world.spawnEntity(created)) { throw new IOException("Cannot publish committed dropped item"); }
    }
    private static CubePlayerEditMetadata metadata(ServerPlayerEntity player) { return (CubePlayerEditMetadata) player; }
    private CompletableFuture<Void> saveInventory(Transfer operation, boolean pending) throws IOException {
        long started = System.nanoTime();
        try { return CubeInventoryPersistence.saveAndVerify(operation.player, operation.intent.id(), pending, playerNbtBytes); }
        finally { long elapsed = System.nanoTime() - started; inventorySaves++; inventorySaveNanos += elapsed; maximumInventorySaveNanos = Math.max(maximumInventorySaveNanos, elapsed); }
    }
    public void admit(ServerPlayerEntity player) throws IOException {
        owner(); if (transfer == null) { return; }
        if (transfer.intent == null || !transfer.intent.player().equals(player.getUuid())) { throw new IOException("Item transfer belongs to another actor"); }
        transfer.player = player;
        try {
            var outcome = transfer.truth.get(30, TimeUnit.SECONDS);
            if (!resolveTransfer(transfer, outcome)) {
                if (transfer.settlementSave == null) { return; }
                CubeInventoryPersistence.await(server, transfer.settlementSave);
                if (!resolveTransfer(transfer, outcome)) { return; }
            }
            var id = transfer.intent.id(); work(() -> { journal.clear(id); return null; }).get(30, TimeUnit.SECONDS);
            if (transfer.ticket != null) { transfer.ticket.close(); } transfer = null; settledTransfers++;
        } catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IOException("Item transfer recovery interrupted", failure); }
        catch (ExecutionException | TimeoutException failure) { throw new IOException("Item transfer recovery did not settle", failure); }
    }
    private void adopt(ItemEntity entity) {
        owner();
        var prior = items.get(entity.getUuid());
        if (prior != null) {
            if (prior.entity != entity) { throw new IllegalStateException("Duplicate live cube item UUID"); }
            return;
        }
        if (items.size() >= limits.maximumEntities()) { throw new IllegalStateException("Cube item residency budget exceeded; refusing unowned item loss"); }
        var cube = cube(entity);
        if (!saved.containsKey(cube) && !loading.containsKey(cube)) {
            if (saved.size() + loading.size() >= limits.maximumCubes()) { throw new IllegalStateException("Cube item load budget exhausted before native spawn"); }
            loading.put(cube, work(() -> store.read(cube)));
        }
        ((CubeItemOwnership) entity).neptune$cubeItem(true); items.put(entity.getUuid(), new Owned(entity));
    }
    private static CubeItemRuntime runtime(Entity entity) {
        return entity.getEntityWorld() instanceof ServerWorld world ? worlds.get(world.getServer()) : null;
    }
    private static Owned owned(Entity entity) {
        if (!(entity instanceof CubeItemOwnership marker) || !marker.neptune$cubeItem()) { return null; }
        var runtime = runtime(entity);
        if (runtime == null || entity.getEntityWorld() != runtime.world) { return null; }
        runtime.owner(); return runtime.items.get(entity.getUuid());
    }
    public static void willSpawn(Entity entity) {
        if (!(entity instanceof ItemEntity item)) { return; }
        var runtime = runtime(entity);
        if (runtime != null && entity.getEntityWorld() == runtime.world) { runtime.adopt(item); }
    }
    public static boolean ticking(Entity entity) {
        if (!(entity instanceof CubeItemOwnership marker) || !marker.neptune$cubeItem()) { return true; }
        var runtime = runtime(entity); return runtime != null && runtime.ownTick;
    }
    public static boolean track(Entity entity, boolean starting, boolean ticking) {
        var state = owned(entity); if (state == null) { return true; }
        var runtime = runtime(entity);
        if (ticking) { return false; }
        if (starting) {
            if (state.tracked || state.removing || !runtime.simulates(state.entity)) { return false; }
            state.tracked = true; return true;
        }
        if (!state.tracked || !state.removing && runtime.simulates(state.entity)) { return false; }
        state.tracked = false; return true;
    }
    public static boolean retain(Entity entity) { return owned(entity) != null; }
    public static void removing(Entity entity) {
        var state = owned(entity);
        if (state == null) { return; }
        var runtime = runtime(entity); state.removing = true;
        if (state.tracked) { runtime.access().neptune$stopTracking(entity); }
    }
    public static boolean movementReady(Entity entity, Vec3d movement) {
        var runtime = runtime(entity); var state = owned(entity);
        if (state == null) { return true; }
        var box = entity.getBoundingBox().stretch(movement).expand(0.01);
        var positions = CubeReadinessWindow.required(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, 0, 0, 0, 0, 64);
        return positions.isPresent() && positions.orElseThrow().stream().allMatch(runtime.saved::containsKey);
    }
    private CubeEntityManagerAccess access() { return (CubeEntityManagerAccess) ((CubeWorldEntityManagerAccess) world).neptune$entityManager(); }
    private boolean simulates(ItemEntity entity) {
        var cube = cube(entity); var authority = CubeWorldAuthority.of(world);
        return !stopping && !failed && !entity.isRemoved() && desired.contains(cube) && saved.containsKey(cube)
            && authority != null && authority.contains(entity.getBlockPos()) && authority.ready(entity.getBoundingBox(), Vec3d.ZERO, 0);
    }
    private void tick() {
        owner(); if (closed || failed) { return; }
        try {
            ticks++; completeWrite();
            if (transfer != null) { transferTick(false); if (transfer != null) { return; } }
            items.values().removeIf(value -> value.entity.isRemoved());
            var scene = CubeSavedBootstrap.session(server).orElse(null);
            desired = scene == null || scene.phase() != CubeActorTransition.Phase.LIVE ? Set.of() : scene.interest().physicsSimulationPositions();
            if (desired.size() > limits.maximumCubes() / 2) { throw new IOException("Simulation exceeds saved cube item residency"); }
            for (var cube : desired) {
                if (saved.containsKey(cube) || loading.containsKey(cube) || saved.size() + loading.size() >= limits.maximumCubes()) { continue; }
                loading.put(cube, work(() -> store.read(cube)));
            }
            completeLoads();
            boolean worldTicked = lastWorldTime != world.getTime(); lastWorldTime = world.getTime();
            for (var state : List.copyOf(items.values())) {
                if (state.entity.isRemoved()) { continue; }
                if (simulates(state.entity)) {
                    if (!state.tracked) { access().neptune$startTracking(state.entity); }
                    if (!worldTicked || server.getTickManager().shouldSkipTick(state.entity)) { continue; }
                    ownTick = true;
                    try { world.tickEntity(state.entity); }
                    finally { ownTick = false; }
                } else if (state.tracked) { access().neptune$stopTracking(state.entity); }
            }
            if (writing == null && (ticks % limits.saveTicks() == 0 || saved.keySet().stream().anyMatch(cube -> !desired.contains(cube)))) { checkpoint(); }
        } catch (IOException | RuntimeException failure) {
            failed = true; NeptuneMod.LOGGER.error("Independent item components failed; keeping their owner/data for recovery", failure);
            for (var player : server.getPlayerManager().getPlayerList()) { player.networkHandler.disconnect(Text.literal("Neptune could not persist item components safely. See the game log; component data is retained.")); }
        }
    }
    private void completeLoads() throws IOException {
        for (var entry : List.copyOf(loading.entrySet())) {
            if (!entry.getValue().isDone()) { continue; }
            var payload = entry.getValue().join(); loading.remove(entry.getKey());
            boolean liveSpawn = items.values().stream().anyMatch(value -> !value.entity.isRemoved() && cube(value.entity).equals(entry.getKey()));
            if (!desired.contains(entry.getKey()) && !liveSpawn) { continue; }
            var entities = payload.isEmpty() ? List.<ItemEntity>of() : NativeCubeItems.restore(world, entry.getKey(), payload.orElseThrow(), limits);
            byte[] initial = payload.isPresent() ? payload.orElseThrow() : NativeCubeItems.capture(entry.getKey(), List.of(), limits);
            remember(entry.getKey(), initial); loads++;
            for (var entity : entities) {
                adopt(entity);
                if (!stopping && !world.spawnEntity(entity)) { throw new IOException("Cannot publish saved cube item " + entity.getUuid()); }
            }
        }
    }
    private Map<CubePosition, byte[]> snapshot() throws IOException {
        var grouped = new LinkedHashMap<CubePosition, List<ItemEntity>>();
        for (var cube : saved.keySet()) { grouped.put(cube, new ArrayList<>()); }
        for (var state : items.values()) {
            if (state.entity.isRemoved()) { continue; }
            var cube = cube(state.entity); var values = grouped.get(cube);
            if (values == null) { throw new IOException("Live item escaped its independently loaded component cube"); }
            values.add(state.entity);
        }
        var changes = new LinkedHashMap<CubePosition, byte[]>();
        for (var entry : grouped.entrySet()) {
            byte[] value = NativeCubeItems.capture(entry.getKey(), entry.getValue(), limits);
            if (transfer != null && transfer.intent != null && transfer.cube.equals(entry.getKey())
                && transfer.intent.id().equals(receipts.get(entry.getKey()))) { value = NativeCubeItems.withReceipt(value, transfer.intent.id(), limits); }
            if (!Arrays.equals(saved.get(entry.getKey()), value)) { changes.put(entry.getKey(), value); }
        }
        return changes;
    }
    public void checkpoint() throws IOException {
        owner(); if (writing != null || transfer != null) { return; }
        var changes = snapshot();
        if (changes.isEmpty()) { retire(); return; }
        written = changes; writing = work(() -> { store.write(changes); return null; });
    }
    private void completeWrite() throws IOException {
        if (writing == null || !writing.isDone()) { return; }
        writing.join(); for (var entry : written.entrySet()) { remember(entry.getKey(), entry.getValue()); } written = null; writing = null; commits++; retire();
    }
    private void retire() throws IOException {
        if (writing != null || transfer != null) { return; }
        if (!snapshot().isEmpty()) { return; }
        for (var state : List.copyOf(items.values())) {
            if (state.entity.isRemoved()) { items.remove(state.entity.getUuid()); continue; }
            var cube = cube(state.entity);
            if (!desired.contains(cube)) {
                state.removing = true; if (state.tracked) { access().neptune$stopTracking(state.entity); }
                state.entity.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK); items.remove(state.entity.getUuid());
            }
        }
        saved.keySet().removeIf(cube -> !desired.contains(cube));
        receipts.keySet().retainAll(saved.keySet());
    }
    private void remember(CubePosition cube, byte[] value) throws IOException {
        saved.put(cube, value); var receipt = NativeCubeItems.receipt(value, limits);
        if (receipt.isPresent()) { receipts.put(cube, receipt.orElseThrow()); } else { receipts.remove(cube); }
    }
    public boolean ready(CubePosition cube) { owner(); return !failed && !closed && saved.containsKey(cube); }
    public Metrics metrics() { owner(); return new Metrics(saved.size(), items.size(), loading.size(), writing != null, loads, commits); }
    private static CubePosition cube(Entity entity) { return CubePosition.fromBlock(entity.getBlockX(), entity.getBlockY(), entity.getBlockZ()); }
    private <T> CompletableFuture<T> work(Callable<T> action) {
        return CompletableFuture.supplyAsync(() -> { try { return action.call(); } catch (Exception failure) { throw new CompletionException(failure); } }, io);
    }
    private void owner() { if (!server.isOnThread()) { throw new IllegalStateException("Cube item lifecycle belongs to its server owner"); } }
    @Override public void close() throws IOException {
        owner(); if (closed) { return; } stopping = true;
        try {
            if (writing != null) { writing.get(30, TimeUnit.SECONDS); completeWrite(); }
            if (transfer != null && transfer.player != null) {
                for (int step = 0; step < 12 && transfer != null; step++) {
                    if (writing != null) { writing.get(30, TimeUnit.SECONDS); completeWrite(); }
                    var operation = transfer;
                    if (operation.preparing != null) { operation.preparing.get(30, TimeUnit.SECONDS); }
                    if (operation.reservationSave != null) {
                        try { CubeInventoryPersistence.await(server, operation.reservationSave); }
                        catch (IOException failure) { if (!operation.reservationSave.isDone()) { throw failure; } }
                    }
                    if (operation.settlementSave != null) { CubeInventoryPersistence.await(server, operation.settlementSave); }
                    if (operation.edit != null) { try { operation.edit.committed().get(30, TimeUnit.SECONDS); } catch (ExecutionException failure) { if (!operation.edit.committed().isDone()) { throw failure; } } }
                    if (operation.truth != null) {
                        try { operation.truth.get(30, TimeUnit.SECONDS); }
                        catch (ExecutionException failure) { if (operation.mining == null || operation.miningRetries >= 3) { throw failure; } }
                    }
                    if (operation.clearing != null) { operation.clearing.get(30, TimeUnit.SECONDS); }
                    transferTick(true);
                    if (transfer != null && transfer.waiting) { break; }
                }
                if (transfer != null && !transfer.waiting) { throw new IOException("Item transfer did not settle on shutdown; journal retained"); }
                if (transfer != null) { CubeInventoryPersistence.await(server, saveInventory(transfer, metadata(transfer.player).neptune$inventoryEditPending())); }
            }
            for (var loadingCube : List.copyOf(loading.values())) { loadingCube.get(30, TimeUnit.SECONDS); }
            completeLoads();
            var changes = snapshot();
            if (!changes.isEmpty()) { work(() -> { store.write(changes); return null; }).get(30, TimeUnit.SECONDS); commits++; }
            io.shutdown();
            if (!io.awaitTermination(30, TimeUnit.SECONDS)) { throw new IOException("Item component IO is still owned"); }
            for (var state : items.values()) {
                state.removing = true; if (state.tracked) { access().neptune$stopTracking(state.entity); }
                if (!state.entity.isRemoved()) { state.entity.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK); }
            }
            if (transfer != null && transfer.ticket != null) { transfer.ticket.close(); }
            journal.close(); store.close(); closed = true;
            NeptuneMod.LOGGER.info("CUBE ITEM OWNER DRAIN: cubes={} items={} loads={} checkpoints={} settledTransfers={} owed={} inventorySaveRequests={} inventorySaveRequestNanos={} maximumInventorySaveRequestNanos={}",
                saved.size(), items.size(), loads, commits, settledTransfers, transfer != null, inventorySaves, inventorySaveNanos, maximumInventorySaveNanos);
        } catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IOException("Item component close interrupted", failure); }
        catch (ExecutionException | TimeoutException | CompletionException failure) { throw new IOException("Item component close did not settle; data retained", failure); }
    }
}
