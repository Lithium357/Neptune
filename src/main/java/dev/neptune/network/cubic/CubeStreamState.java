package dev.neptune.network.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeRole;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.cubic.CubeSkyColumn;
import dev.neptune.lighting.CubeLightEngine;
import dev.neptune.lighting.CubeLightEnvelope;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.HashSet;
import java.util.function.ToLongFunction;

/** Bounded immutable client scene state. No world access, generation, disk I/O or implicit missing cubes. */
public final class CubeStreamState<T> {
    public record Metrics(int residentCubes, long residentBytes) { }
    private record Entry<T>(T value, long bytes) { }
    private record Key(CubeRole role, CubePosition position) { }

    private final int maximumCubes;
    private final long maximumBytes;
    private final ToLongFunction<T> weight;
    private final Map<Key, Entry<T>> cubes = new HashMap<>();
    private final Map<Long, CubeSkyColumn> sky = new HashMap<>();
    private boolean active;
    private long session, highestSession, lastSequence, residentBytes;
    private String dimension;
    private CubeWorldDefinition definition;

    public CubeStreamState(int maximumCubes, long maximumBytes, ToLongFunction<T> weight) {
        if (maximumCubes < 1 || maximumBytes < 1) { throw new IllegalArgumentException("Invalid client cube scene budgets"); }
        this.maximumCubes = maximumCubes;
        this.maximumBytes = maximumBytes;
        this.weight = Objects.requireNonNull(weight, "Cube scene weight");
    }

    /** Begins at sequence zero. A newer positive session replaces the entire prior scene. */
    public synchronized boolean begin(String dimension, long session, CubeWorldDefinition definition) {
        if (dimension == null || dimension.isBlank() || dimension.length() > 256 || session < 1) {
            throw new IllegalArgumentException("Invalid cube scene session or dimension");
        }
        Objects.requireNonNull(definition, "Cube scene definition");
        if (session <= highestSession) { return false; }
        cubes.clear(); sky.clear(); residentBytes = 0;
        this.dimension = dimension; this.session = session; highestSession = session;
        this.definition = definition; lastSequence = 0; active = true;
        return true;
    }

    public synchronized boolean put(long session, long sequence, CubePosition position, T value) {
        return put(session, sequence, CubeRole.VISUAL, position, value);
    }

    public synchronized boolean put(long session, long sequence, CubeRole role, CubePosition position, T value) {
        Objects.requireNonNull(role, "Cube ownership role");
        if (!next(session, sequence)) { return false; }
        Objects.requireNonNull(position, "Cube position");
        Objects.requireNonNull(value, "Immutable cube value");
        if (!definition.contains(position)) { throw new IllegalArgumentException("Streamed cube is outside the scene definition"); }
        long bytes = weight.applyAsLong(value);
        if (bytes < 1 || bytes > maximumBytes) { throw new IllegalArgumentException("Invalid streamed cube memory charge"); }
        var key = new Key(role, position);
        var previous = cubes.get(key);
        if (previous == null && cubes.size() >= maximumCubes) { throw new IllegalStateException("Client cube count budget is full"); }
        long retainedBytes = residentBytes - (previous == null ? 0 : previous.bytes());
        if (retainedBytes > maximumBytes - bytes) { throw new IllegalStateException("Client cube resident byte budget is full"); }
        cubes.put(key, new Entry<>(value, bytes)); residentBytes = retainedBytes + bytes;
        if (role == CubeRole.VISUAL && previous != null) { removeSky(position.x(), position.z()); }
        lastSequence = sequence;
        return true;
    }

    public synchronized boolean forget(long session, long sequence, CubePosition position) {
        return forget(session, sequence, CubeRole.VISUAL, position);
    }

    public synchronized boolean forget(long session, long sequence, CubeRole role, CubePosition position) {
        Objects.requireNonNull(role, "Cube ownership role");
        if (!next(session, sequence)) { return false; }
        Objects.requireNonNull(position, "Cube position");
        if (!definition.contains(position)) { throw new IllegalArgumentException("Forgotten cube is outside the scene definition"); }
        var removed = cubes.remove(new Key(role, position));
        if (removed != null) { residentBytes -= removed.bytes(); }
        lastSequence = sequence;
        return true;
    }

    /** End preserves the session watermark, preventing an old Begin from resurrecting its scene. */
    public synchronized boolean end(long session, long sequence) {
        if (!next(session, sequence)) { return false; }
        cubes.clear(); sky.clear(); residentBytes = 0; active = false; lastSequence = sequence;
        return true;
    }

    private boolean next(long session, long sequence) {
        if (!active || session != this.session || sequence <= lastSequence) { return false; }
        if (sequence != lastSequence + 1) { throw new IllegalStateException("Gap in ordered cube scene messages"); }
        return true;
    }
    /** Ordered control receipt; side effects must have completed on the client owner before calling. */
    public synchronized boolean control(long session, long sequence) {
        if (!next(session, sequence)) { return false; }
        lastSequence = sequence; return true;
    }

    /** A new connection/world lifecycle clears all state, including the session watermark. */
    public synchronized void reset() {
        cubes.clear(); sky.clear(); residentBytes = 0; active = false;
        session = 0; highestSession = 0; lastSequence = 0; dimension = null; definition = null;
    }

    public synchronized boolean active() { return active; }
    public synchronized long session() { return session; }
    public synchronized long lastSequence() { return lastSequence; }
    public synchronized CubeWorldDefinition definition() { return definition; }
    public synchronized String dimension() { return dimension; }
    public synchronized Optional<T> get(CubePosition position) {
        return get(CubeRole.VISUAL, position);
    }
    public synchronized Optional<T> get(CubeRole role, CubePosition position) {
        var entry = cubes.get(new Key(Objects.requireNonNull(role, "Cube ownership role"), Objects.requireNonNull(position, "Cube position")));
        return entry == null ? Optional.empty() : Optional.of(entry.value());
    }
    public synchronized Metrics metrics() { return new Metrics(cubes.size(), residentBytes); }
    public synchronized int skyColumns() { return sky.size(); }
    public synchronized boolean putSky(long session, long sequence, CubeSkyColumn column) {
        if (!next(session, sequence)) { return false; }
        Objects.requireNonNull(column).validate(definition);
        long key = footprint(column.x(), column.z());
        if (!sky.containsKey(key)) {
            if (sky.size() >= maximumCubes || residentBytes > maximumBytes - CubeSkyColumn.RESIDENT_BYTES) {
                throw new IllegalStateException("Client sky resident budget is full");
            }
            residentBytes += CubeSkyColumn.RESIDENT_BYTES;
        }
        sky.put(key, column); lastSequence = sequence; return true;
    }
    public synchronized boolean forgetSky(long session, long sequence, int x, int z) {
        if (!next(session, sequence)) { return false; }
        if (!definition.contains(new CubePosition(x, Math.floorDiv(definition.minimumY(), 16), z))) {
            throw new IllegalArgumentException("Forgotten sky footprint outside world");
        }
        removeSky(x, z); lastSequence = sequence; return true;
    }
    private void removeSky(int x, int z) {
        if (sky.remove(footprint(x, z)) != null) { residentBytes -= CubeSkyColumn.RESIDENT_BYTES; }
    }
    private static long footprint(int x, int z) { return (long) x << 32 | Integer.toUnsignedLong(z); }

    /** Owner captures detached numeric boundaries; subsequent invalidation must cancel dependent worker versions. */
    public synchronized Optional<CubeLightEnvelope.Exterior> skyExterior(CubeLightEngine.Bounds bounds) {
        if (!active) { return Optional.empty(); }
        int minX = Math.subtractExact(bounds.x(), 1), minZ = Math.subtractExact(bounds.z(), 1);
        int maxX = Math.addExact(bounds.x(), bounds.width()), maxZ = Math.addExact(bounds.z(), bounds.depth());
        int requiredMinX = Math.max(minX, -definition.width() / 2), requiredMinZ = Math.max(minZ, -definition.length() / 2);
        int requiredMaxX = Math.min(maxX, -definition.width() / 2 + definition.width() - 1);
        int requiredMaxZ = Math.min(maxZ, -definition.length() / 2 + definition.length() - 1);
        for (int z = Math.floorDiv(requiredMinZ, 16); requiredMinZ <= requiredMaxZ && z <= Math.floorDiv(requiredMaxZ, 16); z++) {
            for (int x = Math.floorDiv(requiredMinX, 16); requiredMinX <= requiredMaxX && x <= Math.floorDiv(requiredMaxX, 16); x++) {
                if (!sky.containsKey(footprint(x, z))) {
                    return Optional.empty();
                }
            }
        }
        CubeLightEngine.Samples direct = (x, y, z) -> {
            if (!definition.containsBlock(x, definition.minimumY(), z)) { return 15; }
            var column = sky.get(footprint(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
            return y > column.highestBlockingY(Math.floorMod(x, 16), Math.floorMod(z, 16)) ? 15 : 0;
        };
        var minimum = CubeLightEngine.Boundary.capture(bounds, direct, (x, y, z) -> 0);
        var maximum = CubeLightEngine.Boundary.capture(bounds, (x, y, z) -> direct.at(x, y, z) == 15 ? 15 : 14, (x, y, z) -> 15);
        return Optional.of(new CubeLightEnvelope.Exterior(minimum, maximum));
    }
    public synchronized Metrics metrics(CubeRole role) {
        Objects.requireNonNull(role, "Cube ownership role");
        int count = 0;
        long bytes = 0;
        for (var entry : cubes.entrySet()) {
            if (entry.getKey().role() == role) { count++; bytes += entry.getValue().bytes(); }
        }
        return new Metrics(count, bytes);
    }
    /** A detached immutable snapshot bounded by the combined resident cube budget. */
    public synchronized Set<CubePosition> positions(CubeRole role) {
        Objects.requireNonNull(role, "Cube ownership role");
        var positions = new HashSet<CubePosition>();
        for (var key : cubes.keySet()) {
            if (key.role() == role) { positions.add(key.position()); }
        }
        return Set.copyOf(positions);
    }
}
