package dev.neptune.cubic;

import dev.neptune.storage.MemoryBudget;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToLongFunction;

/** Bounded acquisition of immutable independent cubes. A lease pins data for native queries. */
public final class CubeResidency<T> implements AutoCloseable {
    @FunctionalInterface public interface Loader<T> { T load(CubePosition position) throws Exception; }
    public record Limits(long residentBytes, long maximumCubeBytes, long workingBytes, long workingPerLoad,
                         int workers, int queuedLoads, int pendingRequests) {
        public Limits {
            if (maximumCubeBytes < 1 || residentBytes < maximumCubeBytes || workingPerLoad < 1
                || workingBytes < workingPerLoad || workers < 1 || workers > 64
                || queuedLoads < 1 || queuedLoads > 65536 || pendingRequests < 1 || pendingRequests > 65536) {
                throw new IllegalArgumentException("Invalid cube residency limits");
            }
        }
    }
    public record Metrics(int residentCubes, long residentBytes, long reservedResidentBytes, long peakResidentAndReservedBytes,
                          int pendingLoads, int pendingRequests, int activeLeases, long loadedCubes, long peakWorkingBytes) { }
    public static final class CapacityException extends IllegalStateException {
        public CapacityException(String message) { super(message); }
    }
    private static final class Entry<T> {
        final CubePosition position;
        final T value;
        final long bytes;
        int pins;
        Entry(CubePosition position, T value, long bytes, int pins) {
            this.position = position; this.value = value; this.bytes = bytes; this.pins = pins;
        }
    }
    private static final class Pending<T> {
        final List<CompletableFuture<Lease<T>>> waiters = new ArrayList<>();
    }
    public static final class Lease<T> implements AutoCloseable {
        private final CubeResidency<T> owner;
        private final Entry<T> entry;
        private final AtomicBoolean released = new AtomicBoolean();
        private Lease(CubeResidency<T> owner, Entry<T> entry) { this.owner = owner; this.entry = entry; }
        public CubePosition position() { return entry.position; }
        public T value() {
            synchronized (owner.gate) {
                owner.checkOpen();
                if (released.get()) { throw new IllegalStateException("Cube lease is closed"); }
                return entry.value;
            }
        }
        @Override public void close() {
            if (released.compareAndSet(false, true)) {
                synchronized (owner.gate) { entry.pins--; owner.activeLeases--; }
            }
        }
    }

    private final Object gate = new Object();
    private final CubeWorldDefinition world;
    private final Limits limits;
    private final Loader<T> loader;
    private final ToLongFunction<T> weight;
    private final MemoryBudget working;
    private final ThreadPoolExecutor executor;
    private final java.util.Set<Thread> ownedWorkers = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final ThreadLocal<Boolean> insideLoader = ThreadLocal.withInitial(() -> false);
    private final LinkedHashMap<CubePosition, Entry<T>> resident = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<CubePosition, Pending<T>> pending = new java.util.HashMap<>();
    private long residentBytes, reservedBytes, peakResidentBytes, loadedCubes;
    private int requests, activeLeases;
    private boolean closed, closeFinished;

    public CubeResidency(CubeWorldDefinition world, Limits limits, Loader<T> loader, ToLongFunction<T> weight) {
        this.world = java.util.Objects.requireNonNull(world);
        this.limits = java.util.Objects.requireNonNull(limits);
        this.loader = java.util.Objects.requireNonNull(loader);
        this.weight = java.util.Objects.requireNonNull(weight);
        working = new MemoryBudget(limits.workingBytes());
        var ids = new AtomicInteger();
        executor = new ThreadPoolExecutor(limits.workers(), limits.workers(), 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(limits.queuedLoads()), task -> {
                var thread = new Thread(() -> {
                    ownedWorkers.add(Thread.currentThread());
                    try { task.run(); } finally { ownedWorkers.remove(Thread.currentThread()); }
                }, "neptune-cube-io-" + ids.incrementAndGet());
                thread.setDaemon(true); return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    }

    public CompletableFuture<Lease<T>> acquire(CubePosition position) {
        if (insideLoader.get()) { throw new IllegalStateException("Cube loaders must use immutable inputs, not acquire other cubes"); }
        synchronized (gate) {
            checkOpen();
            if (!world.contains(position)) { throw new IllegalArgumentException("Cube outside configured world"); }
            if (requests + activeLeases >= limits.pendingRequests()) {
                return CompletableFuture.failedFuture(new CapacityException("Cube request/lease budget is full"));
            }
            var entry = resident.get(position);
            if (entry != null) {
                entry.pins++; activeLeases++;
                return CompletableFuture.completedFuture(new Lease<>(this, entry));
            }
            var result = new CompletableFuture<Lease<T>>();
            var existing = pending.get(position);
            if (existing != null) { existing.waiters.add(result); requests++; return result; }
            var load = new Pending<T>(); load.waiters.add(result); pending.put(position, load); requests++;
            // Admission and dispatch share the shutdown gate: close cannot miss an accepted, undispatched request.
            try { executor.execute(new LoadTask(position, load)); }
            catch (RuntimeException rejected) {
                pending.remove(position, load); requests--;
                return CompletableFuture.failedFuture(rejected);
            }
            return result;
        }
    }

    /** Only actively leased cubes are exposed. This method never starts or waits for I/O. */
    public Optional<T> peek(CubePosition position) {
        synchronized (gate) {
            checkOpen();
            var entry = resident.get(position);
            return entry == null || entry.pins == 0 ? Optional.empty() : Optional.of(entry.value);
        }
    }
    public boolean evict(CubePosition position) {
        synchronized (gate) {
            checkOpen();
            var entry = resident.get(position);
            if (entry == null) { return false; }
            if (entry.pins > 0) { throw new IllegalStateException("Cannot evict a leased cube"); }
            resident.remove(position); residentBytes -= entry.bytes; return true;
        }
    }

    private interface LoadJob extends Runnable { void cancel(); }
    private final class LoadTask implements LoadJob {
        private final CubePosition position;
        private final Pending<T> load;
        LoadTask(CubePosition position, Pending<T> load) { this.position = position; this.load = load; }
        @Override public void run() { runLoad(position, load); }
        @Override public void cancel() { fail(position, load, new IOException("Cube residency closed before queued load")); }
    }
    private void runLoad(CubePosition position, Pending<T> load) {
        boolean reserved = false;
        try {
            synchronized (gate) {
                checkOpen();
                var iterator = resident.entrySet().iterator();
                while (residentBytes + reservedBytes > limits.residentBytes() - limits.maximumCubeBytes() && iterator.hasNext()) {
                    var entry = iterator.next().getValue();
                    if (entry.pins == 0) { residentBytes -= entry.bytes; iterator.remove(); }
                }
                if (residentBytes + reservedBytes > limits.residentBytes() - limits.maximumCubeBytes()) {
                    throw new CapacityException("Live cube leases/loads exhaust the resident budget");
                }
                reservedBytes += limits.maximumCubeBytes(); reserved = true;
                peakResidentBytes = Math.max(peakResidentBytes, residentBytes + reservedBytes);
            }
            T value;
            try (var reservation = working.reserve(limits.workingPerLoad())) {
                insideLoader.set(true);
                try { value = java.util.Objects.requireNonNull(loader.load(position), "Loaded cube"); }
                finally { insideLoader.remove(); }
            }
            long bytes = weight.applyAsLong(value);
            if (bytes < 1 || bytes > limits.maximumCubeBytes()) { throw new IOException("Loaded cube exceeds declared residency bound"); }
            List<CompletableFuture<Lease<T>>> waiters;
            Entry<T> entry;
            synchronized (gate) {
                checkOpen();
                waiters = List.copyOf(load.waiters);
                entry = new Entry<>(position, value, bytes, waiters.size());
                reservedBytes -= limits.maximumCubeBytes(); reserved = false;
                pending.remove(position, load); requests -= waiters.size();
                activeLeases += waiters.size();
                resident.put(position, entry); residentBytes += bytes; loadedCubes++;
            }
            // User continuations must run outside the state lock. Failed/cancelled completions release their pins.
            for (var waiter : waiters) {
                var lease = new Lease<>(this, entry);
                if (!waiter.complete(lease)) { lease.close(); }
            }
        } catch (Throwable failure) {
            if (reserved) { synchronized (gate) { reservedBytes -= limits.maximumCubeBytes(); } }
            if (failure instanceof InterruptedException) { Thread.currentThread().interrupt(); }
            fail(position, load, failure);
            if (failure instanceof Error error) { throw error; }
        }
    }
    private void fail(CubePosition position, Pending<T> load, Throwable failure) {
        List<CompletableFuture<Lease<T>>> waiters;
        synchronized (gate) {
            if (!pending.remove(position, load)) { return; }
            waiters = List.copyOf(load.waiters); requests -= waiters.size();
        }
        for (var waiter : waiters) { waiter.completeExceptionally(failure); }
    }
    public Metrics metrics() {
        synchronized (gate) {
            return new Metrics(resident.size(), residentBytes, reservedBytes, peakResidentBytes, pending.size(), requests,
                activeLeases, loadedCubes, working.peak());
        }
    }
    private void checkOpen() { if (closed) { throw new IllegalStateException("Cube residency is closed"); } }

    @Override public void close() throws IOException {
        if (ownedWorkers.contains(Thread.currentThread())) { throw new IOException("Cube residency must close from its owning controller, not its I/O worker"); }
        synchronized (gate) { if (closeFinished) { return; } closed = true; }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                for (var task : executor.shutdownNow()) { ((LoadJob) task).cancel(); }
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) { throw new IOException("Cube workers did not stop; backing store must remain open"); }
            }
        } catch (InterruptedException interrupted) {
            for (var task : executor.shutdownNow()) { ((LoadJob) task).cancel(); }
            Thread.currentThread().interrupt(); throw new IOException("Interrupted closing cube residency", interrupted);
        }
        synchronized (gate) { resident.clear(); residentBytes = 0; closeFinished = true; }
    }
}
