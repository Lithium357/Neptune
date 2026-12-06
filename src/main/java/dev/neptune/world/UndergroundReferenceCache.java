package dev.neptune.world;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import java.util.LinkedHashMap;
import java.util.Map;

/** Bounded sparse copies of the same coordinate-owned cave/ore pass used by real chunks. */
final class UndergroundReferenceCache {
    private record Entry(Map<Long, BlockState> changes, long bytes) { }
    private final LinkedHashMap<Long, Entry> chunks = new LinkedHashMap<>(16, 0.75f, true);
    private long bytes;
    private long peakBytes;
    private long hits;
    private long misses;
    private long evictions;

    synchronized NeptuneChunkGenerator.ReferenceMetrics metrics() {
        return new NeptuneChunkGenerator.ReferenceMetrics(hits, misses, evictions, chunks.size(), bytes, peakBytes);
    }

    synchronized BlockState sample(NeptuneChunkGenerator generator, int x, int y, int z, BlockState terrain) {
        long key = ChunkPos.toLong(x >> 4, z >> 4);
        var entry = chunks.get(key);
        if (entry == null) {
            misses++;
            var changes = UndergroundPlacement.reference(generator, x >> 4, z >> 4);
            long size = 4096L + changes.size() * 96L;
            long budget = generator.model().referenceCacheBytes;
            if (size > budget) { throw new IllegalStateException("Underground reference chunk exceeds vegetation.referenceCacheMiB"); }
            while (!chunks.isEmpty() && bytes + size > budget) {
                var first = chunks.entrySet().iterator();
                bytes -= first.next().getValue().bytes(); first.remove(); evictions++;
            }
            entry = new Entry(changes, size); chunks.put(key, entry); bytes += size;
            peakBytes = Math.max(peakBytes, bytes);
        } else {
            hits++;
        }
        return entry.changes().getOrDefault(BlockPos.asLong(x, y, z), terrain);
    }
}
