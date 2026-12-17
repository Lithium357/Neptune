package dev.neptune.storage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;

/** Native-compatible gzip bytes with verified replacement and a retained preceding primary. */
public final class AtomicGzipSave {
    @FunctionalInterface public interface Verify { void verify(Path path) throws IOException; }
    private AtomicGzipSave() { }
    public static void write(Path directory, UUID player, byte[] payload, long maximumBytes, Verify verify) throws IOException {
        if (payload.length > maximumBytes || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unavailable/linked native save directory or oversized payload");
        }
        var primary = directory.resolve(player + ".dat"); var backup = directory.resolve(player + ".dat_old");
        checkExisting(primary, maximumBytes); checkExisting(backup, maximumBytes);
        var temporary = Files.createTempFile(directory, player + "-neptune-", ".tmp");
        Path backupTemporary = null;
        try {
            try (var output = new GZIPOutputStream(Files.newOutputStream(temporary))) { output.write(payload); }
            force(temporary); verify.verify(temporary);
            if (Files.exists(primary, LinkOption.NOFOLLOW_LINKS)) {
                backupTemporary = Files.createTempFile(directory, player + "-backup-", ".tmp");
                Files.copy(primary, backupTemporary, StandardCopyOption.REPLACE_EXISTING); force(backupTemporary);
                Files.move(backupTemporary, backup, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(temporary, primary, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            verify.verify(primary);
        } finally {
            Files.deleteIfExists(temporary);
            if (backupTemporary != null) { Files.deleteIfExists(backupTemporary); }
        }
    }
    private static void checkExisting(Path path, long maximumBytes) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)
            && (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > maximumBytes)) {
            throw new IOException("Unavailable/linked/oversized native save file: " + path.getFileName());
        }
    }
    private static void force(Path path) throws IOException {
        try (var channel = FileChannel.open(path, StandardOpenOption.WRITE)) { channel.force(true); }
    }
}
