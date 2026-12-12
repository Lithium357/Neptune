package dev.neptune.world.cubic;

import dev.neptune.cubic.CubePosition;
import java.util.Collection;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Independent bounded client physics pins; visual Forget does not erase a player's support data. */
public final class CubePinnedSnapshots implements CubeWorldAuthority.Source {
    private final ConcurrentHashMap<CubePosition, NativeCubeSnapshot> values = new ConcurrentHashMap<>();
    private final long maximumBytes;
    private long bytes;
    private boolean closed;
    public CubePinnedSnapshots(Collection<NativeCubeSnapshot> snapshots, int maximumCubes, long maximumBytes) {
        if (maximumCubes < 1 || maximumCubes > 65536 || maximumBytes < 1 || snapshots.size() > maximumCubes) { throw new IllegalArgumentException("Invalid cube physics pin budget"); }
        this.maximumBytes = maximumBytes;
        for (var snapshot : snapshots) {
            if (values.putIfAbsent(snapshot.position(), snapshot) != null) { throw new IllegalArgumentException("Duplicate physics snapshot"); }
            bytes = Math.addExact(bytes, snapshot.estimatedResidentBytes());
            if (bytes > maximumBytes) { throw new IllegalArgumentException("Physics snapshots exceed their explicit byte budget"); }
        }
    }
    @Override public Optional<NativeCubeSnapshot> get(CubePosition position) { return Optional.ofNullable(values.get(position)); }
    @Override public synchronized void updated(NativeCubeSnapshot snapshot) {
        var previous = values.get(snapshot.position());
        if (closed || previous == null) { return; }
        long replacement = bytes - previous.estimatedResidentBytes() + snapshot.estimatedResidentBytes();
        if (replacement > maximumBytes) { throw new IllegalStateException("Updated physics palette exceeds client pin budget"); }
        values.put(snapshot.position(), snapshot); bytes = replacement;
    }
    public synchronized long bytes() { return bytes; }
    public int size() { return values.size(); }
    @Override public synchronized void close() { closed = true; values.clear(); bytes = 0; }
}
