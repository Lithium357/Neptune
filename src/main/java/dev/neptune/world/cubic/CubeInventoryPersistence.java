package dev.neptune.world.cubic;

import dev.neptune.mixin.CubePlayerSaveAccess;
import dev.neptune.NeptuneMod;
import dev.neptune.config.CubePlayerEditSettings;
import dev.neptune.storage.AtomicGzipSave;
import dev.neptune.storage.BoundedByteOutput;
import dev.neptune.storage.OwnerSaveQueue;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.storage.NbtWriteView;
import net.minecraft.util.ErrorReporter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.datafixer.DataFixTypes;
import net.minecraft.server.PlayerConfigEntry;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

import java.io.IOException;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

public final class CubeInventoryPersistence {
    private static final Map<MinecraftServer, Owner> worlds = new ConcurrentHashMap<>();
    private static final class Owner {
        final CubePlayerEditSettings limits;
        final OwnerSaveQueue<UUID> saves;
        CaptureRequest receipt;
        Owner(CubePlayerEditSettings limits) {
            this.limits = limits; saves = new OwnerSaveQueue<>(32, Math.toIntExact(limits.playerNbtBytes()), "neptune-native-player-io");
        }
    }
    private static final class CaptureRequest {
        final ServerPlayerEntity player;
        final UUID id, receipt;
        final boolean pending;
        CompletableFuture<Void> saved;
        CaptureRequest(ServerPlayerEntity player, UUID id, boolean pending) {
            this.player = player; this.id = id; this.pending = pending; receipt = UUID.randomUUID();
        }
    }
    /** Worker inputs deliberately contain no player, registry, server, or inventory references. */
    private record FileWrite(Path directory, UUID player, long maximumBytes, UUID edit, boolean pending, UUID receipt) implements OwnerSaveQueue.Write {
        @Override public void write(byte[] payload) throws IOException {
            try (var profile = CubeInventorySaveProfile.beginIo(pending, receipt != null)) {
                AtomicGzipSave.write(directory, player, payload, maximumBytes, path -> {
                    long started = CubeInventorySaveProfile.startStage();
                    try {
                        var saved = read(path, maximumBytes);
                        if (receipt != null) { verify(saved, edit, pending, receipt); }
                    } finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.READBACK, started); }
                });
                if (profile != null) { profile.verified(); }
            }
        }
    }
    private CubeInventoryPersistence() { }
    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> { var owner = worlds.get(server); if (owner != null) { owner.saves.pump(); } });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var owner = worlds.get(server);
            if (owner != null) {
                try {
                    owner.saves.close(); worlds.remove(server);
                    NeptuneMod.LOGGER.info("NATIVE PLAYER IO DRAIN: {}", owner.saves.metrics());
                } catch (IOException failure) { throw new IllegalStateException("Native UUID saves remain owned; refusing unsafe shutdown", failure); }
            }
        });
    }
    static void open(MinecraftServer server, CubePlayerEditSettings limits) {
        if (worlds.putIfAbsent(server, new Owner(limits)) != null) { throw new IllegalStateException("Native UUID save owner already open"); }
    }
    public static OwnerSaveQueue.Metrics metrics(MinecraftServer server) { return required(server).saves.metrics(); }
    private static Owner required(MinecraftServer server) {
        if (!server.isOnThread()) { throw new IllegalStateException("Native player capture belongs to its server owner"); }
        return java.util.Objects.requireNonNull(worlds.get(server), "Native save owner is unavailable");
    }
    public static boolean enqueueNative(ServerPlayerEntity player) {
        var server = player.getEntityWorld().getServer(); var owner = worlds.get(server);
        if (owner == null) { return false; }
        required(server);
        var request = owner.receipt;
        if (request != null && request.player != player) { throw new IllegalStateException("Native save receipt player mismatch"); }
        var write = new FileWrite(server.getSavePath(WorldSavePath.PLAYERDATA), player.getUuid(), owner.limits.playerNbtBytes(),
            request == null ? null : request.id, request != null && request.pending, request == null ? null : request.receipt);
        var saved = owner.saves.submit(player.getUuid(), request != null, () -> capture(player, request, owner.limits.playerNbtBytes()), write);
        if (request != null) { request.saved = saved; }
        else { saved.whenComplete((unused, failure) -> {
            if (failure != null && !(failure.getCause() instanceof java.util.concurrent.CancellationException)) {
                NeptuneMod.LOGGER.error("Ordinary native UUID save failed for {}; a newer verified save is required", write.player, failure);
            }
        }); }
        return true;
    }
    private static byte[] capture(ServerPlayerEntity player, CaptureRequest request, long maximumBytes) throws IOException {
        var current = player.getEntityWorld().getServer().getPlayerManager().getPlayer(player.getUuid());
        if (current != null && current != player) {
            if (request != null) { throw new IOException("Receipt actor was replaced before native capture; recovery record retained"); }
            player = current;
        }
        try (var profile = CubeInventorySaveProfile.beginCapture(request != null && request.pending, request != null)) {
            byte[] payload; long started = CubeInventorySaveProfile.startStage();
            try { payload = encode(player, request, maximumBytes); }
            finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.CAPTURE, started); }
            if (profile != null) { profile.verified(); }
            return payload;
        }
    }
    private static byte[] encode(ServerPlayerEntity player, CaptureRequest request, long maximumBytes) throws IOException {
        try (var reporter = new ErrorReporter.Logging(player.getErrorReporterContext(), NeptuneMod.LOGGER)) {
            var view = NbtWriteView.create(reporter, player.getRegistryManager()); player.writeData(view);
            var saved = view.getNbt();
            if (request != null) { verify(saved, request.id, request.pending, request.receipt); }
            var bytes = new BoundedByteOutput(Math.toIntExact(maximumBytes));
            try (var output = new DataOutputStream(bytes)) { NbtIo.writeCompound(saved, output); }
            return bytes.toByteArray();
        }
    }
    static void await(MinecraftServer server, CompletableFuture<Void> receipt) throws IOException {
        var owner = required(server); owner.saves.await(receipt, owner.limits.timeoutNanos());
    }
    /** Sources 3–6 own the UUID player file, including when no edit remains pending. */
    public static Optional<NbtCompound> loadIfSelected(PlayerManager manager, PlayerConfigEntry player, Supplier<Optional<NbtCompound>> original) {
        var server = manager.getServer();
        if (!CubeSavedBootstrap.playerEditsSelected(server)) { return original.get(); }
        try {
            var edits = CubeSurvivalEdits.of(server).orElseThrow(() -> new IOException("Inventory authority is not ready"));
            var owner = worlds.get(server);
            if (owner != null) { required(server).saves.drain(owner.limits.timeoutNanos()); }
            var directory = server.getSavePath(WorldSavePath.PLAYERDATA);
            if (Files.isSymbolicLink(directory)) { throw new IOException("Linked player-data directory is unsupported"); }
            var path = directory.resolve(player.id() + ".dat");
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.exists(directory.resolve(player.id() + ".dat_old"), LinkOption.NOFOLLOW_LINKS)
                    || (server.isHost(player) && server.getSaveProperties().getPlayerData() != null)) {
                    throw new IOException("Authoritative UUID inventory is missing; refusing a stale host/backup inventory");
                }
                return Optional.empty();
            }
            var saved = read(path, edits.maximumPlayerNbtBytes());
            return Optional.of(DataFixTypes.PLAYER.update(server.getDataFixer(), saved, NbtHelper.getDataVersion(saved)));
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot load authoritative cubic inventory safely; files retained", failure);
        }
    }
    static CompletableFuture<Void> saveAndVerify(ServerPlayerEntity player, UUID id, boolean pending, long maximumNbtBytes) throws IOException {
        var server = player.getEntityWorld().getServer();
        var owner = required(server);
        if (maximumNbtBytes != owner.limits.playerNbtBytes() || owner.receipt != null) { throw new IllegalStateException("Native save budget/scope mismatch"); }
        var request = new CaptureRequest(player, id, pending);
        try (var profile = CubeInventorySaveProfile.beginRequest(pending)) {
            ((CubePlayerEditMetadata) player).neptune$inventorySaveReceipt(request.receipt);
            var manager = server.getPlayerManager();
            owner.receipt = request;
            try { ((CubePlayerSaveAccess) manager).neptune$savePlayerData(player); }
            finally { owner.receipt = null; }
            if (request.saved == null) { throw new IOException("Native UUID save was not intercepted"); }
            long started = CubeInventorySaveProfile.startStage();
            try { if (server.isHost(player.getPlayerConfigEntry())) { verify(manager.getUserData(), id, pending, request.receipt); } }
            finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.HOST_VERIFY, started); }
            if (profile != null) { profile.verified(); }
            return request.saved;
        } catch (IOException | RuntimeException failure) {
            if (request.saved == null) { return CompletableFuture.failedFuture(failure); }
            return request.saved.handle((unused, ioFailure) -> {
                if (ioFailure != null) { failure.addSuppressed(ioFailure); }
                throw new CompletionException(failure);
            });
        }
    }
    private static NbtCompound read(Path path, long maximumNbtBytes) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path.getParent()) || Files.size(path) > maximumNbtBytes) {
            throw new IOException("Native inventory receipt file is unavailable/oversized/linked");
        }
        return NbtIo.readCompressed(path, NbtSizeTracker.of(maximumNbtBytes));
    }
    private static void verify(NbtCompound saved, UUID id, boolean pending, UUID receipt) throws IOException {
        if (saved == null || !id.toString().equals(saved.getString("neptune_edit_id_v1", ""))
            || saved.getBoolean("neptune_edit_pending_v1", !pending) != pending
            || !receipt.toString().equals(saved.getString("neptune_inventory_save_v1", ""))) {
            throw new IOException("Native inventory save did not persist the required transaction receipt");
        }
    }
}
