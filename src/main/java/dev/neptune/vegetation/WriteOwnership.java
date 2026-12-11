package dev.neptune.vegetation;

import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap;

/** Per-block merge priorities, compact enough to persist with partially generated chunks. */
public final class WriteOwnership {
    public static final int MAX_POSITION = 4064 * 256 - 1;
    private final Int2ByteOpenHashMap priorities = new Int2ByteOpenHashMap();
    public WriteOwnership() { priorities.defaultReturnValue((byte) -1); }
    public int priorityAt(int position) { return priorities.get(position); }
    public int[] positionsAtRank(int rank) {
        if (rank < 0 || rank > 4) { throw new IllegalArgumentException("Invalid vegetation rank"); }
        return priorities.int2ByteEntrySet().stream().filter(entry -> entry.getByteValue() / 9 == rank)
            .mapToInt(entry -> entry.getIntKey()).sorted().toArray();
    }
    public boolean accept(int position, int rank, int owner) {
        if (position < 0 || position > MAX_POSITION || rank < 0 || rank > 4 || owner < 0 || owner > 8) {
            throw new IllegalArgumentException("Invalid vegetation write priority");
        }
        int priority = rank * 9 + owner;
        if (priority < priorities.get(position)) { return false; }
        priorities.put(position, (byte) priority);
        return true;
    }
    public int[] packed() {
        return priorities.int2ByteEntrySet().stream().mapToInt(entry -> entry.getIntKey() << 6 | entry.getByteValue()).sorted().toArray();
    }
    public static WriteOwnership unpack(int[] values) {
        if (values.length > MAX_POSITION + 1) { throw new IllegalArgumentException("Oversized vegetation ownership"); }
        var result = new WriteOwnership();
        for (int value : values) {
            int position = value >>> 6, priority = value & 63;
            if (value < 0 || position > MAX_POSITION || priority > 44 || result.priorities.containsKey(position)) {
                throw new IllegalArgumentException("Invalid persisted vegetation ownership");
            }
            result.priorities.put(position, (byte) priority);
        }
        return result;
    }
}
