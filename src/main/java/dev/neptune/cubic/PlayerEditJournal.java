package dev.neptune.cubic;

import com.google.gson.Gson;
import dev.neptune.config.CubePlayerEditSettings;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;

/** One durable intent; later mutations are fenced until the block outcome and player receipt are reconciled. */
public final class PlayerEditJournal implements AutoCloseable {
    private static final Gson JSON = new Gson();
    private static final int MAGIC = 0x4e50454a;
    private record Manifest(int format, CubeWorldDefinition definition) { }
    public record Entry(int format, UUID id, UUID player, int x, int y, int z, int slot, String item, String before, String after) {
        public Entry {
            Objects.requireNonNull(id); Objects.requireNonNull(player); Objects.requireNonNull(item); Objects.requireNonNull(before); Objects.requireNonNull(after);
            if (format != 1 || slot < 0 || slot > 8 && slot != 40 || item.isEmpty() || before.isEmpty() || after.isEmpty()
                || item.length() > 1048576 || before.length() > 8192 || after.length() > 8192 || before.equals(after)) {
                throw new IllegalArgumentException("Invalid inventory edit journal entry");
            }
            CubePosition.fromBlock(x, y, z);
        }
        public CubePosition cube() { return CubePosition.fromBlock(x, y, z); }
    }
    private final Path directory, record;
    private final CubeWorldDefinition definition;
    private final CubePlayerEditSettings limits;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private final long allocationUnit;
    private Entry pending;
    private boolean closed;

    public PlayerEditJournal(Path directory, CubeWorldDefinition definition, CubePlayerEditSettings limits) throws IOException {
        this.directory = directory.toAbsolutePath().normalize(); this.record = this.directory.resolve("pending.bin");
        this.definition = Objects.requireNonNull(definition); this.limits = Objects.requireNonNull(limits);
        if (Files.isSymbolicLink(this.directory) || Files.isSymbolicLink(this.directory.getParent())) { throw new IOException("Journal directories cannot be links"); }
        Files.createDirectories(this.directory);
        allocationUnit = Math.max(4096, Files.getFileStore(this.directory).getBlockSize());
        var lockPath = this.directory.resolve("journal.lock");
        if (Files.isSymbolicLink(lockPath)) { throw new IOException("Journal lock cannot be a link"); }
        lockChannel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock claimed;
        try { claimed = lockChannel.tryLock(); if (claimed == null) { throw new IOException("Player edit journal is already open"); } }
        catch (IOException | RuntimeException failure) { lockChannel.close(); throw new IOException("Cannot own player edit journal", failure); }
        lock = claimed;
        try {
            var manifest = this.directory.resolve("world.json");
            if (Files.exists(manifest)) {
                if (Files.isSymbolicLink(manifest) || Files.size(manifest) > 8192) { throw new IOException("Invalid journal manifest"); }
                Manifest saved;
                try { saved = JSON.fromJson(Files.readString(manifest), Manifest.class); }
                catch (RuntimeException failure) { throw new IOException("Invalid journal manifest", failure); }
                if (!new Manifest(1, definition).equals(saved)) { throw new IOException("Journal identity/version differs; no conversion"); }
            } else {
                try (var files = Files.list(this.directory)) {
                    if (files.anyMatch(path -> !path.getFileName().toString().equals("journal.lock"))) { throw new IOException("Journal data exists without its manifest; refusing to infer ownership"); }
                }
                atomicWrite(manifest, JSON.toJson(new Manifest(1, definition)).getBytes(StandardCharsets.UTF_8));
            }
            pending = load(); checkBudget(0);
        } catch (IOException | RuntimeException failure) { lock.release(); lockChannel.close(); throw failure; }
    }
    public synchronized Optional<Entry> pending() { requireOpen(); return Optional.ofNullable(pending); }
    public synchronized Optional<Entry> reload() throws IOException { requireOpen(); pending = load(); return Optional.ofNullable(pending); }
    public synchronized void prepare(Entry entry) throws IOException {
        requireOpen(); validate(entry);
        if (pending != null || Files.exists(record)) { throw new IOException("A player edit is already pending"); }
        byte[] body = JSON.toJson(entry).getBytes(StandardCharsets.UTF_8);
        if (body.length > limits.recordBytes()) { throw new IOException("Player edit exceeds its record budget"); }
        var bytes = new ByteArrayOutputStream(); var crc = new CRC32(); crc.update(body);
        try (var out = new DataOutputStream(bytes)) { out.writeInt(MAGIC); out.writeInt(1); out.writeInt(body.length); out.writeInt((int) crc.getValue()); out.write(body); }
        atomicWrite(record, bytes.toByteArray()); pending = entry;
    }
    public synchronized void clear(UUID expected) throws IOException {
        requireOpen(); var actual = load();
        if (actual == null || !actual.id().equals(expected)) { throw new IOException("Cannot clear another/missing player edit"); }
        Files.delete(record); pending = null;
    }
    private Entry load() throws IOException {
        if (!Files.exists(record)) { return null; }
        if (Files.isSymbolicLink(record) || Files.size(record) > limits.recordBytes() + 16L) { throw new IOException("Invalid player edit record size/path"); }
        try (var in = new DataInputStream(Files.newInputStream(record))) {
            if (in.readInt() != MAGIC || in.readInt() != 1) { throw new IOException("Unsupported player edit record"); }
            int length = in.readInt(), expected = in.readInt();
            if (length < 1 || length > limits.recordBytes()) { throw new IOException("Invalid player edit length"); }
            byte[] body = in.readNBytes(length); var crc = new CRC32(); crc.update(body);
            if (body.length != length || in.read() != -1 || (int) crc.getValue() != expected) { throw new IOException("Truncated/corrupt player edit record"); }
            Entry entry;
            try { entry = JSON.fromJson(new String(body, StandardCharsets.UTF_8), Entry.class); validate(entry); }
            catch (RuntimeException failure) { throw new IOException("Invalid player edit data", failure); }
            return entry;
        }
    }
    private void validate(Entry entry) {
        if (entry == null || !definition.containsBlock(entry.x(), entry.y(), entry.z())) { throw new IllegalArgumentException("Player edit outside its source world"); }
    }
    private void atomicWrite(Path target, byte[] bytes) throws IOException {
        if (Files.isSymbolicLink(target)) { throw new IOException("Journal files cannot be links"); }
        checkBudget(charge(bytes.length));
        var temporary = Files.createTempFile(directory, "journal-", ".tmp");
        try {
            Files.write(temporary, bytes);
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temporary); }
    }
    private long charge(long size) { return Math.max(allocationUnit, Math.multiplyExact(Math.floorDiv(Math.addExact(size, allocationUnit - 1), allocationUnit), allocationUnit)); }
    private void checkBudget(long additional) throws IOException {
        long total = additional;
        try (var files = Files.list(directory)) {
            var iterator = files.iterator();
            while (iterator.hasNext()) {
                var path = iterator.next();
                if (Files.isSymbolicLink(path) || !Files.isRegularFile(path)) { throw new IOException("Unexpected journal path"); }
                total = Math.addExact(total, charge(Files.size(path)));
                if (total > limits.diskBytes()) { throw new IOException("Player edit disk budget exhausted"); }
            }
        }
        if (total > limits.diskBytes()) { throw new IOException("Player edit disk budget exhausted"); }
    }
    private void requireOpen() { if (closed) { throw new IllegalStateException("Player edit journal is closed"); } }
    @Override public synchronized void close() throws IOException { if (!closed) { lock.release(); lockChannel.close(); closed = true; } }
}
