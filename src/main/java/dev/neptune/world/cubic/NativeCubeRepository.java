package dev.neptune.world.cubic;

import dev.neptune.cubic.CubeFileStore;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeWorldDefinition;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

/** Async immutable palette acquisition. Gameplay edits, ticks and streaming are separate integration gates. */
public final class NativeCubeRepository implements AutoCloseable {
    @FunctionalInterface public interface Generator {
        /** Pure immutable inputs and locally owned palettes only; no world calls or recursive cube acquisition. */
        NativeCubeSnapshot generate(CubePosition position) throws Exception;
    }
    private final CubeFileStore store;
    private final CubeResidency<NativeCubeSnapshot> residency;
    private final CubePaletteView view;
    private final AtomicLong diskLoads = new AtomicLong();
    private final AtomicLong generated = new AtomicLong();

    public NativeCubeRepository(Path directory, CubeWorldDefinition definition, long diskBytes,
                                CubeResidency.Limits limits, PalettesFactory palettes, Generator generator) throws IOException {
        java.util.Objects.requireNonNull(palettes);
        java.util.Objects.requireNonNull(generator);
        if (limits.maximumCubeBytes() < 1048576 || limits.workingPerLoad() < 32L * 1048576) {
            throw new IllegalArgumentException("Native cube decoding requires a 1MiB maximum cache charge and 32MiB working reservation");
        }
        store = new CubeFileStore(directory, definition, diskBytes, NativeCubeSnapshot.MAXIMUM_PAYLOAD_BYTES);
        try {
            residency = new CubeResidency<>(definition, limits, position -> {
                var saved = store.read(position);
                NativeCubeSnapshot snapshot;
                if (saved.isPresent()) {
                    snapshot = NativeCubeSnapshot.decode(saved.get(), palettes);
                    diskLoads.incrementAndGet();
                } else {
                    snapshot = java.util.Objects.requireNonNull(generator.generate(position), "Generated native cube");
                }
                if (!snapshot.position().equals(position)) { throw new IOException("Native payload cube identity differs from requested record"); }
                if (snapshot.estimatedResidentBytes() > limits.maximumCubeBytes()) { throw new IOException("Native palette exceeds maximum residency charge"); }
                if (saved.isEmpty()) {
                    store.write(position, snapshot.encode(palettes));
                    generated.incrementAndGet();
                }
                return snapshot;
            }, NativeCubeSnapshot::estimatedResidentBytes);
            view = new CubePaletteView(definition, residency::peek);
        } catch (RuntimeException failure) { store.close(); throw failure; }
    }
    public CompletableFuture<CubeResidency.Lease<NativeCubeSnapshot>> acquire(CubePosition position) { return residency.acquire(position); }
    public boolean evict(CubePosition position) { return residency.evict(position); }
    public CubePaletteView view() { return view; }
    public CubeResidency.Metrics residencyMetrics() { return residency.metrics(); }
    public CubeFileStore.Metrics storageMetrics() { return store.metrics(); }
    public long diskLoads() { return diskLoads.get(); }
    public long generatedCubes() { return generated.get(); }
    @Override public void close() throws IOException {
        // Keep the file lock if workers cannot stop: they may still be writing an atomic record.
        residency.close();
        store.close();
    }
}
