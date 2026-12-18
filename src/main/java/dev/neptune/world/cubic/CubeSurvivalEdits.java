package dev.neptune.world.cubic;

import com.mojang.serialization.Codec;
import dev.neptune.NeptuneMod;
import dev.neptune.config.CubePlayerEditSettings;
import dev.neptune.cubic.*;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.*;
import net.minecraft.registry.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameMode;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** World-owned reservation, native inventory receipt and durable block-outcome reconciliation. */
public final class CubeSurvivalEdits implements AutoCloseable {
    private static final Map<MinecraftServer, CubeSurvivalEdits> worlds = new ConcurrentHashMap<>();
    private final MinecraftServer server;
    private final NativeCubeRepository repository;
    private final CubePlayerEditSettings limits;
    private final CubeResourceRules resourceRules;
    private final PlayerEditJournal journal;
    private final ThreadPoolExecutor io;
    private final CompletableFuture<Boolean> startup;
    private Pending pending;
    private boolean closed;
    private long completed, refunds;
    private long nativeSaves, maximumNativeSaveNanos, totalNativeSaveNanos;

    private enum Phase { PREPARING, RESERVING, ADMITTING, WRITING, RESOLVING, CLEARING }
    private final class Pending {
        final PlayerEditJournal.Entry entry;
        final NativeCubeRepository.MutationTicket ticket;
        final BlockPos position;
        final BlockState before, after;
        final ItemStack item;
        long deadline = System.nanoTime() + limits.timeoutNanos();
        ServerPlayerEntity player;
        BooleanSupplier valid;
        Phase phase;
        CompletableFuture<Void> preparing, clearing, reservationSave, settlementSave;
        CompletableFuture<Boolean> truth;
        ServerCubeInterest.Edit edit;
        boolean refundApplied, waitingForSpace;
        Throwable failure;
        Pending(PlayerEditJournal.Entry entry, ServerPlayerEntity player, BooleanSupplier valid) throws IOException {
            this.entry = entry; this.player = player; this.valid = valid;
            position = new BlockPos(entry.x(), entry.y(), entry.z());
            before = decode(BlockState.CODEC, entry.before(), NbtOps.INSTANCE); after = decode(BlockState.CODEC, entry.after(), NbtOps.INSTANCE);
            item = decode(ItemStack.CODEC, entry.item(), RegistryOps.of(NbtOps.INSTANCE, server.getRegistryManager()));
            if (item.isEmpty() || item.getCount() != 1 || !before.isAir() || after.isAir() || after.hasBlockEntity()
                || !after.getFluidState().isEmpty() || !resourceRules.block(after, true)
                || !(item.getItem() instanceof net.minecraft.item.BlockItem block) || block.getBlock() != after.getBlock()) {
                throw new IOException("Unsupported placement item/block states in inventory journal v1");
            }
            ticket = repository.reserveMutation(entry.id(), position, before, after);
        }
    }
    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var world = worlds.get(server);
            if (world != null) { world.tick(); }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var world = worlds.get(server);
            if (world != null) {
                try { world.close(); worlds.remove(server); }
                catch (IOException failure) { throw new IllegalStateException("Inventory edit ownership did not close safely", failure); }
            }
        });
        ServerPlayerEvents.COPY_FROM.register((oldPlayer, newPlayer, alive) -> {
            var old = metadata(oldPlayer); metadata(newPlayer).neptune$inventoryEdit(old.neptune$lastInventoryEdit(), old.neptune$inventoryEditPending());
        });
    }
    public static void open(MinecraftServer server, NativeCubeRepository repository, CubeBootstrapSelection selection) throws IOException {
        if (selection.playerEdits() == null) { return; }
        if (worlds.containsKey(server)) { throw new IllegalStateException("Inventory edit world already open"); }
        worlds.put(server, new CubeSurvivalEdits(server, repository, selection.playerEdits(), selection.format() == 6 || selection.format() == 7));
        CubeInventoryPersistence.open(server, selection.playerEdits());
    }
    public static Optional<CubeSurvivalEdits> of(MinecraftServer server) { return Optional.ofNullable(worlds.get(server)); }
    long maximumPlayerNbtBytes() { return limits.playerNbtBytes(); }
    public static boolean ready(MinecraftServer server) {
        var world = worlds.get(server);
        if (world == null) { return true; }
        if (!world.startup.isDone()) { return false; }
        world.startup.join(); return true;
    }
    private CubeSurvivalEdits(MinecraftServer server, NativeCubeRepository repository, CubePlayerEditSettings limits, boolean inheritedDefaults) throws IOException {
        this.server = server; this.repository = repository; this.limits = limits; resourceRules = new CubeResourceRules(inheritedDefaults);
        journal = new PlayerEditJournal(CubeBootstrapSelection.playerEditsDirectory(server.getSavePath(net.minecraft.util.WorldSavePath.ROOT)), repository.definition(), limits);
        io = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2),
            job -> { var thread = new Thread(job, "neptune-inventory-edit-io"); thread.setDaemon(true); return thread; }, new ThreadPoolExecutor.AbortPolicy());
        try {
            var saved = journal.pending();
            if (saved.isPresent()) { pending = new Pending(saved.orElseThrow(), null, null); pending.phase = Phase.RESOLVING; pending.truth = outcome(pending); startup = pending.truth; }
            else { startup = CompletableFuture.completedFuture(false); }
            startup.whenComplete((value, failure) -> server.execute(() -> CubeSavedBootstrap.resumeSource(server)));
        } catch (IOException | RuntimeException failure) { io.shutdown(); journal.close(); throw failure; }
    }
    /** Called before the real saved actor is released; no inventory prediction or synthetic saved NBT. */
    public void admit(ServerPlayerEntity player) throws IOException {
        owner(); ready(server);
        if (pending == null) {
            if (metadata(player).neptune$inventoryEditPending() && !CubeItemRuntime.of(server).map(items -> items.ownsPending(player)).orElse(false)) { throw new IOException("Native player has an unsettled edit but its journal is missing"); }
            return;
        }
        if (!pending.entry.player().equals(player.getUuid())) { throw new IOException("Pending inventory edit belongs to another player"); }
        pending.player = player;
        pending.deadline = System.nanoTime() + limits.timeoutNanos();
        if (!reconcile(pending, pending.truth.join())) {
            if (pending.settlementSave == null) { return; }
            CubeInventoryPersistence.await(server, pending.settlementSave);
            if (!reconcile(pending, pending.truth.join())) { return; }
        }
        pending.clearing = clear(pending); waitIo(pending.clearing); finish(pending);
    }
    public boolean busy() { owner(); return pending != null; }
    public boolean supportsPlacement(net.minecraft.block.BlockState state) { owner(); return resourceRules.block(state, true); }
    public boolean requiresNeighborReadiness() { return resourceRules.requiresNeighborReadiness(); }
    public long completed() { owner(); return completed; }
    public long refunds() { owner(); return refunds; }
    public boolean waitingForSpace() { owner(); return pending != null && pending.waitingForSpace; }
    String captureIntentItem(ItemStack stack) throws IOException {
        owner(); return stack.isEmpty() ? "" : encode(ItemStack.CODEC, stack.copyWithCount(1), RegistryOps.of(NbtOps.INSTANCE, server.getRegistryManager()));
    }
    boolean matchesIntentItem(String captured, ItemStack current) throws IOException {
        owner();
        if (captured.isEmpty()) { return current.isEmpty(); }
        return !current.isEmpty() && ItemStack.areItemsAndComponentsEqual(current, decode(ItemStack.CODEC, captured, RegistryOps.of(NbtOps.INSTANCE, server.getRegistryManager())));
    }
    long intentTimeoutNanos() { return limits.timeoutNanos(); }
    public void begin(ServerPlayerEntity player, int slot, BlockPos position, BlockState before, BlockState after, BooleanSupplier valid) throws IOException {
        owner();
        if (closed || pending != null || CubeItemRuntime.of(server).map(CubeItemRuntime::transferBusy).orElse(false)
            || !CubeSavedBootstrap.session(server).orElseThrow().interest().editReady()) { throw new CubeResidency.CapacityException("Inventory edit is busy or terrain is still streaming"); }
        if (player.interactionManager.getGameMode() != GameMode.SURVIVAL || metadata(player).neptune$inventoryEditPending()) { throw new IllegalStateException("Survival inventory is not ready"); }
        var item = player.getInventory().getStack(slot).copyWithCount(1);
        if (item.isEmpty()) { throw new IllegalArgumentException("No item to reserve"); }
        var ops = RegistryOps.of(NbtOps.INSTANCE, server.getRegistryManager());
        var entry = new PlayerEditJournal.Entry(1, UUID.randomUUID(), player.getUuid(), position.getX(), position.getY(), position.getZ(), slot,
            encode(ItemStack.CODEC, item, ops), encode(BlockState.CODEC, before, NbtOps.INSTANCE), encode(BlockState.CODEC, after, NbtOps.INSTANCE));
        pending = new Pending(entry, player, valid); pending.phase = Phase.PREPARING;
        var operation = pending; operation.preparing = work(() -> { journal.prepare(entry); return null; });
    }
    private void tick() {
        if (closed || pending == null || pending.player == null) { return; }
        try { advance(pending, false); }
        catch (IOException | RuntimeException failure) {
            NeptuneMod.LOGGER.error("Survival edit remains owned for recovery", failure);
            pending.player.networkHandler.disconnect(Text.literal("Neptune could not settle this inventory edit safely. Its recovery record is retained."));
        }
    }
    private void advance(Pending operation, boolean stopping) throws IOException {
        var current = server.getPlayerManager().getPlayer(operation.entry.player());
        if (current != null && current != operation.player) { operation.player = current; }
        switch (operation.phase) {
            case PREPARING -> {
                if (!operation.preparing.isDone()) { checkDeadline(operation); return; }
                try { operation.preparing.join(); }
                catch (CompletionException failed) { noteFailure(operation, failed); operation.truth = CompletableFuture.completedFuture(false); operation.phase = Phase.RESOLVING; return; }
                var stack = operation.player.getInventory().getStack(operation.entry.slot());
                if (stopping || current != operation.player || !operation.player.isAlive() || !operation.valid.getAsBoolean()
                    || stack.isEmpty() || !ItemStack.areItemsAndComponentsEqual(stack, operation.item)) {
                    operation.truth = CompletableFuture.completedFuture(false); operation.phase = Phase.RESOLVING; return;
                }
                stack.decrement(1); metadata(operation.player).neptune$inventoryEdit(operation.entry.id(), true);
                operation.player.getInventory().markDirty(); operation.player.currentScreenHandler.sendContentUpdates();
                try { operation.reservationSave = save(operation, true); operation.phase = Phase.RESERVING; }
                catch (IOException failure) { noteFailure(operation, failure); operation.truth = CompletableFuture.completedFuture(false); operation.phase = Phase.RESOLVING; }
            }
            case RESERVING -> {
                if (!operation.reservationSave.isDone()) { checkDeadline(operation); return; }
                try { operation.reservationSave.join(); operation.phase = Phase.ADMITTING; }
                catch (CompletionException failure) { noteFailure(operation, failure); operation.truth = CompletableFuture.completedFuture(false); operation.phase = Phase.RESOLVING; }
            }
            case ADMITTING -> {
                if (stopping || current != operation.player || !operation.player.isAlive() || !operation.valid.getAsBoolean()) {
                    operation.truth = CompletableFuture.completedFuture(false); operation.phase = Phase.RESOLVING; return;
                }
                try {
                    operation.edit = CubeSavedBootstrap.session(server).orElseThrow().interest().edit(operation.entry.cube(), List.of(
                        new NativeCubeRepository.BlockEdit(Math.floorMod(operation.position.getX(), 16), Math.floorMod(operation.position.getY(), 16),
                            Math.floorMod(operation.position.getZ(), 16), operation.after)), operation.ticket);
                    operation.phase = Phase.WRITING;
                } catch (CubeResidency.CapacityException pressure) { checkDeadline(operation); }
            }
            case WRITING -> {
                if (!operation.edit.committed().isDone()) { checkDeadline(operation); return; }
                if (operation.edit.committed().isCompletedExceptionally()) {
                    try { operation.edit.committed().join(); } catch (CompletionException failure) { noteFailure(operation, failure); }
                }
                operation.truth = outcome(operation); operation.phase = Phase.RESOLVING;
            }
            case RESOLVING -> {
                if (!operation.truth.isDone()) { checkDeadline(operation); return; }
                boolean committed = operation.truth.join();
                if (!reconcile(operation, committed)) { return; }
                if (committed && operation.edit != null && operation.edit.committed().isCompletedExceptionally()) {
                    operation.player.networkHandler.disconnect(Text.literal("A durable edit committed but live publication failed; reopen to recover."));
                }
                operation.clearing = clear(operation); operation.phase = Phase.CLEARING;
            }
            case CLEARING -> {
                if (!operation.clearing.isDone()) { checkDeadline(operation); return; }
                operation.clearing.join();
                if (!stopping && operation.edit != null && !operation.edit.applied().isDone()) { checkDeadline(operation); return; }
                finish(operation);
            }
        }
    }
    private boolean reconcile(Pending operation, boolean committed) throws IOException {
        var data = metadata(operation.player);
        boolean same = operation.entry.id().equals(data.neptune$lastInventoryEdit());
        if (!same) {
            if (committed || data.neptune$inventoryEditPending()) { throw new IOException("Block outcome and native inventory receipt disagree; refusing a guess"); }
            return true;
        }
        if (data.neptune$inventoryEditPending()) {
            if (!committed && !operation.refundApplied) {
                if (!refund(operation.player, operation.entry.slot(), operation.item)) {
                    if (!operation.waitingForSpace) { operation.player.sendMessage(Text.literal("Free one inventory slot to recover the uncommitted Neptune item."), true); }
                    operation.waitingForSpace = true; return false;
                }
                operation.refundApplied = true; refunds++;
            }
            data.neptune$inventoryEdit(operation.entry.id(), false);
        }
        operation.waitingForSpace = false;
        if (operation.settlementSave == null) { operation.settlementSave = save(operation, false); }
        if (!operation.settlementSave.isDone()) { return false; }
        operation.settlementSave.join();
        operation.waitingForSpace = false;
        operation.player.currentScreenHandler.sendContentUpdates();
        return true;
    }
    private CompletableFuture<Void> clear(Pending operation) {
        return work(() -> {
            var actual = journal.reload();
            if (actual.isPresent()) { journal.clear(operation.entry.id()); }
            return null;
        });
    }
    private CompletableFuture<Boolean> outcome(Pending operation) {
        return work(() -> {
            var saved = repository.savedForSky(operation.entry.cube()).orElseThrow(() -> new IOException("Pending edit's durable cube is missing"));
            var state = saved.blockState(Math.floorMod(operation.position.getX(), 16), Math.floorMod(operation.position.getY(), 16), Math.floorMod(operation.position.getZ(), 16));
            if (state.equals(operation.after)) { return true; }
            if (state.equals(operation.before)) { return false; }
            throw new IOException("Pending edit has neither its recorded old nor new durable state");
        });
    }
    private void finish(Pending operation) {
        if (operation.failure != null && operation.player != null) {
            operation.player.sendMessage(Text.literal(operation.refundApplied ? "Neptune could not commit this edit; the item has been recovered."
                : "Neptune settled an edit error; see the game log for its durable outcome."), true);
        }
        operation.ticket.close(); pending = null; completed++;
    }
    private void noteFailure(Pending operation, Throwable failure) {
        operation.failure = failure;
        NeptuneMod.LOGGER.warn("Inventory edit {} encountered an error; inspecting its durable block outcome", operation.entry.id(), failure);
    }
    private CompletableFuture<Void> save(Pending operation, boolean reserved) throws IOException {
        long started = System.nanoTime();
        try { return CubeInventoryPersistence.saveAndVerify(operation.player, operation.entry.id(), reserved, limits.playerNbtBytes()); }
        finally { long elapsed = System.nanoTime() - started; nativeSaves++; totalNativeSaveNanos += elapsed; maximumNativeSaveNanos = Math.max(maximumNativeSaveNanos, elapsed); }
    }
    private static boolean refund(ServerPlayerEntity player, int preferred, ItemStack item) {
        for (int attempt = -1; attempt < 36; attempt++) {
            int slot = attempt == -1 ? preferred : attempt;
            var stack = player.getInventory().getStack(slot);
            if (stack.isEmpty()) { player.getInventory().setStack(slot, item.copy()); player.getInventory().markDirty(); return true; }
            if (ItemStack.areItemsAndComponentsEqual(stack, item) && stack.getCount() < Math.min(stack.getMaxCount(), player.getInventory().getMaxCountPerStack())) {
                stack.increment(1); player.getInventory().markDirty(); return true;
            }
        }
        return false;
    }
    private void checkDeadline(Pending operation) throws IOException {
        if (System.nanoTime() >= operation.deadline) { throw new IOException("Survival edit timed out at " + operation.phase + "; its journal/work remain owned"); }
    }
    private <T> CompletableFuture<T> work(Callable<T> action) {
        return CompletableFuture.supplyAsync(() -> { try { return action.call(); } catch (Exception failure) { throw new CompletionException(failure); } }, io);
    }
    private <T> T waitIo(CompletableFuture<T> future) throws IOException {
        try { return future.get(limits.timeoutNanos(), TimeUnit.NANOSECONDS); }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IOException("Inventory IO drain interrupted", failure); }
        catch (ExecutionException | TimeoutException failure) { throw new IOException("Inventory IO did not settle", failure); }
    }
    private static CubePlayerEditMetadata metadata(ServerPlayerEntity player) { return (CubePlayerEditMetadata) player; }
    private void owner() { if (!server.isOnThread()) { throw new IllegalStateException("Inventory edit lifecycle belongs to the server"); } }
    private <T> String encode(Codec<T> codec, T value, com.mojang.serialization.DynamicOps<NbtElement> ops) throws IOException {
        try {
            var nbt = codec.encodeStart(ops, value).getOrThrow(); var wrapper = new NbtCompound(); wrapper.put("value", nbt);
            var bytes = new dev.neptune.storage.BoundedByteOutput(limits.recordBytes() / 2);
            try (var out = new DataOutputStream(bytes)) { NbtIo.writeCompound(wrapper, out); }
            return Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch (RuntimeException failure) { throw new IOException("Cannot encode the bounded inventory edit value", failure); }
    }
    private <T> T decode(Codec<T> codec, String encoded, com.mojang.serialization.DynamicOps<NbtElement> ops) throws IOException {
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length > limits.recordBytes()) { throw new IOException("Oversized inventory edit value"); }
            try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
                var nbt = NbtIo.readCompound(in, NbtSizeTracker.of(limits.recordBytes()));
                if (in.read() != -1 || nbt.get("value") == null) { throw new IOException("Invalid inventory edit value"); }
                return codec.parse(ops, nbt.get("value")).getOrThrow();
            }
        } catch (RuntimeException failure) { throw new IOException("Invalid inventory edit codec data", failure); }
    }
    @Override public void close() throws IOException {
        owner(); if (closed) { return; }
        if (pending != null && pending.player != null) {
            for (int step = 0; step < 8 && pending != null; step++) {
                var operation = pending;
                if (operation.phase == Phase.PREPARING) { try { waitIo(operation.preparing); } catch (IOException failure) { if (!operation.preparing.isDone()) { throw failure; } } }
                if (operation.reservationSave != null) { try { CubeInventoryPersistence.await(server, operation.reservationSave); } catch (IOException failure) { if (!operation.reservationSave.isDone()) { throw failure; } } }
                if (operation.settlementSave != null) { CubeInventoryPersistence.await(server, operation.settlementSave); }
                if (operation.phase == Phase.WRITING) { try { waitIo(operation.edit.committed()); } catch (IOException failure) { if (!operation.edit.committed().isDone()) { throw failure; } } }
                if (operation.truth != null) { waitIo(operation.truth); }
                if (operation.clearing != null) { waitIo(operation.clearing); }
                advance(operation, true);
            }
            if (pending != null && !pending.waitingForSpace) { throw new IOException("Player inventory could not be reconciled before shutdown; recovery record retained"); }
            if (pending != null) { CubeInventoryPersistence.await(server, save(pending, true)); }
        }
        io.shutdown();
        try { if (!io.awaitTermination(limits.timeoutNanos(), TimeUnit.NANOSECONDS)) { throw new IOException("Inventory IO is still owned; journal cannot close"); } }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IOException("Inventory IO close interrupted", failure); }
        if (pending != null) { pending.ticket.close(); }
        journal.close(); closed = true;
        NeptuneMod.LOGGER.info("SURVIVAL EDIT OWNER DRAIN: settled={} refunds={} owedRecord={} nativeSaveRequests={} nativeSaveRequestNanos={} maximumNativeSaveRequestNanos={}",
            completed, refunds, pending != null, nativeSaves, totalNativeSaveNanos, maximumNativeSaveNanos);
    }
}
