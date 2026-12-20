package dev.neptune.cubic;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Independently replaceable bounded cube records. No column index, cache or generation prerequisite.
 * This first envelope stores opaque versioned palette payloads; it is not a complete gameplay save.
 */
public final class CubeFileStore implements AutoCloseable {
    private static final int MAGIC = 0x4e435542;
    private static final int FORMAT = 1;
    private static final int HEADER_BYTES = 32;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private record Manifest(int format, int cubeSize, CubeWorldDefinition definition, String payloadIdentity) { }
    public record Metrics(long cubeCount, long storedBytes, long accountedDiskBytes) { }

    private final Path directory;
    private final CubeWorldDefinition definition;
    private final long maximumDiskBytes;
    private final int maximumPayloadBytes;
    private final String payloadIdentity;
    private final long allocationUnitBytes;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private long cubeCount;
    private long storedBytes;
    private long accountedDiskBytes;
    private boolean closed;

    public CubeFileStore(Path directory, CubeWorldDefinition definition, long maximumDiskBytes,
                         int maximumPayloadBytes) throws IOException {
        this(directory, definition, maximumDiskBytes, maximumPayloadBytes, null);
    }
    /** A payload identity selects manifest v2; legacy v1 bytes and record envelopes are unchanged. */
    public CubeFileStore(Path directory, CubeWorldDefinition definition, long maximumDiskBytes,
                         int maximumPayloadBytes, String payloadIdentity) throws IOException {
        if (maximumDiskBytes < 1 || maximumPayloadBytes < 1 || maximumPayloadBytes > 8 * 1024 * 1024) {
            throw new IllegalArgumentException("Invalid cube storage budgets");
        }
        if (payloadIdentity != null && (payloadIdentity.isBlank() || payloadIdentity.length() > 128)) {
            throw new IllegalArgumentException("Invalid cube payload identity");
        }
        this.directory = directory.toAbsolutePath().normalize();
        this.definition = java.util.Objects.requireNonNull(definition);
        this.maximumDiskBytes = maximumDiskBytes;
        this.maximumPayloadBytes = maximumPayloadBytes;
        this.payloadIdentity = payloadIdentity;
        Files.createDirectories(this.directory);
        if (Files.isSymbolicLink(this.directory)) { throw new IOException("Cube root cannot be a symbolic link"); }
        try {
            allocationUnitBytes = Math.max(4096, Files.getFileStore(this.directory).getBlockSize());
        } catch (UnsupportedOperationException failure) {
            throw new IOException("Filesystem allocation unit is required for conservative cube disk budgeting", failure);
        }
        lockChannel = FileChannel.open(this.directory.resolve("cube.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            lock = lockChannel.tryLock();
            if (lock == null) { throw new IOException("Cube store is already open"); }
        } catch (IOException | RuntimeException failure) {
            lockChannel.close();
            throw new IOException("Cannot acquire cube store lock", failure);
        }
        try {
            checkManifest();
            try (var paths = Files.walk(this.directory)) {
                var iterator = paths.filter(Files::isRegularFile).iterator();
                while (iterator.hasNext()) {
                    var path = iterator.next();
                    long size = Files.size(path);
                    storedBytes = Math.addExact(storedBytes, size);
                    accountedDiskBytes = Math.addExact(accountedDiskBytes, diskCharge(size));
                    if (path.getFileName().toString().endsWith(".ncube")) { cubeCount++; }
                }
            }
            if (accountedDiskBytes > maximumDiskBytes) { throw new IOException("Existing cubes exceed disk budget"); }
        } catch (IOException | RuntimeException failure) {
            lock.release(); lockChannel.close(); throw failure;
        }
    }

    private void checkManifest() throws IOException {
        Path path = directory.resolve("world.json");
        var expected = new Manifest(payloadIdentity == null ? FORMAT : 2, CubePosition.SIZE, definition, payloadIdentity);
        if (Files.exists(path)) {
            if (Files.size(path) > 8192) { throw new IOException("Oversized cube manifest"); }
            try {
                if (!expected.equals(JSON.fromJson(Files.readString(path), Manifest.class))) {
                    throw new IOException("Cube world format/seed/bounds/generator mismatch; conversion is not automatic");
                }
            } catch (RuntimeException failure) { throw new IOException("Invalid cube manifest", failure); }
            return;
        }
        try (var existing = Files.list(directory)) {
            if (existing.anyMatch(file -> !file.getFileName().toString().equals("cube.lock"))) {
                throw new IOException("Refusing to adopt an existing unversioned cube directory");
            }
        }
        byte[] manifest = JSON.toJson(expected).getBytes(StandardCharsets.UTF_8);
        if (diskCharge(manifest.length) > maximumDiskBytes - diskCharge(0)) { throw new IOException("Cube manifest exceeds disk budget"); }
        Path temporary = Files.createTempFile(directory, "manifest-", ".pending");
        try {
            Files.write(temporary, manifest);
            force(temporary);
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temporary); }
    }

    public synchronized Optional<byte[]> read(CubePosition position) throws IOException {
        checkOpen();
        Path path = path(position);
        if (!Files.exists(path)) { return Optional.empty(); }
        long size = Files.size(path);
        if (size < HEADER_BYTES || size > HEADER_BYTES + maximumPayloadBytes + 65536L) {
            throw new IOException("Cube record length exceeds envelope limits");
        }
        try (var input = new DataInputStream(Files.newInputStream(path))) {
            if (input.readInt() != MAGIC || input.readInt() != FORMAT
                || input.readInt() != position.x() || input.readInt() != position.y() || input.readInt() != position.z()) {
                throw new IOException("Cube record format/position mismatch");
            }
            int rawLength = input.readInt(), expectedCrc = input.readInt(), compressedLength = input.readInt();
            if (rawLength < 0 || rawLength > maximumPayloadBytes || compressedLength < 1
                || (long) compressedLength + HEADER_BYTES != size) { throw new IOException("Invalid cube payload lengths"); }
            try (var gzip = new GZIPInputStream(input)) {
                byte[] payload = gzip.readNBytes(rawLength);
                if (payload.length != rawLength || gzip.read() != -1) { throw new IOException("Cube payload length mismatch"); }
                var checksum = new CRC32(); checksum.update(payload);
                if ((int) checksum.getValue() != expectedCrc) { throw new IOException("Cube checksum mismatch"); }
                return Optional.of(payload);
            }
        }
    }

    public static final class DiskCapacityException extends IOException {
        public DiskCapacityException(String message) { super(message); }
    }
    /** Conservative incompressible-size bound, retaining all old files through a whole batch. */
    public synchronized void requireWriteCapacity(java.util.Map<CubePosition, byte[]> replacements) throws IOException {
        checkOpen(); long additional = 0;
        for (var entry : replacements.entrySet()) {
            path(entry.getKey()); int bytes = entry.getValue().length;
            if (bytes > maximumPayloadBytes) { throw new IOException("Cube payload exceeds memory/record budget"); }
            long compressedBound = bytes + 5L * (bytes / 16384 + 1) + 64;
            additional = Math.addExact(additional, diskCharge(HEADER_BYTES + compressedBound));
        }
        if (additional > maximumDiskBytes - accountedDiskBytes) { throw new DiskCapacityException("Cube batch exceeds reserved peak disk budget"); }
    }
    public synchronized void write(CubePosition position, byte[] payload) throws IOException {
        checkOpen();
        Path path = path(position);
        if (payload.length > maximumPayloadBytes) { throw new IOException("Cube payload exceeds memory/record budget"); }
        byte[] snapshot = payload.clone();
        var compressed = new ByteArrayOutputStream(snapshot.length + 64);
        try (var gzip = new GZIPOutputStream(compressed)) { gzip.write(snapshot); }
        byte[] bytes = compressed.toByteArray();
        long nextSize = HEADER_BYTES + (long) bytes.length;
        // The old record and pending replacement coexist until the atomic move.
        if (diskCharge(nextSize) > maximumDiskBytes - accountedDiskBytes) { throw new DiskCapacityException("Cube replacement exceeds peak disk budget"); }
        boolean replacing = Files.exists(path);
        long previousSize = replacing ? Files.size(path) : 0;
        Files.createDirectories(path.getParent());
        if (Files.isSymbolicLink(path.getParent())) { throw new IOException("Cube region cannot be a symbolic link"); }
        Path temporary = Files.createTempFile(path.getParent(), "cube-", ".pending");
        try {
            var checksum = new CRC32(); checksum.update(snapshot);
            try (var output = new DataOutputStream(Files.newOutputStream(temporary))) {
                output.writeInt(MAGIC); output.writeInt(FORMAT);
                output.writeInt(position.x()); output.writeInt(position.y()); output.writeInt(position.z());
                output.writeInt(snapshot.length); output.writeInt((int) checksum.getValue()); output.writeInt(bytes.length);
                output.write(bytes);
            }
            force(temporary);
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            storedBytes += nextSize - previousSize;
            accountedDiskBytes += diskCharge(nextSize) - (replacing ? diskCharge(previousSize) : 0);
            if (!replacing) { cubeCount++; }
        } finally { Files.deleteIfExists(temporary); }
    }

    private Path path(CubePosition position) {
        if (!definition.contains(position)) { throw new IllegalArgumentException("Cube outside configured world"); }
        return directory.resolve("r." + Math.floorDiv(position.x(), 16) + "." + Math.floorDiv(position.y(), 16)
            + "." + Math.floorDiv(position.z(), 16)).resolve("c." + position.x() + "." + position.y() + "." + position.z() + ".ncube");
    }
    private static void force(Path path) throws IOException {
        try (var channel = FileChannel.open(path, StandardOpenOption.WRITE)) { channel.force(true); }
    }
    private long diskCharge(long bytes) {
        // Round data to filesystem units and reserve one additional unit for per-file metadata.
        return Math.multiplyExact(Math.addExact((bytes + allocationUnitBytes - 1) / allocationUnitBytes, 1), allocationUnitBytes);
    }
    public synchronized Metrics metrics() { return new Metrics(cubeCount, storedBytes, accountedDiskBytes); }
    private void checkOpen() { if (closed) { throw new IllegalStateException("Cube store is closed"); } }
    @Override public synchronized void close() throws IOException {
        if (!closed) { closed = true; try { lock.release(); } finally { lockChannel.close(); } }
    }
}
