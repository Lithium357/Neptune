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
    /** Returns an immutable replacement; never mutate the current committed value. */
    @FunctionalInterface public interface Mutation<T> { T apply(T current) throws Exception; }
    /** Must durably and atomically commit the replacement, or fail leaving the prior record intact. */
    @FunctionalInterface public interface Committer<T> { void commit(CubePosition position, T replacement) throws Exception; }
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
                          int pendingLoads, int pendingRequests, int activeLeases, long loadedCubes, long peakWorkingBytes,
                          int pendingWrites, long committedWrites, long metadataReplacements) { }
    public static final class CapacityException extends IllegalStateException {
        public CapacityException(String message) { super(message); }
    }
    private static final class Entry<T> {
        final CubePosition position;
        T value;
        long bytes;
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
    private final ThreadPoolExecutor writer;
    private final java.util.Set<Thread> ownedWorkers = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final ThreadLocal<Boolean> insideLoader = ThreadLocal.withInitial(() -> false);
    private final LinkedHashMap<CubePosition, Entry<T>> resident = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<CubePosition, Pending<T>> pending = new java.util.HashMap<>();
    private long residentBytes, reservedBytes, peakResidentBytes, loadedCubes, committedWrites, metadataReplacements;
    private int requests, activeLeases, pendingWrites;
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
        writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(limits.queuedLoads()), task -> {
                var thread = new Thread(() -> {
                    ownedWorkers.add(Thread.currentThread());
                    try { task.run(); } finally { ownedWorkers.remove(Thread.currentThread()); }
                }, "neptune-cube-writer");
                thread.setDaemon(true); return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    }

    public CompletableFuture<Lease<T>> acquire(CubePosition position) {
        if (insideLoader.get()) { throw new IllegalStateException("Cube worker callbacks must not acquire or update cubes"); }
        synchronized (gate) {
            checkOpen();
            if (!world.contains(position)) { throw new IllegalArgumentException("Cube outside configured world"); }
            if (requests + activeLeases + pendingWrites >= limits.pendingRequests()) {
                return CompletableFuture.failedFuture(new CapacityException("Cube request/lease/write budget is full"));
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

    /** FIFO durable immutable replacement. Cancellation does not abort an accepted write. */
    public CompletableFuture<T> update(Lease<T> lease, Mutation<T> mutation, Committer<T> committer) {
        java.util.Objects.requireNonNull(committer, "Cube committer");
        return enqueueReplacement(lease, mutation, committer);
    }
    /** Rebuildable metadata only. Its working reservation owns the new value; retained consumers own old values. */
    public CompletableFuture<T> replaceMetadata(Lease<T> lease, Mutation<T> mutation) {
        if (limits.workingPerLoad() < limits.maximumCubeBytes()) { throw new IllegalArgumentException("Metadata working reservation must cover its full replacement"); }
        return enqueueReplacement(lease, mutation, null);
    }
    private CompletableFuture<T> enqueueReplacement(Lease<T> lease, Mutation<T> mutation, Committer<T> committer) {
        if (insideLoader.get()) { throw new IllegalStateException("Cube worker callbacks must not acquire or update cubes"); }
        java.util.Objects.requireNonNull(lease, "Cube lease");
        java.util.Objects.requireNonNull(mutation, "Cube mutation");
        synchronized (gate) {
            checkOpen();
            if (lease.owner != this || lease.released.get()) { throw new IllegalArgumentException("Update requires an open lease from this residency"); }
            if (requests + activeLeases + pendingWrites >= limits.pendingRequests()) {
                return CompletableFuture.failedFuture(new CapacityException("Cube request/lease/write budget is full"));
            }
            var task = new WriteTask(lease.entry, mutation, committer);
            lease.entry.pins++; pendingWrites++;
            // The writer cannot be accepted without also being visible to shutdown.
            try { writer.execute(task); }
            catch (RuntimeException rejected) {
                lease.entry.pins--; pendingWrites--;
                return CompletableFuture.failedFuture(rejected);
            }
            return task.result;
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
    private final class WriteTask implements LoadJob {
        private final Entry<T> entry;
        private final Mutation<T> mutation;
        private final Committer<T> committer;
        private final CompletableFuture<T> result = new CompletableFuture<>();
        WriteTask(Entry<T> entry, Mutation<T> mutation, Committer<T> committer) {
            this.entry = entry; this.mutation = mutation; this.committer = committer;
        }
        @Override public void cancel() {
            synchronized (gate) { entry.pins--; pendingWrites--; }
            result.completeExceptionally(new IOException("Accepted cube write aborted during forced shutdown"));
        }
        @Override public void run() {
            boolean reserved = false;
            long reservedCharge = 0;
            T replacement = null;
            Throwable failure = null;
            try {
                T current;
                synchronized (gate) {
                    // Accepted writes drain after admission closes, retaining their internal pin.
                    reservedCharge = committer == null ? limits.maximumCubeBytes() - entry.bytes : limits.maximumCubeBytes();
                    reserveResident(reservedCharge); reserved = true; current = entry.value;
                }
                long bytes;
                try (var reservation = working.reserve(limits.workingPerLoad())) {
                    insideLoader.set(true);
                    try {
                        replacement = java.util.Objects.requireNonNull(mutation.apply(current), "Replacement cube");
                        bytes = weight.applyAsLong(replacement);
                        if (bytes < 1 || bytes > limits.maximumCubeBytes()) { throw new IOException("Replacement cube exceeds declared residency bound"); }
                        if (committer != null) { committer.commit(entry.position, replacement); }
                    } finally { insideLoader.remove(); }
                    synchronized (gate) {
                        residentBytes += bytes - entry.bytes;
                        entry.value = replacement; entry.bytes = bytes;
                        if (committer == null) { metadataReplacements++; } else { committedWrites++; }
                        reservedBytes -= reservedCharge; reserved = false;
                    }
                }
            } catch (Throwable caught) {
                failure = caught;
                if (caught instanceof InterruptedException) { Thread.currentThread().interrupt(); }
            } finally {
                synchronized (gate) {
                    if (reserved) { reservedBytes -= reservedCharge; }
                    entry.pins--; pendingWrites--;
                }
            }
            if (failure == null) { result.complete(replacement); }
            else {
                result.completeExceptionally(failure);
                if (failure instanceof Error error) { throw error; }
            }
        }
    }

    /** Caller holds gate. Existing pinned data and every concurrent reservation remain charged. */
    private void reserveResident() {
        reserveResident(limits.maximumCubeBytes());
    }
    private void reserveResident(long charge) {
        var iterator = resident.entrySet().iterator();
        while (residentBytes + reservedBytes > limits.residentBytes() - charge && iterator.hasNext()) {
            var entry = iterator.next().getValue();
            if (entry.pins == 0) { residentBytes -= entry.bytes; iterator.remove(); }
        }
        if (residentBytes + reservedBytes > limits.residentBytes() - charge) {
            throw new CapacityException("Live cube leases/loads/writes exhaust the resident budget");
        }
        reservedBytes += charge;
        peakResidentBytes = Math.max(peakResidentBytes, residentBytes + reservedBytes);
    }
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
                reserveResident(); reserved = true;
            }
            T value;
            long bytes;
            try (var reservation = working.reserve(limits.workingPerLoad())) {
                insideLoader.set(true);
                try {
                    value = java.util.Objects.requireNonNull(loader.load(position), "Loaded cube");
                    bytes = weight.applyAsLong(value);
                }
                finally { insideLoader.remove(); }
            }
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
                activeLeases, loadedCubes, working.peak(), pendingWrites, committedWrites, metadataReplacements);
        }
    }
    private void checkOpen() { if (closed) { throw new IllegalStateException("Cube residency is closed"); } }

    public void requireCloseOwner() throws IOException {
        if (ownedWorkers.contains(Thread.currentThread())) { throw new IOException("Cube residency must close from its owning controller, not its I/O worker"); }
    }
    @Override public void close() throws IOException {
        requireCloseOwner();
        synchronized (gate) { if (closeFinished) { return; } closed = true; }
        executor.shutdown();
        writer.shutdown();
        boolean writesInterrupted = false;
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean loadsStopped = executor.awaitTermination(5, TimeUnit.SECONDS);
            boolean writesStopped = writer.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (!loadsStopped || !writesStopped) {
                synchronized (gate) { writesInterrupted = pendingWrites != 0; }
                for (var task : executor.shutdownNow()) { ((LoadJob) task).cancel(); }
                for (var task : writer.shutdownNow()) { ((LoadJob) task).cancel(); }
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                loadsStopped = executor.awaitTermination(5, TimeUnit.SECONDS);
                writesStopped = writer.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (!loadsStopped || !writesStopped) { throw new IOException("Cube workers did not stop; backing store must remain open"); }
            }
        } catch (InterruptedException interrupted) {
            for (var task : executor.shutdownNow()) { ((LoadJob) task).cancel(); }
            for (var task : writer.shutdownNow()) { ((LoadJob) task).cancel(); }
            Thread.currentThread().interrupt(); throw new IOException("Interrupted closing cube residency", interrupted);
        }
        synchronized (gate) { resident.clear(); residentBytes = 0; closeFinished = true; }
        if (writesInterrupted) { throw new IOException("Forced shutdown interrupted accepted cube writes; inspect their futures before reopening"); }
    }
}
