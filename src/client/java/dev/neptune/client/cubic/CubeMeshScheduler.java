package dev.neptune.client.cubic;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeMeshingSettings;
import dev.neptune.cubic.CubeInterestWindow;
import dev.neptune.cubic.CubePosition;
import dev.neptune.storage.MemoryBudget;
import dev.neptune.lighting.CubeLightEngine;
import dev.neptune.lighting.CubeLightEnvelope;
import dev.neptune.world.cubic.NativeCubeLightInput;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Direction;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Bounded, explicitly activated native mesh cache. No world or GPU calls run on its build workers. */
public final class CubeMeshScheduler {
    private static CubeMeshingSettings settings;
    private static ThreadPoolExecutor workers;
    private static MemoryBudget cpu;
    private static final AtomicInteger claims = new AtomicInteger();
    private static final AtomicInteger peakClaims = new AtomicInteger();
    private static CubeMeshScheduler active;
    private static boolean initialized;
    /** Owner-thread, resident-only exterior capture; empty means unknown. Invalidate affected cubes when exterior data changes. */
    @FunctionalInterface public interface LightBoundaries { Optional<CubeLightEngine.Boundary> capture(CubeLightEngine.Bounds bounds); }
    @FunctionalInterface public interface LightExteriors { Optional<CubeLightEnvelope.Exterior> capture(CubeLightEngine.Bounds bounds); }
    private record Input(dev.neptune.cubic.CubeWorldDefinition definition, Map<CubePosition, NativeCubeSnapshot> snapshots, float[] shade,
                         CubeRenderRegion.LightSource light, NativeCubeLightInput.Prepared computedLight,
                         NativeCubeLightInput.PreparedCertified certifiedLight, CubeNativeMesh.BuildContext context) { }
    private record LightTiming(long captureNanos, long solveNanos) { }
    private record Completed(Job job, CubeNativeMesh mesh, Throwable error, long nanos, LightTiming lighting, boolean uncertain) { }
    public record Metrics(int candidates, int cached, int gpuMeshes, int jobs, int globalClaims, int peakGlobalClaims, int ready,
                          long buildCpuBytes, long peakBuildCpuBytes, long gpuBytes, long submitted, long published, long empty,
                          long airSkipped, long stale, long missingHalo, long maximumBuildNanos, long maximumUploadNanos,
                          long missingLight, long computedLightBuilds, long maximumLightCaptureNanos, long maximumLightSolveNanos,
                          long certifiedLightBuilds, long uncertainLightBuilds, int deferredLight, String failure) { }
    private final long session;
    private final CubeRenderRegion.LightSource light;
    private final LightBoundaries lightBoundaries;
    private final LightExteriors lightExteriors;
    private final MemoryBudget gpu;
    private final Map<CubePosition, Long> wanted = new HashMap<>(), cached = new HashMap<>();
    private final Map<CubePosition, Long> deferredLight = new HashMap<>();
    private final Map<CubePosition, Job> jobs = new HashMap<>();
    private final Object handoff = new Object();
    private final ArrayDeque<Completed> ready = new ArrayDeque<>();
    private List<CubePosition> order = List.of();
    private CubePosition center;
    private int horizontal, vertical, cursor;
    private long serial, epoch, submitted, published, empty, airSkipped, stale, missingHalo, maximumBuildNanos, maximumUploadNanos;
    private long missingLight, computedLightBuilds, maximumLightCaptureNanos, maximumLightSolveNanos;
    private long certifiedLightBuilds, uncertainLightBuilds;
    private CubeNativeMesh.BuildContext context;
    private volatile boolean stopped;
    private boolean following;
    private Throwable failure;
    private final AtomicLong workerDiscards = new AtomicLong();

    public static void initialize(CubeMeshingSettings configuration) {
        if (initialized) { throw new IllegalStateException("Cube mesh workers already initialized"); }
        initialized = true; settings = configuration; cpu = new MemoryBudget(settings.buildCpuBytes());
        workers = new ThreadPoolExecutor(settings.workers(), settings.workers(), 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(settings.pendingJobs()), task -> { var thread = new Thread(task, "neptune-cube-mesh"); thread.setDaemon(true); return thread; },
            new ThreadPoolExecutor.AbortPolicy());
        ClientTickEvents.END_CLIENT_TICK.register(client -> { if (active != null) { active.tick(client); } });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            reset(); for (var task : workers.shutdownNow()) { ((Job) task).cancel(); }
        });
    }
    /** Light source must be immutable/thread-safe and must not access Minecraft worlds or GPU state. */
    public static CubeMeshScheduler activate(CubeRenderRegion.LightSource light) {
        RenderSystem.assertOnRenderThread(); reset();
        if (!initialized || !ClientCubeStreams.state().active()) { throw new IllegalStateException("A live cube session is required for mesh activation"); }
        active = new CubeMeshScheduler(java.util.Objects.requireNonNull(light), null, null); return active;
    }
    /** Solves native optics and light on existing bounded mesh workers, before block/fluid meshing. */
    public static CubeMeshScheduler activateComputed(LightBoundaries boundaries) {
        RenderSystem.assertOnRenderThread(); reset();
        if (!initialized || !ClientCubeStreams.state().active()) { throw new IllegalStateException("A live cube session is required for mesh activation"); }
        active = new CubeMeshScheduler(null, java.util.Objects.requireNonNull(boundaries), null); return active;
    }
    /** Publishes only an interior proven independent of the supplied exterior uncertainty. Invalidate on new exterior knowledge. */
    public static CubeMeshScheduler activateCertified(LightExteriors exterior) {
        RenderSystem.assertOnRenderThread(); reset();
        if (!initialized || !ClientCubeStreams.state().active()) { throw new IllegalStateException("A live cube session is required for mesh activation"); }
        active = new CubeMeshScheduler(null, null, java.util.Objects.requireNonNull(exterior)); return active;
    }
    private CubeMeshScheduler(CubeRenderRegion.LightSource light, LightBoundaries boundaries, LightExteriors exterior) {
        session = ClientCubeStreams.state().session(); this.light = light; lightBoundaries = boundaries; lightExteriors = exterior;
        gpu = new MemoryBudget(settings.gpuBytes()); epoch = CubeSceneRenderer.resourceEpoch(); context = CubeNativeMesh.context();
    }
    /** Explicit world-controller view center; it does not teleport players or silently change distances. */
    public void move(CubePosition next, int horizontalDistance, int verticalDistance) {
        RenderSystem.assertOnRenderThread();
        if (stopped) { throw new IllegalStateException("Cube mesh scheduler stopped"); }
        var planned = CubeInterestWindow.around(ClientCubeStreams.state().definition(), next, horizontalDistance, verticalDistance,
            NeptuneMod.configuration().cubeInterest().maximumTrackedCubes());
        if (next.equals(center) && horizontal == horizontalDistance && vertical == verticalDistance) { return; }
        center = next; horizontal = horizontalDistance; vertical = verticalDistance; order = planned; cursor = 0;
        Set<CubePosition> desired = new HashSet<>(planned);
        for (var key : List.copyOf(wanted.keySet())) {
            if (!desired.contains(key)) { wanted.remove(key); cached.remove(key); deferredLight.remove(key); CubeSceneRenderer.remove(key); var job = jobs.get(key); if (job != null) { job.cancel(); } }
        }
        for (var key : planned) { wanted.putIfAbsent(key, ++serial); }
    }
    public void followPlayer(boolean enabled) {
        RenderSystem.assertOnRenderThread();
        if (stopped || center == null) { throw new IllegalStateException("Initialize a live mesh window before following its player"); }
        following = enabled;
    }
    public static void changed(CubePosition position) {
        RenderSystem.assertOnRenderThread();
        CubeSceneRenderer.invalidate(position);
        if (active == null) { return; }
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    long px = (long) position.x() + x, py = (long) position.y() + y, pz = (long) position.z() + z;
                    if (px < Integer.MIN_VALUE / 16 || px > Integer.MAX_VALUE / 16 || py < Integer.MIN_VALUE / 16 || py > Integer.MAX_VALUE / 16 || pz < Integer.MIN_VALUE / 16 || pz > Integer.MAX_VALUE / 16) { continue; }
                    active.invalidate(new CubePosition((int) px, (int) py, (int) pz));
                }
            }
        }
    }
    /** A sky ray supports every vertical mesh in its horizontal optical halo. */
    public static void skyChanged(int x, int z) {
        RenderSystem.assertOnRenderThread();
        CubeSceneRenderer.invalidateSky(x, z);
        if (active == null) { return; }
        for (var key : active.wanted.keySet()) {
            if (Math.abs((long) key.x() - x) <= 1 && Math.abs((long) key.z() - z) <= 1) { active.invalidate(key); }
        }
    }
    private void invalidate(CubePosition key) {
        if (!wanted.containsKey(key)) { return; }
        wanted.put(key, ++serial); cached.remove(key); deferredLight.remove(key);
        var job = jobs.get(key); if (job != null) { job.cancel(); }
    }
    private void tick(MinecraftClient client) {
        RenderSystem.assertOnRenderThread();
        if (stopped) { return; }
        try {
            if (!ClientCubeStreams.state().active() || ClientCubeStreams.state().session() != session) { stop(); return; }
            if (following && client.player != null) {
                var position = client.player.getBlockPos();
                var next = CubePosition.fromBlock(position.getX(), position.getY(), position.getZ());
                if (ClientCubeStreams.state().definition().contains(next)) { move(next, horizontal, vertical); }
            }
            if (epoch != CubeSceneRenderer.resourceEpoch()) {
                epoch = CubeSceneRenderer.resourceEpoch(); context = null; CubeSceneRenderer.clear(); cached.clear();
                for (var key : order) { invalidate(key); }
            }
            jobs.entrySet().removeIf(entry -> entry.getValue().done);
            long started = System.nanoTime();
            for (int handled = 0; handled < settings.uploadsPerTick(); handled++) {
                if (handled > 0 && System.nanoTime() - started >= settings.uploadBudgetNanos()) { break; }
                Completed completed;
                synchronized (handoff) {
                    var first = ready.peekFirst();
                    if (first != null && client.getOverlay() != null && !first.job().cancelled && first.job().epoch == epoch
                        && java.util.Objects.equals(wanted.get(first.job().key), first.job().version)) { break; }
                    completed = ready.pollFirst();
                }
                if (completed == null) { break; }
                try {
                    var job = completed.job();
                    if (job.cancelled || !java.util.Objects.equals(wanted.get(job.key), job.version) || job.epoch != epoch) { stale++; continue; }
                    if (completed.error() instanceof Error fatal) { throw fatal; }
                    if (completed.error() != null) { throw new java.util.concurrent.CompletionException(completed.error()); }
                    maximumBuildNanos = Math.max(maximumBuildNanos, completed.nanos());
                    if (completed.lighting() != null) {
                        computedLightBuilds++;
                        maximumLightCaptureNanos = Math.max(maximumLightCaptureNanos, completed.lighting().captureNanos());
                        maximumLightSolveNanos = Math.max(maximumLightSolveNanos, completed.lighting().solveNanos());
                    }
                    if (completed.uncertain()) { uncertainLightBuilds++; deferredLight.put(job.key, job.version); continue; }
                    if (job.certified) { certifiedLightBuilds++; }
                    if (completed.mesh().metrics().vertices() == 0) { CubeSceneRenderer.remove(job.key); empty++; }
                    else {
                        long uploadStarted = System.nanoTime();
                        var uploaded = new CubeGpuMesh(completed.mesh(), gpu, client.gameRenderer.getCamera().getCameraPos());
                        try { CubeSceneRenderer.upsert(uploaded); }
                        catch (RuntimeException | Error problem) { uploaded.close(); throw problem; }
                        maximumUploadNanos = Math.max(maximumUploadNanos, System.nanoTime() - uploadStarted); published++;
                    }
                    cached.put(job.key, job.version);
                } finally { completed.job().dispose(completed.mesh()); }
            }
            if (client.world == null || client.getOverlay() != null || order.isEmpty()) { return; }
            if (context == null) { context = CubeNativeMesh.context(); }
            int scans = Math.min(settings.scansPerTick(), order.size());
            for (int scan = 0; scan < scans && claims.get() < settings.pendingJobs(); scan++) {
                var key = order.get(cursor); cursor = (cursor + 1) % order.size();
                long version = wanted.get(key);
                if (java.util.Objects.equals(cached.get(key), version) || java.util.Objects.equals(deferredLight.get(key), version) || jobs.containsKey(key)) { continue; }
                var centerSnapshot = ClientCubeStreams.state().get(key);
                if (centerSnapshot.isPresent() && centerSnapshot.orElseThrow().isEmpty()) {
                    CubeSceneRenderer.remove(key); cached.put(key, version); empty++; airSkipped++; continue;
                }
                var snapshots = new HashMap<CubePosition, NativeCubeSnapshot>();
                boolean complete = true; long bytes = settings.workingBytesPerJob();
                for (var support : CubeInterestWindow.around(ClientCubeStreams.state().definition(), key, 1, 1, 27)) {
                    var snapshot = ClientCubeStreams.state().get(support);
                    if (snapshot.isEmpty()) { complete = false; break; }
                    snapshots.put(support, snapshot.get()); bytes = Math.addExact(bytes, snapshot.get().estimatedResidentBytes());
                }
                if (!complete) { missingHalo++; continue; }
                var reservation = cpu.tryReserve(bytes);
                if (reservation.isEmpty()) { break; }
                Input input;
                try {
                    float[] shade = new float[Direction.values().length];
                    for (var direction : Direction.values()) { shade[direction.ordinal()] = client.world.getBrightness(direction, true); }
                    NativeCubeLightInput.Prepared computedLight = null;
                    NativeCubeLightInput.PreparedCertified certifiedLight = null;
                    if (lightBoundaries != null) {
                        var bounds = new CubeLightEngine.Bounds(Math.subtractExact(key.minBlockX(), 1), Math.subtractExact(key.minBlockY(), 1),
                            Math.subtractExact(key.minBlockZ(), 1), 18, 18, 18);
                        var boundary = java.util.Objects.requireNonNull(lightBoundaries.capture(bounds), "Missing Optional light boundary result");
                        if (boundary.isEmpty()) { missingLight++; reservation.get().close(); continue; }
                        computedLight = NativeCubeLightInput.prepare(ClientCubeStreams.state().definition(), bounds, snapshots, boundary.get(), version, bytes);
                    } else if (lightExteriors != null) {
                        var bounds = new CubeLightEngine.Bounds(Math.subtractExact(key.minBlockX(), 15), Math.subtractExact(key.minBlockY(), 15),
                            Math.subtractExact(key.minBlockZ(), 15), 46, 46, 46);
                        var core = new CubeLightEngine.Bounds(Math.subtractExact(key.minBlockX(), 1), Math.subtractExact(key.minBlockY(), 1),
                            Math.subtractExact(key.minBlockZ(), 1), 18, 18, 18);
                        var exterior = java.util.Objects.requireNonNull(lightExteriors.capture(bounds), "Missing Optional exterior interval");
                        if (exterior.isEmpty()) { missingLight++; reservation.get().close(); continue; }
                        certifiedLight = NativeCubeLightInput.prepareCertified(ClientCubeStreams.state().definition(), bounds, core, snapshots, exterior.get(), version, bytes);
                    }
                    input = new Input(ClientCubeStreams.state().definition(), Map.copyOf(snapshots), shade, light, computedLight, certifiedLight, context);
                } catch (RuntimeException | Error problem) { reservation.get().close(); throw problem; }
                var job = new Job(this, key, version, epoch, input, reservation.get());
                jobs.put(key, job); peakClaims.accumulateAndGet(claims.incrementAndGet(), Math::max);
                try { workers.execute(job); submitted++; }
                catch (RuntimeException rejected) { jobs.remove(key); job.cancel(); throw rejected; }
            }
        } catch (RuntimeException | Error problem) {
            failure = problem; NeptuneMod.LOGGER.error("Independent cube mesh scheduling failed", problem); stop();
            if (problem instanceof Error fatal) { throw fatal; }
        }
    }
    private static final class Job implements Runnable {
        private record BuildResult(CubeNativeMesh mesh, Throwable error, LightTiming lighting, boolean uncertain) { }
        private final CubeMeshScheduler owner;
        private final CubePosition key;
        private final long version, epoch;
        private final boolean certified;
        private final MemoryBudget.Lease reservation;
        private final AtomicBoolean released = new AtomicBoolean();
        private Input input;
        private boolean running;
        private volatile boolean cancelled, done;
        Job(CubeMeshScheduler owner, CubePosition key, long version, long epoch, Input input, MemoryBudget.Lease reservation) {
            this.owner = owner; this.key = key; this.version = version; this.epoch = epoch; this.input = input; this.reservation = reservation;
            certified = input.certifiedLight() != null;
        }
        synchronized void cancel() {
            cancelled = true;
            if (!running) { input = null; workers.remove(this); release(); }
        }
        @Override public void run() {
            Input captured;
            synchronized (this) { if (cancelled) { return; } running = true; captured = input; input = null; }
            CubeNativeMesh result = null; Throwable error = null; long started = System.nanoTime();
            var built = build(captured); result = built.mesh(); error = built.error();
            captured = null;
            synchronized (owner.handoff) {
                if (!owner.stopped && !cancelled) { owner.ready.addLast(new Completed(this, result, error, System.nanoTime() - started, built.lighting(), built.uncertain())); return; }
            }
            dispose(result);
            owner.workerDiscards.incrementAndGet();
            if (error instanceof Error fatal) { throw fatal; }
        }
        private BuildResult build(Input captured) {
            try {
                var lightSource = captured.light(); LightTiming lighting = null;
                if (captured.computedLight() != null) {
                    var solved = captured.computedLight().solve();
                    lightSource = CubeRenderRegion.lightField(solved.field());
                    lighting = new LightTiming(solved.captureNanos(), solved.field().metrics().elapsedNanos());
                } else if (captured.certifiedLight() != null) {
                    var solved = captured.certifiedLight().solve();
                    lighting = new LightTiming(solved.captureNanos(), solved.result().elapsedNanos());
                    if (solved.result().field().isEmpty()) { return new BuildResult(null, null, lighting, true); }
                    lightSource = CubeRenderRegion.lightField(solved.result().field().orElseThrow());
                }
                var region = CubeRenderRegion.capture(captured.definition(), key, support -> Optional.ofNullable(captured.snapshots().get(support)), lightSource, captured.shade());
                return new BuildResult(CubeNativeMesh.build(region, new CubeNativeMesh.Limits(settings.layerBytes(), settings.vertexBytes()), captured.context()), null, lighting, false);
            } catch (Throwable problem) { return new BuildResult(null, problem, null, false); }
        }
        void dispose(CubeNativeMesh mesh) { try { if (mesh != null) { mesh.close(); } } finally { release(); } }
        private void release() { if (released.compareAndSet(false, true)) { reservation.close(); claims.decrementAndGet(); done = true; } }
    }
    public Metrics metrics() {
        RenderSystem.assertOnRenderThread(); int count;
        synchronized (handoff) { count = ready.size(); }
        return new Metrics(wanted.size(), cached.size(), CubeSceneRenderer.meshes(), jobs.size(), claims.get(), peakClaims.get(), count,
            cpu.reserved(), cpu.peak(), gpu.reserved(), submitted, published, empty, airSkipped, stale + workerDiscards.get(), missingHalo, maximumBuildNanos, maximumUploadNanos,
            missingLight, computedLightBuilds, maximumLightCaptureNanos, maximumLightSolveNanos,
            certifiedLightBuilds, uncertainLightBuilds, deferredLight.size(), failure == null ? "" : failure.toString());
    }
    public void stop() {
        RenderSystem.assertOnRenderThread();
        if (stopped) { return; }
        synchronized (handoff) { stopped = true; while (!ready.isEmpty()) { var completed = ready.removeFirst(); completed.job().dispose(completed.mesh()); } }
        for (var job : jobs.values()) { job.cancel(); }
        jobs.clear(); wanted.clear(); cached.clear(); deferredLight.clear(); order = List.of(); CubeSceneRenderer.clear();
    }
    public static void reset() { RenderSystem.assertOnRenderThread(); if (active != null) { active.stop(); active = null; } }
}
