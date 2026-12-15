package dev.neptune.world.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.RefreshingCubeCache;
import dev.neptune.lighting.CubeLightEngine;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Shared bounded horizontal certificates. Bottom-Y positions are metadata keys, never terrain requests. */
public final class NativeCubeSkyCache implements AutoCloseable {
    public static final long CERTIFICATE_BYTES = 5120;
    private final NativeCubeSkyColumns source;
    private final RefreshingCubeCache<NativeCubeSkyColumns.Certificate> cache;
    public NativeCubeSkyCache(NativeCubeSkyColumns source, CubeResidency.Limits limits, long retainedBytes) {
        if (limits.maximumCubeBytes() != CERTIFICATE_BYTES || limits.workingPerLoad() != NativeCubeSkyColumns.WORKING_BYTES) {
            throw new IllegalArgumentException("Sky cache requires exact certificate and scan reservations");
        }
        this.source = java.util.Objects.requireNonNull(source);
        cache = new RefreshingCubeCache<>(source.definition(), limits, retainedBytes,
            position -> source.scan(position.x(), position.z(), NativeCubeSkyColumns.WORKING_BYTES)
                .orElseThrow(() -> new RefreshingCubeCache.UnavailableException("Sky footprint has a pending or superseding write")),
            source::current, NativeCubeSkyColumns.Certificate::residentBytes);
    }
    public CompletableFuture<Optional<RefreshingCubeCache.Lease<NativeCubeSkyColumns.Certificate>>> acquire(int cubeX, int cubeZ) {
        return cache.acquire(key(cubeX, cubeZ));
    }
    public Optional<NativeCubeSkyColumns.BoundarySnapshot> capture(CubeLightEngine.Bounds bounds,
        List<RefreshingCubeCache.Lease<NativeCubeSkyColumns.Certificate>> leases) {
        if (leases.stream().anyMatch(lease -> !lease.current())) { return Optional.empty(); }
        return source.capture(bounds, leases.stream().map(RefreshingCubeCache.Lease::value).toList());
    }
    private CubePosition key(int x, int z) { return new CubePosition(x, Math.floorDiv(source.definition().minimumY(), 16), z); }
    public boolean evict(int x, int z) { return cache.evict(key(x, z)); }
    public RefreshingCubeCache.Metrics metrics() { return cache.metrics(); }
    public NativeCubeSkyColumns source() { return source; }
    @Override public void close() throws IOException { cache.close(); }
}
