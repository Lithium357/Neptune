package dev.neptune.cubic;

import com.google.gson.Gson;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;

/** Redo-decided, bounded component snapshots; movement between cubes never publishes half a handoff. */
public final class CubeBatchStore implements AutoCloseable {
    private static final int MAGIC = 0x4e434254;
    private static final Gson JSON = new Gson();
    private final CubeFileStore records;
    private final CubeWorldDefinition definition;
    private final Path journal;
    private final int maximumPayloadBytes, maximumBatchBytes, maximumBatchCubes;
    private boolean failed;

    public CubeBatchStore(Path directory, CubeWorldDefinition definition, long diskBytes,
                          int maximumPayloadBytes, int maximumBatchBytes, int maximumBatchCubes) throws IOException {
        if (maximumPayloadBytes < 1 || maximumPayloadBytes > 1048576 || maximumBatchBytes < maximumPayloadBytes + 16384
            || maximumBatchBytes > 128 * 1048576 || maximumBatchCubes < 1 || maximumBatchCubes > 4096) {
            throw new IllegalArgumentException("Invalid component batch bounds");
        }
        this.definition = Objects.requireNonNull(definition);
        this.maximumPayloadBytes = maximumPayloadBytes; this.maximumBatchBytes = maximumBatchBytes; this.maximumBatchCubes = maximumBatchCubes;
        directory = directory.toAbsolutePath().normalize(); journal = directory.resolve("pending.bin");
        if (Files.isSymbolicLink(directory) || Files.isSymbolicLink(directory.getParent()) || Files.isSymbolicLink(journal)) {
            throw new IOException("Component batch paths cannot be links");
        }
        if (Files.exists(journal) && !Files.isRegularFile(directory.resolve("records/world.json"))) {
            throw new IOException("Component decision has no dataset manifest; refusing to infer ownership");
        }
        long reservation = 2L * maximumBatchBytes + 65536;
        if (diskBytes <= reservation + 32768) { throw new IllegalArgumentException("Component journal exceeds its disk reservation"); }
        Files.createDirectories(directory);
        try (var files = Files.list(directory)) {
            var iterator = files.iterator();
            while (iterator.hasNext()) {
                var file = iterator.next(); String name = file.getFileName().toString();
                if (!name.equals("records") && !name.equals("pending.bin")) {
                    throw new IOException("Unexpected component batch path; interrupted temporary data requires inspection: " + name);
                }
            }
        }
        records = new CubeFileStore(directory.resolve("records"), definition, diskBytes - reservation, maximumPayloadBytes);
        try { recover(); }
        catch (IOException | RuntimeException failure) { records.close(); throw failure; }
    }
    public synchronized Optional<byte[]> read(CubePosition position) throws IOException {
        if (failed) { throw new IOException("Component batch needs recovery before reads"); }
        return records.read(position);
    }
    public synchronized void requireWriteCapacity(Map<CubePosition, byte[]> replacements) throws IOException {
        if (failed) { throw new IOException("Component batch needs recovery before reservation"); }
        records.requireWriteCapacity(replacements);
    }
    public synchronized void write(Map<CubePosition, byte[]> replacements) throws IOException {
        if (failed || Files.exists(journal)) { throw new IOException("A component batch decision is already pending"); }
        var ordered = new TreeMap<CubePosition, byte[]>(Comparator.comparingInt(CubePosition::x).thenComparingInt(CubePosition::y).thenComparingInt(CubePosition::z));
        if (replacements.isEmpty() || replacements.size() > maximumBatchCubes) { throw new IOException("Component batch count exceeds its budget"); }
        int total = 16384;
        for (var entry : replacements.entrySet()) {
            if (!definition.contains(entry.getKey()) || entry.getValue().length > maximumPayloadBytes) { throw new IOException("Invalid component snapshot position/size"); }
            total = Math.addExact(total, Math.addExact(16, entry.getValue().length));
            if (total > maximumBatchBytes) { throw new IOException("Component batch exceeds its memory/journal budget"); }
            ordered.put(entry.getKey(), entry.getValue().clone());
        }
        records.requireWriteCapacity(ordered);
        var body = new ByteArrayOutputStream(total);
        try (var output = new DataOutputStream(body)) {
            byte[] identity = JSON.toJson(definition).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (identity.length > 8192) { throw new IOException("Oversized component identity"); }
            output.writeInt(identity.length); output.write(identity); output.writeInt(ordered.size());
            for (var entry : ordered.entrySet()) {
                output.writeInt(entry.getKey().x()); output.writeInt(entry.getKey().y()); output.writeInt(entry.getKey().z());
                output.writeInt(entry.getValue().length); output.write(entry.getValue());
            }
        }
        byte[] bytes = body.toByteArray(); var crc = new CRC32(); crc.update(bytes);
        var temporary = Files.createTempFile(journal.getParent(), "decision-", ".tmp");
        try {
            try (var output = new DataOutputStream(Files.newOutputStream(temporary))) {
                output.writeInt(MAGIC); output.writeInt(1); output.writeInt(bytes.length); output.writeInt((int) crc.getValue()); output.write(bytes);
            }
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temporary, journal, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temporary); }
        failed = true;
        for (var entry : ordered.entrySet()) { records.write(entry.getKey(), entry.getValue()); }
        Files.delete(journal); failed = false;
    }
    private void recover() throws IOException {
        if (!Files.exists(journal)) { return; }
        if (Files.isSymbolicLink(journal) || Files.size(journal) < 16 || Files.size(journal) > maximumBatchBytes + 16L) {
            throw new IOException("Invalid component decision path/size");
        }
        byte[] body;
        try (var input = new DataInputStream(Files.newInputStream(journal))) {
            if (input.readInt() != MAGIC || input.readInt() != 1) { throw new IOException("Unsupported component decision"); }
            int length = input.readInt(), expected = input.readInt();
            if (length < 1 || length > maximumBatchBytes) { throw new IOException("Oversized component decision"); }
            body = input.readNBytes(length); var crc = new CRC32(); crc.update(body);
            if (body.length != length || input.read() != -1 || (int) crc.getValue() != expected) { throw new IOException("Corrupt/truncated component decision; retained"); }
        }
        var entries = new LinkedHashMap<CubePosition, byte[]>();
        try (var input = new DataInputStream(new ByteArrayInputStream(body))) {
            int identityBytes = input.readInt();
            if (identityBytes < 1 || identityBytes > 8192) { throw new IOException("Invalid component identity size"); }
            var identity = JSON.fromJson(new String(input.readNBytes(identityBytes), java.nio.charset.StandardCharsets.UTF_8), CubeWorldDefinition.class);
            if (!definition.equals(identity)) { throw new IOException("Component decision belongs to another dataset; no conversion"); }
            int count = input.readInt();
            if (count < 1 || count > maximumBatchCubes) { throw new IOException("Invalid component decision count"); }
            for (int index = 0; index < count; index++) {
                var position = new CubePosition(input.readInt(), input.readInt(), input.readInt()); int size = input.readInt();
                if (!definition.contains(position) || size < 0 || size > maximumPayloadBytes) { throw new IOException("Invalid component decision entry"); }
                byte[] value = input.readNBytes(size);
                if (value.length != size || entries.put(position, value) != null) { throw new IOException("Truncated/duplicate component decision"); }
            }
            if (input.read() != -1) { throw new IOException("Trailing component decision data"); }
        } catch (RuntimeException failure) { throw new IOException("Invalid component decision", failure); }
        for (var entry : entries.entrySet()) { records.write(entry.getKey(), entry.getValue()); }
        Files.delete(journal); failed = false;
    }
    public CubeFileStore.Metrics metrics() { return records.metrics(); }
    public synchronized void recoverPending() throws IOException {
        if (failed && !Files.exists(journal)) { throw new IOException("Component decision disappeared during a failed batch"); }
        recover();
    }
    @Override public synchronized void close() throws IOException { records.close(); }
}
