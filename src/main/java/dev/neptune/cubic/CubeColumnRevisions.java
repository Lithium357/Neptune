package dev.neptune.cubic;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded optimistic horizontal revisions. Evicted identities never validate a later registration. */
public final class CubeColumnRevisions implements AutoCloseable {
    public record Column(int x, int z) { }
    private static final class Entry {
        final long identity;
        long revision = 1;
        Entry(long identity) { this.identity = identity; }
    }
    public static final class Token {
        private final CubeColumnRevisions owner;
        private final Column column;
        private final Entry entry;
        private final long revision;
        private Token(CubeColumnRevisions owner, Column column, Entry entry) {
            this.owner = owner; this.column = column; this.entry = entry; revision = entry.revision;
        }
        public Column column() { return column; }
        public long identity() { return entry.identity; }
        public long revision() { return revision; }
    }
    public record Metrics(int trackedColumns, int activeColumns, int activeWrites, long evictions, long estimatedBytes,
                          int maximumColumns, int maximumWrites, boolean closed) { }
    private final int maximumColumns, maximumWrites;
    private final LinkedHashMap<Column, Entry> tracked = new LinkedHashMap<>(16, .75f, true);
    private final HashMap<Column, Integer> writers = new HashMap<>();
    private long identities, evictions;
    private int activeWrites;
    private boolean closed;
    public CubeColumnRevisions(int maximumColumns, int maximumWrites) {
        if (maximumColumns < 1 || maximumColumns > 65536 || maximumWrites < 1 || maximumWrites > 65) {
            throw new IllegalArgumentException("Invalid bounded column revision limits");
        }
        this.maximumColumns = maximumColumns; this.maximumWrites = maximumWrites;
    }
    public synchronized Optional<Token> stable(Column column) {
        java.util.Objects.requireNonNull(column);
        if (closed || writers.containsKey(column)) { return Optional.empty(); }
        var entry = tracked.get(column);
        if (entry == null) {
            if (tracked.size() == maximumColumns) { tracked.remove(tracked.keySet().iterator().next()); evictions++; }
            entry = new Entry(identities = Math.incrementExact(identities)); tracked.put(column, entry);
        }
        return Optional.of(new Token(this, column, entry));
    }
    public synchronized boolean current(Token token) { return valid(token); }
    public synchronized boolean current(Collection<Token> tokens) {
        if (closed) { return false; }
        for (var token : tokens) { if (!valid(token)) { return false; } }
        return true;
    }
    private boolean valid(Token token) {
        return !closed && token != null && token.owner == this && !writers.containsKey(token.column)
            && tracked.get(token.column) == token.entry && token.entry.revision == token.revision;
    }
    /** Accepted repository writes may drain after close; no new proof can then be issued. */
    public synchronized Write beginWrite(Column column) {
        java.util.Objects.requireNonNull(column);
        if (activeWrites == maximumWrites) { throw new IllegalStateException("Column write admission exhausted"); }
        var entry = tracked.get(column); if (entry != null) { entry.revision = Math.incrementExact(entry.revision); }
        writers.merge(column, 1, Integer::sum); activeWrites++; return new Write(column);
    }
    public final class Write implements AutoCloseable {
        private final Column column;
        private final AtomicBoolean released = new AtomicBoolean();
        private Write(Column column) { this.column = column; }
        @Override public void close() {
            if (!released.compareAndSet(false, true)) { return; }
            synchronized (CubeColumnRevisions.this) {
                int count = writers.get(column);
                if (count == 1) { writers.remove(column); } else { writers.put(column, count - 1); }
                activeWrites--;
                var entry = tracked.get(column); if (entry != null) { entry.revision = Math.incrementExact(entry.revision); }
            }
        }
    }
    public synchronized Metrics metrics() { return new Metrics(tracked.size(), writers.size(), activeWrites, evictions, 4096L + tracked.size() * 256L + writers.size() * 128L, maximumColumns, maximumWrites, closed); }
    @Override public synchronized void close() { closed = true; tracked.clear(); }
}
