package dev.neptune.world.cubic;

import dev.neptune.config.CubeProjectionSettings;
import dev.neptune.cubic.CubePosition;
import net.minecraft.server.world.ServerWorld;
import java.io.IOException;
import java.util.*;

/** Bounded shared projection work for both scene roles; encoding workers receive public snapshots only. */
public final class NativeCubeClientProjections implements AutoCloseable {
    public record Metrics(int jobs, long retainedBytes, long peakRetainedBytes, long projectedEntries, long completed, long retired, long deferrals) { }
    private static final class Entry {
        final NativeCubeSnapshot source;
        final NativeCubeClientProjection job;
        NativeCubeSnapshot result;
        long charge;
        boolean used, physics;
        Entry(NativeCubeSnapshot source, NativeCubeClientProjection job, long charge) { this.source = source; this.job = job; this.charge = charge; }
    }
    private final ServerWorld world;
    private final CubeProjectionSettings limits;
    private final Thread owner = Thread.currentThread();
    private final LinkedHashMap<CubePosition, Entry> jobs = new LinkedHashMap<>();
    private long bytes, peak, projected, completed, retired, deferrals;
    private boolean closed;
    public NativeCubeClientProjections(ServerWorld world, CubeProjectionSettings limits) {
        if (!world.getServer().isOnThread()) { throw new IllegalStateException("Create client projections on the server owner"); }
        this.world = world; this.limits = Objects.requireNonNull(limits);
    }
    private void check() { if (Thread.currentThread() != owner || closed) { throw new IllegalStateException("Projection queue belongs to its live owner"); } }
    public Optional<NativeCubeSnapshot> request(NativeCubeSnapshot source) { return request(source, dev.neptune.cubic.CubeRole.VISUAL); }
    public Optional<NativeCubeSnapshot> request(NativeCubeSnapshot source, dev.neptune.cubic.CubeRole role) {
        check(); java.util.Objects.requireNonNull(role);
        if (source.format() == NativeCubeSnapshot.FORMAT) { return Optional.of(source); }
        if (source.format() != NativeCubeSnapshot.BLOCK_ENTITY_FORMAT) { throw new IllegalArgumentException("Only private records enter the owner projection queue"); }
        var entry = jobs.get(source.position());
        if (entry != null && entry.source != source) { remove(source.position()); entry = null; }
        if (entry == null) {
            long charge = Math.addExact(Math.multiplyExact(2L, source.estimatedResidentBytes()), source.blockEntities().isEmpty() ? 0 : NativeCubeBlockEntityData.MAXIMUM_CUBE_BYTES);
            if (charge > limits.retainedBytes()) { throw new IllegalArgumentException("One projection exceeds its configured retained budget"); }
            if (role == dev.neptune.cubic.CubeRole.PHYSICS) {
                for (var key : List.copyOf(jobs.keySet())) {
                    if (jobs.size() < limits.maximumJobs() && charge <= limits.retainedBytes() - bytes) { break; }
                    if (!jobs.get(key).physics) { remove(key); }
                }
            }
            if (jobs.size() >= limits.maximumJobs() || charge > limits.retainedBytes() - bytes) { deferrals++; return Optional.empty(); }
            entry = new Entry(source, new NativeCubeClientProjection(world, source), charge);
            jobs.put(source.position(), entry); bytes += charge; peak = Math.max(peak, bytes); finish(entry);
        }
        if (role == dev.neptune.cubic.CubeRole.PHYSICS) { entry.physics = true; }
        return Optional.ofNullable(entry.result);
    }
    public void consumed(NativeCubeSnapshot source) {
        check(); var entry = jobs.get(source.position());
        if (entry != null && entry.source == source && entry.result != null) { entry.used = true; }
    }
    public void tick(Set<CubePosition> desired) throws IOException {
        check();
        for (var key : List.copyOf(jobs.keySet())) {
            var entry = jobs.get(key);
            if (!desired.contains(key) || entry.used) { remove(key); }
        }
        int budget = limits.entriesPerTick();
        var pending = jobs.values().stream().filter(entry -> entry.result == null)
            .sorted(java.util.Comparator.comparing(entry -> !entry.physics)).toList();
        while (budget > 0 && pending.stream().anyMatch(entry -> entry.result == null)) {
            for (var entry : pending) {
                if (entry.result != null || budget == 0) { continue; }
                int done = entry.job.step(1); budget -= done; projected += done; finish(entry);
            }
        }
    }
    private void finish(Entry entry) {
        if (entry.result != null) { return; }
        var result = entry.job.result();
        if (result.isPresent()) {
            entry.result = result.orElseThrow();
            long actual = Math.addExact(entry.source.estimatedResidentBytes(), entry.result.estimatedResidentBytes());
            if (actual > entry.charge) { throw new IllegalStateException("Public projection exceeded its conservative reservation"); }
            bytes -= entry.charge - actual; entry.charge = actual; completed++;
            entry.job.close();
        }
    }
    private void remove(CubePosition key) {
        var entry = jobs.remove(key); entry.job.close(); bytes -= entry.charge; retired++;
    }
    public Metrics metrics() { if (Thread.currentThread() != owner) { throw new IllegalStateException("Read projection metrics on their owner"); } return new Metrics(jobs.size(),bytes,peak,projected,completed,retired,deferrals); }
    @Override public void close() {
        if (Thread.currentThread() != owner) { throw new IllegalStateException("Close client projections on their owner"); }
        if (!closed) { for (var key : List.copyOf(jobs.keySet())) { remove(key); } closed = true; }
    }
}
