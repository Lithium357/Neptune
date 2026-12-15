package dev.neptune.landscape;

import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeResult;
import dev.neptune.erosion.ErosionRequest;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GridRequest;
import dev.neptune.storage.MemoryBudget;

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
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Blocking bounded store: callers run it on generation/compute workers, never game main threads. */
public final class RegionalTerrainStore implements AutoCloseable {
    public static final int VERSION = 2;
    private static final int MAGIC = 0x4e505231;
    private final Path directory;
    private final LandscapeDataset landscape;
    private final RegionalSettings settings;
    private final ComputeBackend backend;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private final MemoryBudget working;
    private final LinkedHashMap<Long, RegionalTerrainTile> cache = new LinkedHashMap<>(16, 0.75f, true);
    private long resident;
    private long peakResident;
    private long stored;
    private long generated;
    private long loaded;
    private long peakDevice;
    private double hostMilliseconds;
    private double kernelMilliseconds;
    private double transferMilliseconds;
    private boolean closed;

    public record Metrics(long generatedTiles, long loadedTiles, long residentBytes, long peakResidentBytes,
                          long storedBytes, long peakWorkingBytes, long peakDeviceBytes,
                          double hostMilliseconds, double kernelMilliseconds, double transferMilliseconds) { }

    public RegionalTerrainStore(Path directory, LandscapeDataset landscape, RegionalSettings settings, ComputeBackend backend) throws IOException {
        this.directory = directory;
        this.landscape = landscape;
        this.settings = settings;
        this.backend = backend;
        working = new MemoryBudget(landscape.plan().settings().workingMiB() * 1048576L);
        if ((long) settings.cacheMiB() + landscape.plan().settings().cacheMiB()
            + landscape.plan().settings().workingMiB() + 256 > landscape.plan().settings().systemBudgetMiB()) {
            throw new IllegalArgumentException("Regional cache exceeds configured system planning budget");
        }
        Files.createDirectories(directory);
        lockChannel = FileChannel.open(directory.resolve("regional.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            lock = lockChannel.tryLock();
            if (lock == null) { throw new IOException("Regional dataset is already open"); }
        } catch (IOException | RuntimeException failure) {
            lockChannel.close();
            throw failure;
        }
        try {
            Path manifest = directory.resolve("manifest.npr");
            if (Files.exists(manifest)) {
                try (var input = new DataInputStream(Files.newInputStream(manifest))) {
                    verifyHeader(input);
                    if (input.read() != -1) { throw new IOException("Trailing regional manifest data"); }
                }
            } else {
                Path temporary = temporary(manifest);
                try {
                    try (var output = new DataOutputStream(Files.newOutputStream(temporary))) { writeHeader(output); }
                    Files.move(temporary, manifest, StandardCopyOption.ATOMIC_MOVE);
                } finally { Files.deleteIfExists(temporary); }
            }
            try (var paths = Files.walk(directory)) {
                var files = paths.filter(Files::isRegularFile).iterator();
                while (files.hasNext()) { stored = Math.addExact(stored, Files.size(files.next())); }
            }
            if (stored > storageLimit()) { throw new IOException("Existing regional dataset exceeds disk budget"); }
        } catch (IOException | RuntimeException failure) {
            lock.release();
            lockChannel.close();
            throw failure;
        }
    }

    public synchronized RegionalTerrainTile tile(int x, int z) throws IOException {
        if (closed) { throw new IllegalStateException("Regional store is closed"); }
        long key = (long) x << 32 | Integer.toUnsignedLong(z);
        var cached = cache.get(key);
        if (cached != null) { return cached; }
        Path file = directory.resolve("r" + settings.spacing() + "_" + x + "_" + z + ".bin.gz");
        int side = settings.tileCells() + 1;
        long payloadBytes = (long) side * side * 4;
        long requestBytes = (long) settings.sideWithHalo() * settings.sideWithHalo() * 192 + payloadBytes;
        RegionalTerrainTile tile;
        try (var lease = working.reserve(requestBytes)) {
            if (Files.exists(file)) {
                tile = read(file, x, z);
                loaded++;
            } else {
                if (stored + payloadBytes + 512 > storageLimit()) { throw new IOException("Regional tile exceeds disk budget"); }
                tile = generate(x, z);
                write(file, tile);
                stored += Files.size(file);
                generated++;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Regional generation interrupted", interrupted);
        }
        while (!cache.isEmpty() && resident + tile.bytes() > settings.cacheMiB() * 1048576L) {
            var oldest = cache.entrySet().iterator();
            resident -= oldest.next().getValue().bytes();
            oldest.remove();
        }
        cache.put(key, tile);
        resident += tile.bytes();
        peakResident = Math.max(peakResident, resident);
        return tile;
    }

    public LandscapeDataset.Sample refine(int x, int z, LandscapeDataset.Sample base) throws IOException {
        if (!landscape.plan().settings().contains(x, z)) { throw new IllegalArgumentException("Outside finite terrain"); }
        var tile = tile(Math.floorDiv(x, settings.span()), Math.floorDiv(z, settings.span()));
        int delta = tile.interpolate(x, z);
        var bounds = landscape.plan().settings();
        return base.erodedBy(delta, bounds.seaLevel(), bounds.minY(), bounds.maximumY(), bounds.maximumTerrainY());
    }

    private RegionalTerrainTile generate(int tileX, int tileZ) {
        int side = settings.sideWithHalo();
        int originX = Math.subtractExact(Math.multiplyExact(tileX, settings.span()), settings.halo() * settings.spacing());
        int originZ = Math.subtractExact(Math.multiplyExact(tileZ, settings.span()), settings.halo() * settings.spacing());
        var geography = backend.geography(landscape.plan(), new GridRequest(originX, originZ, settings.spacing(), side, side));
        record(geography);
        int[] elevation = new int[side * side];
        int[] water = new int[elevation.length];
        int[] geographic = new int[GeoField.COUNT];
        for (int cell = 0; cell < elevation.length; cell++) {
            System.arraycopy(geography.values(), cell * GeoField.COUNT, geographic, 0, GeoField.COUNT);
            var sample = landscape.sample(originX + cell % side * settings.spacing(), originZ + cell / side * settings.spacing(), geographic);
            elevation[cell] = sample.elevation();
            water[cell] = sample.waterLevel();
        }
        var bounds = landscape.plan().settings();
        var request = bounds.cubic()
            ? new ErosionRequest(elevation, water, side, side, settings.spacing(), settings.erosionPasses(), bounds.seaLevel(), bounds.minY(), bounds.maximumY())
            : new ErosionRequest(elevation, water, side, side, settings.spacing(), settings.erosionPasses(), bounds.seaLevel());
        var erosion = backend.thermal(request);
        record(erosion);
        int[] delta = new int[(settings.tileCells() + 1) * (settings.tileCells() + 1)];
        for (int z = 0; z <= settings.tileCells(); z++) {
            for (int x = 0; x <= settings.tileCells(); x++) {
                int from = (z + settings.halo()) * side + x + settings.halo();
                delta[z * (settings.tileCells() + 1) + x] = erosion.values()[from] - elevation[from];
            }
        }
        return new RegionalTerrainTile(tileX, tileZ, settings, delta);
    }

    private void record(ComputeResult result) {
        hostMilliseconds += result.hostMilliseconds();
        kernelMilliseconds += result.kernelMilliseconds();
        transferMilliseconds += result.uploadMilliseconds() + result.downloadMilliseconds();
        peakDevice = Math.max(peakDevice, result.deviceBytes());
    }

    private void writeHeader(DataOutputStream output) throws IOException {
        output.writeInt(MAGIC);
        output.writeInt(VERSION);
        output.writeUTF(landscape.plan().fingerprint());
        output.writeInt(LandscapeDataset.VERSION);
        output.writeInt(landscape.spacing());
        output.writeInt(settings.spacing());
        output.writeInt(settings.tileCells());
        output.writeInt(settings.erosionPasses());
    }

    private void verifyHeader(DataInputStream input) throws IOException {
        if (input.readInt() != MAGIC || input.readInt() != VERSION || !input.readUTF().equals(landscape.plan().fingerprint())
            || input.readInt() != LandscapeDataset.VERSION || input.readInt() != landscape.spacing()
            || input.readInt() != settings.spacing() || input.readInt() != settings.tileCells() || input.readInt() != settings.erosionPasses()) {
            throw new IOException("Regional seed/settings/algorithm do not match");
        }
    }

    private RegionalTerrainTile read(Path file, int x, int z) throws IOException {
        try (var input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            verifyHeader(input);
            if (input.readInt() != x || input.readInt() != z) { throw new IOException("Regional tile coordinates do not match"); }
            int[] delta = new int[(settings.tileCells() + 1) * (settings.tileCells() + 1)];
            for (int index = 0; index < delta.length; index++) {
                delta[index] = input.readInt();
                if (Math.abs((long) delta[index]) > 8192) { throw new IOException("Invalid regional delta"); }
            }
            if (input.read() != -1) { throw new IOException("Trailing regional tile data"); }
            return new RegionalTerrainTile(x, z, settings, delta);
        }
    }

    private void write(Path file, RegionalTerrainTile tile) throws IOException {
        Path temporary = temporary(file);
        try {
            try (var output = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(temporary))))) {
                writeHeader(output);
                output.writeInt(tile.tileX());
                output.writeInt(tile.tileZ());
                for (int delta : tile.payload()) { output.writeInt(delta); }
            }
            if (stored + Files.size(temporary) > storageLimit()) { throw new IOException("Regional disk budget exhausted"); }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temporary); }
    }

    private long storageLimit() { return landscape.plan().settings().storageBudgetMiB() * 1048576L; }
    private static Path temporary(Path file) { return file.resolveSibling(file.getFileName() + ".pending-" + UUID.randomUUID()); }

    public synchronized Metrics metrics() {
        return new Metrics(generated, loaded, resident, peakResident, stored, working.peak(), peakDevice,
            hostMilliseconds, kernelMilliseconds, transferMilliseconds);
    }
    public RegionalSettings settings() { return settings; }

    @Override
    public synchronized void close() throws IOException {
        if (!closed) {
            closed = true;
            cache.clear();
            resident = 0;
            try { lock.release(); } finally { lockChannel.close(); }
        }
    }
}
