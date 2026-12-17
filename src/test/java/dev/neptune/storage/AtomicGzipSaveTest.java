package dev.neptune.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import static org.junit.jupiter.api.Assertions.*;

class AtomicGzipSaveTest {
    @TempDir Path directory;
    @Test void replacementKeepsPreviousPrimaryAndInvalidNewDataLeavesBothFilesUntouched() throws Exception {
        var player = UUID.randomUUID(); var primary = directory.resolve(player + ".dat"); var backup = directory.resolve(player + ".dat_old");
        AtomicGzipSave.write(directory, player, new byte[]{1}, 4096, path -> assertArrayEquals(new byte[]{1}, read(path)));
        AtomicGzipSave.write(directory, player, new byte[]{2}, 4096, path -> assertArrayEquals(new byte[]{2}, read(path)));
        assertArrayEquals(new byte[]{1}, read(backup)); assertArrayEquals(new byte[]{2}, read(primary));
        assertThrows(IOException.class, () -> AtomicGzipSave.write(directory, player, new byte[]{3}, 4096, path -> { throw new IOException("Invalid new snapshot"); }));
        assertArrayEquals(new byte[]{1}, read(backup)); assertArrayEquals(new byte[]{2}, read(primary));
        try (var files = Files.list(directory)) { assertEquals(2, files.count()); }
    }
    @Test void failureAfterAtomicDecisionRetainsNewPrimaryAndOldBackupForExplicitRecovery() throws Exception {
        var player = UUID.randomUUID(); AtomicGzipSave.write(directory, player, new byte[]{1}, 4096, path -> { });
        var calls = new AtomicInteger();
        assertThrows(IOException.class, () -> AtomicGzipSave.write(directory, player, new byte[]{2}, 4096, path -> {
            if (calls.incrementAndGet() == 2) { throw new IOException("Readback failed after decision"); }
        }));
        assertArrayEquals(new byte[]{2}, read(directory.resolve(player + ".dat")));
        assertArrayEquals(new byte[]{1}, read(directory.resolve(player + ".dat_old")));
    }
    @Test void oversizedInputsAndUnexpectedBackupPathsFailBeforeChangingPrimary() throws Exception {
        var player = UUID.randomUUID(); AtomicGzipSave.write(directory, player, new byte[]{1}, 4096, path -> { });
        assertThrows(IOException.class, () -> AtomicGzipSave.write(directory, player, new byte[4097], 4096, path -> fail()));
        Files.createDirectory(directory.resolve(player + ".dat_old"));
        assertThrows(IOException.class, () -> AtomicGzipSave.write(directory, player, new byte[]{2}, 4096, path -> fail()));
        assertArrayEquals(new byte[]{1}, read(directory.resolve(player + ".dat")));
    }
    private static byte[] read(Path path) throws IOException {
        try (var input = new GZIPInputStream(Files.newInputStream(path))) { return input.readAllBytes(); }
    }
}
