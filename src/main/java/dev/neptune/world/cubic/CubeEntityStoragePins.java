package dev.neptune.world.cubic;

import dev.neptune.mixin.CubeEntityManagerAccess;
import dev.neptune.mixin.CubeWorldEntityManagerAccess;
import net.minecraft.entity.Entity;
import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.entity.EntityTrackingStatus;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

/** Bounded leases for legacy horizontal entity storage, independent of terrain and tracking status. */
public final class CubeEntityStoragePins {
    private static final Object gate = new Object();
    private static final Map<ServerEntityManager<?>, Map<Long, Integer>> pins = new IdentityHashMap<>();

    private CubeEntityStoragePins() { }

    public static Lease acquire(ServerWorld world, ChunkPos center, int radius) {
        Objects.requireNonNull(world, "Entity storage world");
        Objects.requireNonNull(center, "Entity storage center");
        requireOwner(world);
        if (radius < 0 || radius > 3) { throw new IllegalArgumentException("Entity storage radius must be between zero and three"); }
        long minimumX = (long) center.x - radius, maximumX = (long) center.x + radius;
        long minimumZ = (long) center.z - radius, maximumZ = (long) center.z + radius;
        if (minimumX < Integer.MIN_VALUE || maximumX > Integer.MAX_VALUE
            || minimumZ < Integer.MIN_VALUE || maximumZ > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Entity storage window exceeds signed column coordinates");
        }
        int diameter = radius * 2 + 1;
        var positions = new long[diameter * diameter];
        int index = 0;
        for (long z = minimumZ; z <= maximumZ; z++) {
            for (long x = minimumX; x <= maximumX; x++) { positions[index++] = ChunkPos.toLong((int) x, (int) z); }
        }
        var manager = ((CubeWorldEntityManagerAccess) world).neptune$entityManager();
        var lease = new Lease(world, manager, positions);
        synchronized (gate) {
            var current = pins.get(manager);
            if (current != null) {
                for (long position : positions) {
                    if (current.getOrDefault(position, 0) == Integer.MAX_VALUE) {
                        throw new IllegalStateException("Entity storage pin reference count is full");
                    }
                }
            } else {
                current = new HashMap<>(); pins.put(manager, current);
            }
            for (long position : positions) { current.put(position, current.getOrDefault(position, 0) + 1); }
        }
        try {
            for (long position : positions) { ((CubeEntityManagerAccess) manager).neptune$readIfFresh(position); }
            return lease;
        } catch (RuntimeException | Error failure) {
            try { lease.close(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    /** Safe on lookup threads; native entity manager operations remain on their owning server. */
    public static boolean pinned(ServerEntityManager<?> manager, long position) {
        synchronized (gate) {
            var current = pins.get(manager);
            return current != null && current.containsKey(position);
        }
    }

    public static final class Lease implements AutoCloseable {
        private final ServerWorld world;
        private final ServerEntityManager<Entity> manager;
        private final long[] positions;
        private boolean closed;

        private Lease(ServerWorld world, ServerEntityManager<Entity> manager, long[] positions) {
            this.world = world; this.manager = manager; this.positions = positions;
        }
        public int total() { requireOwner(world); return positions.length; }
        public int loaded() {
            requireOpen();
            int loaded = 0;
            for (long position : positions) { if (manager.isLoaded(position)) { loaded++; } }
            return loaded;
        }
        public boolean ready() { return loaded() == positions.length; }
        public void poll() { requireOpen(); manager.loadChunks(); }
        private void requireOpen() {
            requireOwner(world);
            if (closed) { throw new IllegalStateException("Entity storage lease is closed"); }
        }
        @Override public void close() {
            requireOwner(world);
            if (closed) { return; }
            var released = new long[positions.length];
            int releasedCount = 0;
            synchronized (gate) {
                var current = pins.get(manager);
                if (current == null) { throw new IllegalStateException("Entity storage lease lost its pins"); }
                for (long position : positions) {
                    if (!current.containsKey(position)) { throw new IllegalStateException("Entity storage lease lost a column pin"); }
                }
                for (long position : positions) {
                    int references = current.get(position);
                    if (references == 1) { current.remove(position); released[releasedCount++] = position; }
                    else { current.put(position, references - 1); }
                }
                if (current.isEmpty()) { pins.remove(manager); }
            }
            closed = true;
            var access = (CubeEntityManagerAccess) manager;
            for (int index = 0; index < releasedCount; index++) {
                long position = released[index];
                if (access.neptune$trackingStatuses().get(position) == EntityTrackingStatus.HIDDEN) {
                    // A pending read may finish later; native unload retries until it can save/remove it.
                    // Reacquisition is protected by the unload mixin without changing tracking status.
                    access.neptune$pendingUnloads().add(position);
                }
            }
        }
    }

    private static void requireOwner(ServerWorld world) {
        if (!world.getServer().isOnThread()) { throw new IllegalStateException("Entity storage leases belong to their server owner"); }
    }
}
