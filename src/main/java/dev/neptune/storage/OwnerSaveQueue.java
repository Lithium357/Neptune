package dev.neptune.storage;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.*;

/** Bounded owner-captured saves; pending requests contain no encoded snapshots. */
public final class OwnerSaveQueue<K> implements AutoCloseable {
    @FunctionalInterface public interface Capture { byte[] capture() throws IOException; }
    @FunctionalInterface public interface Write { void write(byte[] payload) throws IOException; }
    public record Metrics(long captures, long captureNanos, long maximumCaptureNanos, long writes, long writeNanos,
                          long maximumWriteNanos, int pending, boolean writing, int failedKeys) { }
    private record Request<K>(K key, boolean receipt, Capture capture, Write write, CompletableFuture<Void> result) { }
    private record Outcome(Throwable failure, long nanos) { }
    private static final class Job implements Runnable {
        private byte[] payload;
        private final Write write;
        private final CompletableFuture<Outcome> result = new CompletableFuture<>();
        Job(byte[] payload, Write write) { this.payload = payload; this.write = write; }
        @Override public void run() {
            long started = System.nanoTime(); Throwable failure = null;
            try { write.write(payload); } catch (Throwable problem) { failure = problem; }
            finally {
                payload = null;
                result.complete(new Outcome(failure, System.nanoTime() - started));
            }
        }
    }
    private final Thread owner = Thread.currentThread();
    private final int capacity, maximumBytes;
    private final ThreadPoolExecutor io;
    private final ArrayDeque<Request<K>> pending = new ArrayDeque<>();
    private final Map<K, Throwable> failures = new HashMap<>();
    private Request<K> active;
    private Job job;
    private boolean closed;
    private long captures, captureNanos, maximumCaptureNanos, writes, writeNanos, maximumWriteNanos;

    public OwnerSaveQueue(int capacity, int maximumBytes, String name) {
        if (capacity < 1 || maximumBytes < 1) { throw new IllegalArgumentException("Invalid save queue budgets"); }
        this.capacity = capacity; this.maximumBytes = maximumBytes;
        io = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1),
            action -> { var thread = new Thread(action, name); thread.setDaemon(true); return thread; }, new ThreadPoolExecutor.AbortPolicy());
    }

    /** Only ordinary saves for the same key may be superseded; receipt saves are never coalesced. */
    public CompletableFuture<Void> submit(K key, boolean receipt, Capture capture, Write write) {
        owner(); if (closed) { throw new IllegalStateException("Save queue is closed"); }
        Objects.requireNonNull(key); Objects.requireNonNull(capture); Objects.requireNonNull(write);
        if (!receipt) {
            for (var iterator = pending.iterator(); iterator.hasNext();) {
                var previous = iterator.next();
                if (!previous.receipt && previous.key.equals(key)) {
                    iterator.remove(); previous.result.completeExceptionally(new CancellationException("Ordinary save superseded before capture")); break;
                }
            }
        }
        if (pending.size() >= capacity || !failures.containsKey(key) && failures.size() >= capacity) {
            throw new RejectedExecutionException("Native save request budget is full");
        }
        var result = new CompletableFuture<Void>();
        pending.addLast(new Request<>(key, receipt, capture, write, result));
        return result.copy();
    }

    /** Never waits for disk. Captures at most one new snapshot, after the preceding write has released its bytes. */
    public void pump() {
        owner(); if (closed) { return; }
        if (job != null) {
            if (!job.result.isDone()) { return; }
            var outcome = job.result.join(); writes++; writeNanos += outcome.nanos; maximumWriteNanos = Math.max(maximumWriteNanos, outcome.nanos);
            if (outcome.failure == null) { failures.remove(active.key); active.result.complete(null); }
            else { failures.put(active.key, outcome.failure); active.result.completeExceptionally(outcome.failure); }
            active = null; job = null;
        }
        if (pending.isEmpty()) { return; }
        var next = pending.removeFirst();
        long started = System.nanoTime();
        try {
            byte[] payload = next.capture.capture();
            if (payload.length > maximumBytes) { throw new IOException("Native save capture exceeds its byte budget"); }
            var accepted = new Job(payload, next.write);
            io.execute(accepted); active = next; job = accepted;
        } catch (IOException | RuntimeException failure) { failures.put(next.key, failure); next.result.completeExceptionally(failure); }
        finally { long elapsed = System.nanoTime() - started; captures++; captureNanos += elapsed; maximumCaptureNanos = Math.max(maximumCaptureNanos, elapsed); }
    }

    /** Startup/shutdown only: the owner can capture deferred requests while waiting for IO. */
    public void await(CompletableFuture<Void> target, long timeoutNanos) throws IOException {
        owner(); long deadline = System.nanoTime() + timeoutNanos;
        while (!target.isDone()) {
            pump();
            if (target.isDone()) { break; }
            if (job == null) { throw new IOException("Save receipt is not owned by this queue"); }
            waitJob(deadline);
        }
        try { target.join(); }
        catch (CompletionException | CancellationException failure) { throw new IOException("Native save did not persist; recovery ownership retained", failure); }
    }

    public void drain(long timeoutNanos) throws IOException {
        owner(); long deadline = System.nanoTime() + timeoutNanos;
        while (job != null || !pending.isEmpty()) { pump(); if (job != null) { waitJob(deadline); } }
        if (!failures.isEmpty()) { throw new IOException("Native save failure remains unresolved", failures.values().iterator().next()); }
    }
    private void waitJob(long deadline) throws IOException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) { throw new IOException("Native save IO timeout; accepted work is still owned"); }
        try { job.result.get(remaining, TimeUnit.NANOSECONDS); }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IOException("Native save wait interrupted", failure); }
        catch (ExecutionException | TimeoutException failure) { throw new IOException("Native save IO did not finish", failure); }
    }
    public Metrics metrics() { owner(); return new Metrics(captures, captureNanos, maximumCaptureNanos, writes, writeNanos, maximumWriteNanos, pending.size(), job != null, failures.size()); }
    private void owner() { if (Thread.currentThread() != owner) { throw new IllegalStateException("Save requests and native capture belong to their owner"); } }
    @Override public void close() throws IOException {
        owner(); if (closed) { return; }
        drain(TimeUnit.SECONDS.toNanos(30)); io.shutdown();
        try { if (!io.awaitTermination(30, TimeUnit.SECONDS)) { throw new IOException("Native save worker is still owned"); } }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IOException("Native save worker close interrupted", failure); }
        closed = true;
    }
}
