package dev.neptune.world.cubic;

import dev.neptune.mixin.CubePlayerSaveAccess;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public final class CubeInventoryPersistence {
    private CubeInventoryPersistence() { }
    /** Format 3 owns the UUID player file, including when no edit remains pending. */
    public static Optional<NbtCompound> loadIfSelected(PlayerManager manager, PlayerConfigEntry player, Supplier<Optional<NbtCompound>> original) {
        var server = manager.getServer();
        if (!CubeSavedBootstrap.playerEditsSelected(server)) { return original.get(); }
        try {
            var edits = CubeSurvivalEdits.of(server).orElseThrow(() -> new IOException("Inventory authority is not ready"));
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
    static void saveAndVerify(ServerPlayerEntity player, UUID id, boolean pending, long maximumNbtBytes) throws IOException {
        var server = player.getEntityWorld().getServer();
        if (!server.isOnThread()) { throw new IllegalStateException("Native inventory persistence belongs to its server owner"); }
        try (var profile = CubeInventorySaveProfile.begin(pending)) {
            var receipt = UUID.randomUUID();
            ((CubePlayerEditMetadata) player).neptune$inventorySaveReceipt(receipt);
            var manager = server.getPlayerManager();
            ((CubePlayerSaveAccess) manager).neptune$savePlayerData(player);
            var path = server.getSavePath(WorldSavePath.PLAYERDATA).resolve(player.getUuidAsString() + ".dat");
            long started = CubeInventorySaveProfile.startStage();
            try { verify(read(path, maximumNbtBytes), id, pending, receipt); }
            finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.READBACK, started); }
            started = CubeInventorySaveProfile.startStage();
            try { if (server.isHost(player.getPlayerConfigEntry())) { verify(manager.getUserData(), id, pending, receipt); } }
            finally { CubeInventorySaveProfile.finishStage(CubeInventorySaveProfile.Stage.HOST_VERIFY, started); }
            if (profile != null) { profile.verified(); }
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
