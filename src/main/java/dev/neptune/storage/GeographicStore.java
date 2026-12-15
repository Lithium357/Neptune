package dev.neptune.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import dev.neptune.compute.ComputeBackend;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class GeographicStore implements AutoCloseable {
    private static final int MAGIC = 0x4e505431;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path directory;
    private final GeographicPlan plan;
    private final ComputeBackend backend;
    private final GenerationSettings settings;
    private final MemoryBudget working;
    private final long cacheLimit;
    private final long storageLimit;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private final LinkedHashMap<TileKey, GeographicTile> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final ConcurrentHashMap<TileKey, CompletableFuture<GeographicTile>> inFlight = new ConcurrentHashMap<>();
    private final AtomicLong generated = new AtomicLong();
    private final AtomicLong loaded = new AtomicLong();
    private final AtomicLong hostNanoseconds = new AtomicLong();
    private final AtomicLong kernelNanoseconds = new AtomicLong();
    private final AtomicLong transferNanoseconds = new AtomicLong();
    private final AtomicLong peakDeviceBufferBytes = new AtomicLong();
    private long residentBytes;
    private long peakResidentBytes;
    private long storedBytes;
    private long pendingDiskBytes;
    private volatile boolean closed;

    public record Metrics(long generatedTiles, long loadedTiles, long residentBytes, long peakResidentBytes,
                          long peakWorkingReservationBytes, long storedBytes, long peakDeviceBufferBytes, double computeHostMilliseconds,
                          double kernelMilliseconds, double transferMilliseconds) {
    }

    public GeographicStore(Path directory, GeographicPlan plan, ComputeBackend backend) throws IOException {
        this.directory = directory;
        this.plan = plan;
        this.backend = backend;
        settings = plan.settings();
        cacheLimit = settings.cacheMiB() * 1048576L;
        storageLimit = Math.multiplyExact(settings.storageBudgetMiB(), 1048576L);
        working = new MemoryBudget(settings.workingMiB() * 1048576L);
        Files.createDirectories(directory);
        lockChannel = FileChannel.open(directory.resolve("dataset.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock acquired;
        try {
            acquired = lockChannel.tryLock();
            if (acquired == null) {
                throw new IOException("Geographic dataset is already open by another process");
            }
        } catch (IOException | RuntimeException exception) {
            lockChannel.close();
            throw exception;
        }
        lock = acquired;
        try {
            persistManifest();
            try (var files = Files.walk(directory)) {
                var iterator = files.filter(Files::isRegularFile).iterator();
                while (iterator.hasNext()) {
                    Path path = iterator.next();
                    storedBytes = Math.addExact(storedBytes, Files.size(path));
                }
            }
            if (storedBytes > storageLimit) {
                throw new IOException("Existing geographic data exceeds configured storage budget");
            }
        } catch (IOException | RuntimeException failure) {
            lock.release();
            lockChannel.close();
            throw failure;
        }
    }

    private void persistManifest() throws IOException {
        Path manifest = directory.resolve("manifest.json");
        if (Files.exists(manifest)) {
            if (Files.size(manifest) > 1048576) {
                throw new IOException("Geographic manifest exceeds maximum size");
            }
            try (var reader = Files.newBufferedReader(manifest)) {
                JsonObject saved = JSON.fromJson(reader, JsonObject.class);
                if (saved == null || !saved.has("fingerprint") || !saved.has("storageVersion")
                    || saved.get("storageVersion").getAsInt() != 1
                    || !saved.get("fingerprint").getAsString().equals(plan.fingerprint())) {
                    throw new IOException("Geographic seed/settings/algorithm differ from persisted dataset");
                }
            } catch (RuntimeException malformed) {
                throw new IOException("Invalid geographic manifest", malformed);
            }
            return;
        }
        JsonObject value = new JsonObject();
        value.addProperty("storageVersion", 1);
        value.addProperty("algorithmVersion", plan.algorithmVersion());
        if (settings.cubic()) { value.addProperty("reliefRevision", GeographicPlan.CUBIC_RELIEF_REVISION); }
        value.addProperty("fingerprint", plan.fingerprint());
        value.add("settings", JSON.toJsonTree(settings));
        value.add("packedGlobalPlan", JSON.toJsonTree(plan.packed()));
        value.add("fields", JSON.toJsonTree(GeoField.values()));
        Path temporary = directory.resolve("manifest.pending-" + UUID.randomUUID());
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                JSON.toJson(value, writer);
            }
            Files.move(temporary, manifest, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public GeographicTile tile(TileKey key) throws IOException {
        if (closed) {
            throw new IllegalStateException("Geographic store is closed");
        }
        long span = (long) settings.tileCells() * key.spacing();
        long originX = key.x() * span;
        long originZ = key.z() * span;
        if (originX > -settings.width() / 2L + settings.width() - 1 || originZ > -settings.length() / 2L + settings.length() - 1
            || originX + span < -settings.width() / 2L || originZ + span < -settings.length() / 2L) {
            throw new IllegalArgumentException("Requested tile is outside finite geographic world");
        }
        synchronized (cache) {
            GeographicTile cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
        }
        var future = new CompletableFuture<GeographicTile>();
        var existing = inFlight.putIfAbsent(key, future);
        if (existing != null) {
            try {
                return existing.join();
            } catch (CompletionException failure) {
                throw new IOException("Concurrent tile generation failed", failure.getCause());
            }
        }
        try {
            synchronized (cache) {
                GeographicTile cached = cache.get(key);
                if (cached != null) {
                    future.complete(cached);
                    return cached;
                }
            }
            long tileBytes = tileBytes();
            try (var reservation = working.reserve(tileBytes * 4 + 65536)) {
                Path file = path(key);
                GeographicTile tile;
                if (Files.exists(file)) {
                    tile = read(file, key);
                    loaded.incrementAndGet();
                } else {
                    int tileSpan = Math.multiplyExact(settings.tileCells(), key.spacing());
                    var request = new GridRequest(Math.multiplyExact(key.x(), tileSpan), Math.multiplyExact(key.z(), tileSpan),
                        key.spacing(), settings.tileCells() + 1, settings.tileCells() + 1);
                    var result = backend.geography(plan, request);
                    hostNanoseconds.addAndGet(Math.round(result.hostMilliseconds() * 1e6));
                    kernelNanoseconds.addAndGet(Math.round(result.kernelMilliseconds() * 1e6));
                    transferNanoseconds.addAndGet(Math.round((result.uploadMilliseconds() + result.downloadMilliseconds()) * 1e6));
                    peakDeviceBufferBytes.accumulateAndGet(result.deviceBytes(), Math::max);
                    tile = new GeographicTile(key, settings.tileCells(), result.values());
                    write(file, tile);
                    generated.incrementAndGet();
                }
                synchronized (cache) {
                    while (residentBytes + tile.bytes() > cacheLimit && !cache.isEmpty()) {
                        var iterator = cache.entrySet().iterator();
                        residentBytes -= iterator.next().getValue().bytes();
                        iterator.remove();
                    }
                    GeographicTile replaced = cache.put(key, tile);
                    residentBytes += tile.bytes() - (replaced == null ? 0 : replaced.bytes());
                    peakResidentBytes = Math.max(peakResidentBytes, residentBytes);
                }
                future.complete(tile);
                return tile;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("Geographic memory reservation interrupted", interrupted);
            }
        } catch (IOException | RuntimeException | Error failure) {
            future.completeExceptionally(failure);
            throw failure;
        } finally {
            inFlight.remove(key, future);
        }
    }

    public int sample(int x, int z, int spacing, GeoField field) throws IOException {
        int span = Math.multiplyExact(settings.tileCells(), spacing);
        var key = new TileKey(spacing, Math.floorDiv(x, span), Math.floorDiv(z, span));
        GeographicTile tile = tile(key);
        int localX = Math.floorMod(x, span);
        int localZ = Math.floorMod(z, span);
        int gridX = localX / spacing;
        int gridZ = localZ / spacing;
        int fractionX = localX % spacing;
        int fractionZ = localZ % spacing;
        if (!field.continuous()) {
            return tile.value(gridX + (fractionX * 2 >= spacing ? 1 : 0),
                gridZ + (fractionZ * 2 >= spacing ? 1 : 0), field);
        }
        long north = (long) tile.value(gridX, gridZ, field) * (spacing - fractionX)
            + (long) tile.value(gridX + 1, gridZ, field) * fractionX;
        long south = (long) tile.value(gridX, gridZ + 1, field) * (spacing - fractionX)
            + (long) tile.value(gridX + 1, gridZ + 1, field) * fractionX;
        return (int) ((north * (spacing - fractionZ) + south * fractionZ) / ((long) spacing * spacing));
    }

    public void initialize(int spacing) throws IOException {
        new TileKey(spacing, 0, 0);
        int span = Math.multiplyExact(settings.tileCells(), spacing);
        int firstX = Math.floorDiv(-settings.width() / 2, span);
        int firstZ = Math.floorDiv(-settings.length() / 2, span);
        int lastX = Math.floorDiv(-settings.width() / 2 + settings.width() - 1, span);
        int lastZ = Math.floorDiv(-settings.length() / 2 + settings.length() - 1, span);
        long tiles = (long) (lastX - firstX + 1) * (lastZ - firstZ + 1);
        if (tiles > storageLimit / (tileBytes() + 4096)) {
            throw new IOException("Requested full-resolution initialization exceeds conservative storage budget; use regional detail");
        }
        int workers = settings.workers();
        var executor = new ThreadPoolExecutor(workers, workers, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(workers * 2));
        var completion = new ExecutorCompletionService<TileKey>(executor);
        Set<Future<TileKey>> pending = new HashSet<>();
        try {
            for (int z = firstZ; z <= lastZ; z++) {
                for (int x = firstX; x <= lastX; x++) {
                    if (pending.size() >= workers * 2) {
                        Future<TileKey> done = completion.take();
                        pending.remove(done);
                        done.get();
                    }
                    TileKey key = new TileKey(spacing, x, z);
                    pending.add(completion.submit(() -> {
                        tile(key);
                        return key;
                    }));
                }
            }
            while (!pending.isEmpty()) {
                Future<TileKey> done = completion.take();
                pending.remove(done);
                done.get();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Geographic initialization interrupted", interrupted);
        } catch (ExecutionException failure) {
            throw new IOException("Geographic initialization failed", failure.getCause());
        } finally {
            executor.shutdownNow();
            boolean interrupted = Thread.interrupted();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            boolean stopped = false;
            try {
                while (!stopped && System.nanoTime() < deadline) {
                    try {
                        stopped = executor.awaitTermination(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                    } catch (InterruptedException ignored) {
                        interrupted = true;
                    }
                }
                if (!stopped) {
                    throw new IOException("Geographic workers did not stop within 60 seconds");
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private Path path(TileKey key) {
        return directory.resolve("resolution-" + key.spacing()).resolve(key.x() + "_" + key.z() + ".ngt");
    }

    private long tileBytes() {
        return (long) (settings.tileCells() + 1) * (settings.tileCells() + 1) * GeoField.COUNT * 4;
    }

    private GeographicTile read(Path file, TileKey expected) throws IOException {
        try (var input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (input.readInt() != MAGIC || input.readInt() != 1 || !input.readUTF().equals(plan.fingerprint())
                || input.readInt() != expected.spacing() || input.readInt() != expected.x() || input.readInt() != expected.z()
                || input.readInt() != settings.tileCells() || input.readInt() != GeoField.COUNT) {
                throw new IOException("Incompatible geographic tile header: " + file);
            }
            int[] values = new int[Math.toIntExact(tileBytes() / 4)];
            for (int index = 0; index < values.length; index++) {
                values[index] = input.readInt();
            }
            if (input.read() != -1) {
                throw new IOException("Geographic tile has trailing data");
            }
            return new GeographicTile(expected, settings.tileCells(), values);
        }
    }

    private void write(Path file, GeographicTile tile) throws IOException {
        long reservation = tile.bytes() + 4096;
        synchronized (this) {
            if (storedBytes + pendingDiskBytes > storageLimit - reservation) {
                throw new IOException("Geographic storage budget exhausted");
            }
            pendingDiskBytes += reservation;
        }
        Path temporary = file.resolveSibling(file.getFileName() + ".pending-" + UUID.randomUUID());
        try {
            Files.createDirectories(file.getParent());
            try (var output = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(temporary))))) {
                output.writeInt(MAGIC);
                output.writeInt(1);
                output.writeUTF(plan.fingerprint());
                output.writeInt(tile.key().spacing());
                output.writeInt(tile.key().x());
                output.writeInt(tile.key().z());
                output.writeInt(tile.cells());
                output.writeInt(GeoField.COUNT);
                for (int index = 0; index < tile.elements(); index++) {
                    output.writeInt(tile.rawValue(index));
                }
            }
            long size = Files.size(temporary);
            if (size > reservation) {
                throw new IOException("Compressed geographic tile exceeded conservative disk reservation");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
            synchronized (this) {
                storedBytes += size;
            }
        } finally {
            synchronized (this) {
                pendingDiskBytes -= reservation;
            }
            Files.deleteIfExists(temporary);
        }
    }

    public Metrics metrics() {
        synchronized (cache) {
            synchronized (this) {
                return new Metrics(generated.get(), loaded.get(), residentBytes, peakResidentBytes, working.peak(), storedBytes, peakDeviceBufferBytes.get(),
                    hostNanoseconds.get() / 1e6, kernelNanoseconds.get() / 1e6, transferNanoseconds.get() / 1e6);
            }
        }
    }

    @Override
    public void close() throws IOException {
        if (!inFlight.isEmpty()) {
            throw new IllegalStateException("Cannot close geographic storage with active generation");
        }
        if (!closed) {
            closed = true;
            try {
                lock.release();
            } finally {
                lockChannel.close();
            }
            synchronized (cache) {
                cache.clear();
                residentBytes = 0;
            }
        }
    }
}
