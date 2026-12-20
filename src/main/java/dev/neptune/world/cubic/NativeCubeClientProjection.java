package dev.neptune.world.cubic;

import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import java.io.IOException;
import java.util.*;

/** Owner-stepped vanilla public-data serialization, distinct from private component records. */
public final class NativeCubeClientProjection implements AutoCloseable {
    private final Thread owner = Thread.currentThread();
    private ServerWorld world;
    private NativeCubeSnapshot source, result;
    private Iterator<NativeCubeBlockEntityData> remaining;
    private final Map<Integer, NativeCubeBlockEntityData> publicData = new TreeMap<>();
    private boolean closed;
    private int projected;

    public NativeCubeClientProjection(ServerWorld world, NativeCubeSnapshot source) {
        if (!world.getServer().isOnThread() || source.format() != NativeCubeSnapshot.BLOCK_ENTITY_FORMAT) {
            throw new IllegalArgumentException("Client projection requires the server owner and a private component record");
        }
        this.world = world; this.source = source; remaining = source.blockEntities().values().iterator();
        if (!remaining.hasNext()) { finish(); }
    }
    public int step(int maximumEntries) throws IOException {
        check();
        if (maximumEntries < 1 || maximumEntries > 64) { throw new IllegalArgumentException("Invalid native projection work limit"); }
        int count = 0;
        while (result == null && remaining.hasNext() && count < maximumEntries) {
            var data = remaining.next(); var pos = data.position();
            var state = source.blockState(Math.floorMod(pos.getX(),16), Math.floorMod(pos.getY(),16), Math.floorMod(pos.getZ(),16));
            var entity = data.instantiate(state, world.getRegistryManager());
            try {
                entity.setWorld(world);
                var nbt = entity.toInitialChunkDataNbt(world.getRegistryManager()).copy();
                nbt.putString("id", Objects.requireNonNull(Registries.BLOCK_ENTITY_TYPE.getId(entity.getType())).toString());
                nbt.putInt("x", pos.getX()); nbt.putInt("y", pos.getY()); nbt.putInt("z", pos.getZ());
                publicData.put(data.localIndex(), NativeCubeBlockEntityData.fromNbt(pos, state, nbt));
            } finally { entity.markRemoved(); entity.setWorld(null); }
            count++; projected++;
        }
        if (result == null && !remaining.hasNext()) { finish(); }
        return count;
    }
    private void finish() { result = NativeCubeSnapshot.clientProjection(source, publicData); }
    public Optional<NativeCubeSnapshot> result() { check(); return Optional.ofNullable(result); }
    public int projectedEntries() { check(); return projected; }
    private void check() {
        if (Thread.currentThread() != owner || closed) { throw new IllegalStateException("Client projection belongs to its live server owner"); }
    }
    @Override public void close() {
        if (Thread.currentThread() != owner) { throw new IllegalStateException("Client projection closure belongs to its owner"); }
        closed = true; world = null; source = null; result = null; remaining = null; publicData.clear();
    }
}
