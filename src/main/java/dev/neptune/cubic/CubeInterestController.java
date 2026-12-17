package dev.neptune.cubic;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToLongFunction;

/** Owning-thread interest pump. Workers only hand back completed immutable resources. */
public final class CubeInterestController<T> implements AutoCloseable {
    public interface Resource<T> extends AutoCloseable {
        T value();
        @Override void close();
    }
    @FunctionalInterface public interface Loader<T> { CompletableFuture<Resource<T>> acquire(CubePosition position); }
    public interface Transport<T> {
        /** Empty means no operation was accepted; retry on a later tick without advancing stream order. */
        Optional<CompletableFuture<Void>> put(CubePosition position, T value);
        Optional<CompletableFuture<Void>> forget(CubePosition position);
    }
    public record Limits(int maximumTrackedCubes, int maximumPendingLoads, int maximumTransfers,
                         int scansPerTick, int actionsPerTick, int completionsPerTick,
                         int clientResidentCubes, long clientResidentBytes) {
        public Limits {
            if (maximumTrackedCubes < 1 || maximumTrackedCubes > 65536 || maximumPendingLoads < 1 || maximumPendingLoads > 64
                || maximumTransfers < 1 || maximumTransfers > 256 || scansPerTick < 1 || scansPerTick > 65536
                || actionsPerTick < 1 || actionsPerTick > 4096 || completionsPerTick < 1 || completionsPerTick > 4096
                || clientResidentCubes < 1 || clientResidentBytes < 1) {
                throw new IllegalArgumentException("Invalid independent cube interest limits");
            }
        }
    }
    public enum Status { RUNNING, DRAINING, CLOSED, FAILED }
    /** Owner-thread lookup of a value whose put has received an application receipt and is not being forgotten. */
    public Optional<T> appliedValue(CubePosition position) {
        checkOwner();
        var entry = entries.get(Objects.requireNonNull(position));
        return entry != null && (entry.phase == Phase.VISIBLE || entry.phase == Phase.REPLACING) ? Optional.of(entry.value) : Optional.empty();
    }
    private enum Phase { LOADING, READY, SENDING, VISIBLE, REPLACING, FORGETTING }
    private enum Operation { LOAD, PUT, REPLACE, FORGET }
    private static final class Entry<T> {
        final CubePosition position;
        final int slot;
        Phase phase = Phase.LOADING;
        Resource<T> resource;
        T value;
        long bytes;
        T replacement;
        long replacementBytes;
        CompletableFuture<Void> replaced, retired;
        Entry(CubePosition position, int slot) { this.position = position; this.slot = slot; }
    }
    private record Completion<T>(Entry<T> entry, Operation operation, Resource<T> resource, Throwable error) { }
    public record Metrics(Status status, int desiredCubes, int visibleDesiredCubes, int trackedCubes, int pendingLoads, int pendingTransfers,
                          int queuedCompletions, int clientCubes, long clientBytes, long completedLoads,
                          long appliedCubes, long forgottenCubes, long admissionDeferrals) { }

    private final Thread owner = Thread.currentThread();
    private final CubeWorldDefinition definition;
    private final Limits limits;
    private final Loader<T> loader;
    private final Transport<T> transport;
    private final ToLongFunction<T> weight;
    private final Map<CubePosition, Entry<T>> entries = new HashMap<>();
    private final Set<CubePosition> invalidated = new HashSet<>();
    private final List<Entry<T>> slots;
    private final ArrayDeque<Integer> freeSlots = new ArrayDeque<>();
    private final Object completionGate = new Object();
    private final ArrayDeque<Completion<T>> completions = new ArrayDeque<>();
    private final AtomicInteger pendingLoads = new AtomicInteger(), pendingTransfers = new AtomicInteger();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();
    private final CompletableFuture<Void> drained = new CompletableFuture<>();
    private List<CubePosition> desiredOrder = List.of();
    private Set<CubePosition> desired = Set.of();
    private Status status = Status.RUNNING;
    private boolean terminal;
    private int desiredCursor, retirementCursor, clientCubes, retiringCubes, visibleDesiredCubes;
    private long clientBytes, completedLoads, appliedCubes, forgottenCubes, deferrals;

    public CubeInterestController(CubeWorldDefinition definition, Limits limits, Loader<T> loader,
                                  Transport<T> transport, ToLongFunction<T> weight) {
        this.definition = Objects.requireNonNull(definition);
        this.limits = Objects.requireNonNull(limits);
        this.loader = Objects.requireNonNull(loader);
        this.transport = Objects.requireNonNull(transport);
        this.weight = Objects.requireNonNull(weight);
        slots = new ArrayList<>(java.util.Collections.nCopies(limits.maximumTrackedCubes(), null));
        for (int index = 0; index < limits.maximumTrackedCubes(); index++) { freeSlots.addLast(index); }
    }

    /** Replacing interest never cancels an accepted load, put or forget. */
    public void move(CubePosition center, int horizontalRadius, int verticalRadius) {
        checkOwner();
        if (status != Status.RUNNING) { throw new IllegalStateException("Cube interest is not accepting movement"); }
        request(CubeInterestWindow.around(definition, center, horizontalRadius, verticalRadius, limits.maximumTrackedCubes()));
    }
    /** Explicit bounded demand, including mandatory body support alongside a configured interest window. */
    public List<CubePosition> validateRequest(List<CubePosition> positions) {
        checkOwner();
        if (status != Status.RUNNING) { throw new IllegalStateException("Cube interest is not accepting movement"); }
        Objects.requireNonNull(positions);
        if (positions.size() > limits.maximumTrackedCubes()) { throw new IllegalArgumentException("Cube demand exceeds tracked budget"); }
        var requested = new ArrayList<CubePosition>(positions.size()); var unique = new HashSet<CubePosition>();
        for (var position : positions) {
            if (requested.size() >= limits.maximumTrackedCubes() || !definition.contains(Objects.requireNonNull(position)) || !unique.add(position)) {
                throw new IllegalArgumentException("Cube demand exceeds its bounds or contains duplicate positions");
            }
            requested.add(position);
        }
        var next = List.copyOf(requested);
        if (next.size() > limits.clientResidentCubes()) { throw new IllegalArgumentException("Interest exceeds negotiated client cube count"); }
        return next;
    }
    public void request(List<CubePosition> positions) {
        var next = validateRequest(positions);
        if (!next.equals(desiredOrder)) {
            desiredOrder = next; desired = new HashSet<>(next); desiredCursor = 0;
            retiringCubes = (int) entries.values().stream().filter(entry -> entry.phase == Phase.FORGETTING
                || (!desired.contains(entry.position) || invalidated.contains(entry.position))
                && (entry.phase == Phase.SENDING || entry.phase == Phase.VISIBLE || entry.phase == Phase.REPLACING)).count();
            visibleDesiredCubes = (int) entries.values().stream().filter(entry -> desired.contains(entry.position) && (entry.phase == Phase.VISIBLE || entry.phase == Phase.REPLACING)).count();
        }
    }
    public Set<CubePosition> positions() { checkOwner(); return Set.copyOf(entries.keySet()); }
    public Set<CubePosition> desiredPositions() { checkOwner(); return Set.copyOf(desired); }
    /** Retire the old application value through its normal receipt before reacquiring current source data. */
    public CompletableFuture<Void> invalidate(CubePosition position) {
        checkOwner(); Objects.requireNonNull(position);
        var entry = entries.get(position);
        if (!terminal && entry != null && invalidated.add(position) && desired.contains(position)
            && (entry.phase == Phase.SENDING || entry.phase == Phase.VISIBLE || entry.phase == Phase.REPLACING)) { retiringCubes++; }
        if (entry == null || terminal) { return CompletableFuture.completedFuture(null); }
        if (entry.retired == null) { entry.retired = new CompletableFuture<>(); }
        return entry.retired.copy();
    }
    /** Replace a visible value through a Data receipt, retaining old query support throughout. No Forget or load is implied. */
    public Optional<CompletableFuture<Void>> replace(CubePosition position, T value) {
        checkOwner(); Objects.requireNonNull(position); Objects.requireNonNull(value);
        var entry = entries.get(position);
        if (status != Status.RUNNING || entry == null || entry.phase != Phase.VISIBLE || invalidated.contains(position)) {
            return Optional.empty();
        }
        long bytes = weight.applyAsLong(value);
        if (bytes < 1 || bytes > limits.clientResidentBytes()) { throw new IllegalArgumentException("Invalid replacement memory charge"); }
        long growth = Math.max(0, bytes - entry.bytes);
        if (pendingTransfers.get() >= limits.maximumTransfers() || growth > limits.clientResidentBytes() - clientBytes) { return Optional.empty(); }
        var accepted = Objects.requireNonNull(transport.put(position, value));
        if (accepted.isEmpty()) { deferrals++; return Optional.empty(); }
        entry.replacement = value; entry.replacementBytes = bytes; entry.replaced = new CompletableFuture<>();
        clientBytes += growth;
        transfer(entry, Operation.REPLACE, accepted.orElseThrow());
        return Optional.of(entry.replaced.copy());
    }

    /** Finite work per tick, including scans of already settled entries. Never waits on a future. */
    public void tick() {
        checkOwner();
        if (terminal) { return; }
        try {
            if (failure.get() != null) { abort(failure.get()); return; }
            for (int count = 0; count < limits.completionsPerTick() && !terminal; count++) {
                Completion<T> next;
                synchronized (completionGate) { next = completions.pollFirst(); }
                if (next == null) { break; }
                apply(next);
            }
            if (terminal) { return; }
            int actions = 0;
            var urgent = new ArrayList<Entry<T>>(Math.min(invalidated.size(), limits.scansPerTick()));
            for (var position : invalidated) {
                if (urgent.size() == limits.scansPerTick()) { break; }
                urgent.add(entries.get(position));
            }
            int scans = 0;
            boolean blocked = false;
            for (var entry : urgent) {
                if (actions == limits.actionsPerTick()) { break; }
                scans++;
                int result = retire(entry);
                if (result < 0) { blocked = true; break; }
                actions += result;
            }
            for (int count = scans; count < limits.scansPerTick() && actions < limits.actionsPerTick() && !blocked; count++) {
                var entry = slots.get(retirementCursor);
                retirementCursor = (retirementCursor + 1) % slots.size();
                int result = retire(entry);
                if (result < 0) { break; }
                actions += result;
            }
            int candidates = Math.min(limits.scansPerTick(), desiredOrder.size());
            for (int count = 0; count < candidates && actions < limits.actionsPerTick() && status == Status.RUNNING; count++) {
                var position = desiredOrder.get(desiredCursor);
                desiredCursor = (desiredCursor + 1) % desiredOrder.size();
                var entry = entries.get(position);
                if (entry == null && pendingLoads.get() < limits.maximumPendingLoads() && !freeSlots.isEmpty()) {
                    entry = new Entry<>(position, freeSlots.removeFirst());
                    slots.set(entry.slot, entry); entries.put(position, entry); pendingLoads.incrementAndGet();
                    var loading = entry;
                    CompletableFuture<Resource<T>> result;
                    try { result = Objects.requireNonNull(loader.acquire(position)); }
                    catch (RuntimeException rejected) { result = CompletableFuture.failedFuture(rejected); }
                    result.whenComplete((resource, error) -> complete(new Completion<>(loading, Operation.LOAD, resource, error)));
                    actions++;
                } else if (entry != null && entry.phase == Phase.READY && pendingTransfers.get() < limits.maximumTransfers()) {
                    if (invalidated.contains(position)) { continue; }
                    if (entry.bytes > limits.clientResidentBytes() - clientBytes || clientCubes >= limits.clientResidentCubes()) {
                        if (retiringCubes == 0) { throw new IllegalStateException("Desired native palettes exceed negotiated client residency budget"); }
                        deferrals++;
                        continue;
                    }
                    var accepted = Objects.requireNonNull(transport.put(position, entry.value));
                    if (accepted.isPresent()) {
                        clientCubes++; clientBytes += entry.bytes;
                        transfer(entry, Operation.PUT, accepted.get()); actions++;
                    } else { deferrals++; break; }
                }
            }
            if (failure.get() != null) { abort(failure.get()); return; }
            if (status == Status.DRAINING && entries.isEmpty() && pendingLoads.get() == 0 && pendingTransfers.get() == 0) {
                synchronized (completionGate) { terminal = true; }
                status = Status.CLOSED; drained.complete(null);
            }
        } catch (RuntimeException | Error problem) {
            abort(problem);
            if (problem instanceof Error fatal) { throw fatal; }
        }
    }

    private int retire(Entry<T> entry) {
        if (entry == null || desired.contains(entry.position) && !invalidated.contains(entry.position)) { return 0; }
        if (entry.phase == Phase.READY) { remove(entry); return 1; }
        if (entry.phase == Phase.VISIBLE && pendingTransfers.get() < limits.maximumTransfers()) {
            var accepted = Objects.requireNonNull(transport.forget(entry.position));
            if (accepted.isPresent()) { transfer(entry, Operation.FORGET, accepted.get()); return 1; }
            deferrals++; return -1;
        }
        return 0;
    }

    private void transfer(Entry<T> entry, Operation operation, CompletableFuture<Void> result) {
        if (operation == Operation.FORGET && desired.contains(entry.position)) { visibleDesiredCubes--; }
        entry.phase = operation == Operation.PUT ? Phase.SENDING : operation == Operation.REPLACE ? Phase.REPLACING : Phase.FORGETTING;
        pendingTransfers.incrementAndGet();
        result.whenComplete((ignored, error) -> complete(new Completion<>(entry, operation, null, error)));
    }
    private void complete(Completion<T> completion) {
        synchronized (completionGate) {
            if (!terminal) {
                if (completions.size() < limits.maximumPendingLoads() + limits.maximumTransfers()) {
                    completions.addLast(completion);
                    return;
                }
                failure.compareAndSet(null, new IllegalStateException("Cube interest completion ownership exceeded bounded admission"));
            }
        }
        releaseCompletion(completion);
    }
    private void apply(Completion<T> completion) {
        if (completion.operation() == Operation.LOAD) { pendingLoads.decrementAndGet(); }
        else { pendingTransfers.decrementAndGet(); }
        var entry = completion.entry();
        if (completion.error() != null) {
            closeResource(completion.resource());
            var reason = completion.error();
            while (reason instanceof java.util.concurrent.CompletionException && reason.getCause() != null) { reason = reason.getCause(); }
            if (completion.operation() == Operation.LOAD && reason instanceof CubeResidency.CapacityException
                && entries.get(entry.position) == entry) {
                remove(entry); deferrals++; return;
            }
            throw new java.util.concurrent.CompletionException(completion.error());
        }
        if (entries.get(entry.position) != entry) {
            closeResource(completion.resource());
            throw new IllegalStateException("Completed cube operation lost its tracked owner");
        }
        switch (completion.operation()) {
            case LOAD -> {
                entry.resource = Objects.requireNonNull(completion.resource(), "Cube acquisition returned no resource");
                entry.value = Objects.requireNonNull(entry.resource.value(), "Cube resource returned no immutable value");
                entry.bytes = weight.applyAsLong(entry.value);
                if (entry.bytes < 1 || entry.bytes > limits.clientResidentBytes()) { throw new IllegalStateException("Native cube exceeds client byte budget"); }
                entry.phase = Phase.READY; completedLoads++;
                if (!desired.contains(entry.position)) { remove(entry); }
            }
            case PUT -> { entry.phase = Phase.VISIBLE; appliedCubes++; if (desired.contains(entry.position)) { visibleDesiredCubes++; } }
            case REPLACE -> {
                clientBytes -= Math.max(0, entry.bytes - entry.replacementBytes);
                entry.bytes = entry.replacementBytes; entry.value = entry.replacement; entry.replacement = null;
                entry.phase = Phase.VISIBLE; appliedCubes++;
                var completed = entry.replaced; entry.replaced = null; completed.complete(null);
            }
            case FORGET -> {
                clientCubes--; clientBytes -= entry.bytes; forgottenCubes++;
                retiringCubes--;
                remove(entry);
            }
        }
    }
    private void remove(Entry<T> entry) {
        entries.remove(entry.position); invalidated.remove(entry.position); slots.set(entry.slot, null); freeSlots.addLast(entry.slot);
        var resource = entry.resource; entry.resource = null; entry.value = null;
        closeResource(resource);
        if (entry.retired != null) {
            var problem = failure.get();
            if (problem == null) { entry.retired.complete(null); }
            else { entry.retired.completeExceptionally(problem); }
        }
    }
    private void closeResource(Resource<T> resource) {
        if (resource != null) {
            try { resource.close(); }
            catch (RuntimeException problem) {
                var existing = failure.get();
                if (existing == null) { failure.compareAndSet(null, problem); existing = failure.get(); }
                if (existing != problem) { existing.addSuppressed(problem); }
            }
        }
    }
    private void releaseCompletion(Completion<T> completion) {
        closeResource(completion.resource());
        if (completion.operation() == Operation.LOAD) { pendingLoads.decrementAndGet(); }
        else { pendingTransfers.decrementAndGet(); }
    }
    public void drain() {
        checkOwner();
        if (status == Status.RUNNING) {
            status = Status.DRAINING; desired = Set.of(); desiredOrder = List.of(); desiredCursor = 0;
            retiringCubes = clientCubes; visibleDesiredCubes = 0;
        }
    }
    public CompletableFuture<Void> drained() { return drained.copy(); }
    public Optional<Throwable> failure() { return Optional.ofNullable(failure.get()); }
    public Metrics metrics() {
        checkOwner();
        int queued;
        synchronized (completionGate) { queued = completions.size(); }
        return new Metrics(status, desired.size(), visibleDesiredCubes, entries.size(), pendingLoads.get(), pendingTransfers.get(), queued,
            clientCubes, clientBytes, completedLoads, appliedCubes, forgottenCubes, deferrals);
    }
    public void abort(Throwable reason) {
        checkOwner(); Objects.requireNonNull(reason);
        if (terminal) { return; }
        failure.compareAndSet(null, reason);
        List<Completion<T>> abandoned;
        synchronized (completionGate) { terminal = true; abandoned = new ArrayList<>(completions); completions.clear(); }
        status = Status.FAILED; desired = Set.of(); desiredOrder = List.of();
        for (var completion : abandoned) { releaseCompletion(completion); }
        for (var entry : entries.values()) {
            closeResource(entry.resource); entry.resource = null; entry.value = null; entry.replacement = null;
            if (entry.replaced != null) { entry.replaced.completeExceptionally(failure.get()); }
            if (entry.retired != null) { entry.retired.completeExceptionally(failure.get()); }
        }
        entries.clear(); invalidated.clear(); java.util.Collections.fill(slots, null); freeSlots.clear(); clientCubes = 0; clientBytes = 0; visibleDesiredCubes = 0;
        drained.completeExceptionally(failure.get());
    }
    @Override public void close() { abort(new CancellationException("Cube interest force-closed before graceful drain")); }
    private void checkOwner() {
        if (Thread.currentThread() != owner) { throw new IllegalStateException("Cube interest control belongs to its creating thread"); }
    }
}
