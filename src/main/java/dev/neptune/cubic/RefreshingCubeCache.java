package dev.neptune.cubic;

import dev.neptune.storage.MemoryBudget;
import java.io.IOException;
import java.util.HashMap;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

/** Leased, revalidated metadata over the existing bounded residency worker/admission engine. */
public final class RefreshingCubeCache<T> implements AutoCloseable {
    public static final class UnavailableException extends Exception { public UnavailableException(String message) { super(message); } }
    public record Metrics(CubeResidency.Metrics residency, int activeLeases, int refreshingKeys, long retainedBytes,
                          long peakRetainedBytes, long requests, long scans, long refreshes, long unavailable, boolean closed) { }
    public static final class Lease<T> implements AutoCloseable {
        private record State<T>(RefreshingCubeCache<T> owner, CubeResidency.Lease<T> pin, T value, MemoryBudget.Lease charge) { }
        private final AtomicReference<State<T>> state;
        private Lease(RefreshingCubeCache<T> owner, CubeResidency.Lease<T> pin, T value, MemoryBudget.Lease charge) {
            state = new AtomicReference<>(new State<>(owner, pin, value, charge));
        }
        public T value() {
            var current = state.get();
            if (current == null || current.owner.closed) { throw new IllegalStateException("Metadata lease is closed"); }
            return current.value;
        }
        public boolean current() { var current = state.get(); return current != null && !current.owner.closed && current.owner.valid.test(current.value); }
        @Override public void close() {
            var current = state.getAndSet(null);
            if (current != null) {
                try { current.pin.close(); }
                finally { current.charge.close(); synchronized (current.owner.gate) { current.owner.activeLeases--; } }
            }
        }
    }
    private final Object gate = new Object();
    private final CubeResidency<T> residency;
    private final CubeResidency.Loader<T> loader;
    private final Predicate<T> valid;
    private final long maximumValueBytes;
    private final MemoryBudget retained;
    private final HashMap<CubePosition, CompletableFuture<T>> refreshing = new HashMap<>();
    private final AtomicLong requests = new AtomicLong(), scans = new AtomicLong(), refreshes = new AtomicLong(), unavailable = new AtomicLong();
    private int activeLeases;
    private volatile boolean closed;
    public RefreshingCubeCache(CubeWorldDefinition definition, CubeResidency.Limits limits, long retainedBytes,
        CubeResidency.Loader<T> loader, Predicate<T> valid, ToLongFunction<T> weight) {
        if (limits.workingPerLoad() < limits.maximumCubeBytes() || retainedBytes < limits.maximumCubeBytes()) {
            throw new IllegalArgumentException("Metadata cache needs full replacement working memory and a retained lease budget");
        }
        this.loader = java.util.Objects.requireNonNull(loader); this.valid = java.util.Objects.requireNonNull(valid);
        maximumValueBytes = limits.maximumCubeBytes(); retained = new MemoryBudget(retainedBytes);
        residency = new CubeResidency<>(definition, limits, this::load, weight);
    }
    private T load(CubePosition position) throws Exception {
        if (closed) { throw new IOException("Metadata cache is closing"); }
        scans.incrementAndGet(); return java.util.Objects.requireNonNull(loader.load(position));
    }
    /** Caller cancellation does not cancel shared physical work or release its charge before completion. */
    public CompletableFuture<Optional<Lease<T>>> acquire(CubePosition position) {
        var output = new CompletableFuture<Optional<Lease<T>>>();
        synchronized (gate) {
            if (closed) { return CompletableFuture.failedFuture(new IllegalStateException("Metadata cache is closed")); }
            var charge = retained.tryReserve(maximumValueBytes);
            if (charge.isEmpty()) { return CompletableFuture.failedFuture(new CubeResidency.CapacityException("Metadata retained-value budget is full")); }
            requests.incrementAndGet();
            try {
                residency.acquire(position).whenComplete((pin, error) -> {
                    if (error != null) { fail(output, charge.get(), null, error); }
                    else { resolve(position, pin, charge.get(), output); }
                });
            } catch (RuntimeException | Error failure) { charge.get().close(); throw failure; }
        }
        return output;
    }
    private void resolve(CubePosition position, CubeResidency.Lease<T> pin, MemoryBudget.Lease charge, CompletableFuture<Optional<Lease<T>>> output) {
        CompletableFuture<T> future;
        try {
            synchronized (gate) {
                if (closed) { fail(output, charge, pin, new IOException("Metadata cache closed before publication")); return; }
                var value = pin.value();
                if (valid.test(value)) { publish(output, charge, pin, value); return; }
                future = refreshing.get(position);
                if (future == null) {
                    future = new CompletableFuture<>(); refreshing.put(position, future); refreshes.incrementAndGet();
                    var accepted = future;
                    residency.replaceMetadata(pin, current -> valid.test(current) ? current : load(position)).whenComplete((replacement, error) -> {
                        synchronized (gate) { refreshing.remove(position, accepted); }
                        if (error == null) { accepted.complete(replacement); } else { accepted.completeExceptionally(error); }
                    });
                }
            }
            future.whenComplete((value, error) -> {
                if (error != null) { fail(output, charge, pin, error); }
                else { publish(output, charge, pin, value); }
            });
        } catch (Throwable error) { fail(output, charge, pin, error); }
    }
    private void publish(CompletableFuture<Optional<Lease<T>>> output, MemoryBudget.Lease charge, CubeResidency.Lease<T> pin, T value) {
        try {
            synchronized (gate) {
                if (closed) { fail(output, charge, pin, new IOException("Metadata cache closed before publication")); return; }
                if (!valid.test(value)) { fail(output, charge, pin, new UnavailableException("Metadata changed before publication")); return; }
                var lease = new Lease<>(this, pin, value, charge); activeLeases++;
                if (!output.complete(Optional.of(lease))) { lease.close(); }
            }
        } catch (Throwable error) { fail(output, charge, pin, error); }
    }
    private void fail(CompletableFuture<Optional<Lease<T>>> output, MemoryBudget.Lease charge, CubeResidency.Lease<T> pin, Throwable error) {
        if (pin != null) { pin.close(); } charge.close();
        while ((error instanceof CompletionException || error instanceof java.util.concurrent.ExecutionException) && error.getCause() != null) { error = error.getCause(); }
        if (error instanceof UnavailableException) { unavailable.incrementAndGet(); output.complete(Optional.empty()); }
        else { output.completeExceptionally(error); }
    }
    public boolean evict(CubePosition position) { synchronized (gate) { if (closed) { throw new IllegalStateException("Metadata cache is closed"); } return residency.evict(position); } }
    public Metrics metrics() {
        synchronized (gate) { return new Metrics(residency.metrics(), activeLeases, refreshing.size(), retained.reserved(), retained.peak(),
            requests.get(), scans.get(), refreshes.get(), unavailable.get(), closed); }
    }
    @Override public void close() throws IOException {
        residency.requireCloseOwner();
        synchronized (gate) {
            if (activeLeases != 0) { throw new IOException("Release metadata leases before closing their cache"); }
            closed = true;
        }
        residency.close();
        synchronized (gate) {
            if (retained.reserved() != 0 || !refreshing.isEmpty()) { throw new IOException("Metadata requests still retain physical claims after worker drain"); }
        }
    }
}
