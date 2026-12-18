package dev.neptune.test;

import net.minecraft.nbt.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.util.WorldSavePath;
import dev.neptune.world.cubic.CubeWorldSession;
import java.io.*;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Workspace-only native UUID writer delay/fault; no production hook or property. */
public final class CubeInventoryIoGate {
    private static final AtomicReference<Hold> active = new AtomicReference<>();
    static {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var hold = active.get();
            if (hold != null && hold.entered() && hold.directory.equals(server.getSavePath(WorldSavePath.PLAYERDATA))) { hold.ticks.incrementAndGet(); }
        });
    }
    public static final class Hold implements AutoCloseable {
        final Path directory;
        final UUID player;
        final boolean fail;
        final int settledDirt;
        CubeWorldSession quitSession;
        volatile boolean stopped;
        final AtomicInteger ticks = new AtomicInteger();
        final CountDownLatch entry = new CountDownLatch(1), release = new CountDownLatch(1);
        Hold(Path directory, UUID player, boolean fail, int settledDirt) { this.directory = directory; this.player = player; this.fail = fail; this.settledDirt = settledDirt; }
        boolean entered() { return entry.getCount() == 0; }
        @Override public void close() { active.compareAndSet(this, null); release.countDown(); }
    }
    static Hold arm(Path directory, UUID player, boolean fail) {
        var hold = new Hold(directory, player, fail, 0);
        if (!active.compareAndSet(null, hold)) { throw new IllegalStateException("Inventory gate already active"); }
        return hold;
    }
    static Hold armSettledDirt(Path directory, UUID player, int count) {
        if (count < 1) { throw new IllegalArgumentException("Invalid controlled dirt count"); }
        var hold = new Hold(directory, player, false, count);
        if (!active.compareAndSet(null, hold)) { throw new IllegalStateException("Inventory gate already active"); }
        return hold;
    }
    public static void actorStopping(CubeWorldSession session) {
        var hold = active.get();
        if (hold != null && hold.quitSession == session) { hold.stopped = true; hold.release.countDown(); }
    }
    public static void beforeWrite(Path directory, UUID player, byte[] payload) throws IOException {
        var hold = active.get();
        if (hold == null || !directory.equals(hold.directory) || !player.equals(hold.player)) { return; }
        try (var input = new DataInputStream(new ByteArrayInputStream(payload))) {
            var data = NbtIo.readCompound(input, NbtSizeTracker.of(16L * 1048576));
            boolean pending = data.getBoolean("neptune_edit_pending_v1", false);
            if (hold.settledDirt == 0) { if (!pending) { return; } }
            else {
                int dirt = 0; var inventory = data.getListOrEmpty("Inventory");
                for (int index = 0; index < inventory.size(); index++) { var stack = inventory.getCompoundOrEmpty(index);
                    if (stack.getString("id", "").equals("minecraft:dirt")) { dirt += stack.getInt("count", 1); }
                }
                if (pending || dirt != hold.settledDirt) { return; }
            }
        }
        if (!Thread.currentThread().getName().equals("neptune-native-player-io")) { throw new IOException("Native UUID IO reached a non-worker thread"); }
        hold.entry.countDown();
        try { if (!hold.release.await(20, TimeUnit.SECONDS)) { throw new IOException("Inventory IO test gate timed out"); } }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IOException(failure); }
        if (hold.fail) { throw new IOException("Injected native UUID write failure before replacement"); }
    }
}
