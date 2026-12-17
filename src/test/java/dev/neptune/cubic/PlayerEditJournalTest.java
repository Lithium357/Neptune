package dev.neptune.cubic;

import dev.neptune.config.CubePlayerEditSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerEditJournalTest {
    @TempDir Path directory;
    private static final CubeWorldDefinition WORLD = CubeWorldDefinition.proposedPrimary(1313165396L, "inventory-journal-test-v1");
    private PlayerEditJournal.Entry entry(int y) {
        return new PlayerEditJournal.Entry(1, UUID.randomUUID(), UUID.randomUUID(), -17, y, 31, 40, "item", "old", "new");
    }
    @Test void realCloseReopenPreservesPendingIntentAtBothExtremesAndOnlyItsOwnerCanClearIt() throws Exception {
        for (int y : new int[]{9048, -10952}) {
            var path = directory.resolve("y" + y); var entry = entry(y);
            try (var journal = new PlayerEditJournal(path, WORLD, CubePlayerEditSettings.defaults())) {
                assertTrue(journal.pending().isEmpty()); journal.prepare(entry);
                assertThrows(IOException.class, () -> journal.prepare(entry(y)));
                assertThrows(IOException.class, () -> journal.clear(UUID.randomUUID()));
                assertEquals(entry, journal.reload().orElseThrow());
                assertThrows(IOException.class, () -> new PlayerEditJournal(path, WORLD, CubePlayerEditSettings.defaults()));
            }
            try (var journal = new PlayerEditJournal(path, WORLD, CubePlayerEditSettings.defaults())) {
                assertEquals(entry, journal.pending().orElseThrow()); journal.clear(entry.id());
                assertTrue(journal.reload().isEmpty()); journal.prepare(entry(y));
            }
        }
    }
    @Test void corruptTruncatedAndUnknownFormatRecordsAreNeverDiscardedOrReset() throws Exception {
        var entry = entry(9048);
        try (var journal = new PlayerEditJournal(directory, WORLD, CubePlayerEditSettings.defaults())) { journal.prepare(entry); }
        var file = directory.resolve("pending.bin"); byte[] valid = Files.readAllBytes(file);
        for (int change : new int[]{0, 7, valid.length - 1}) {
            byte[] corrupt = valid.clone(); corrupt[change] ^= 1; Files.write(file, corrupt);
            assertThrows(IOException.class, () -> new PlayerEditJournal(directory, WORLD, CubePlayerEditSettings.defaults()));
            assertArrayEquals(corrupt, Files.readAllBytes(file));
        }
        Files.write(file, java.util.Arrays.copyOf(valid, valid.length - 1));
        assertThrows(IOException.class, () -> new PlayerEditJournal(directory, WORLD, CubePlayerEditSettings.defaults()));
        Files.write(file, valid);
        try (var journal = new PlayerEditJournal(directory, WORLD, CubePlayerEditSettings.defaults())) { assertEquals(entry, journal.pending().orElseThrow()); }
    }
    @Test void identityMismatchAndRecordBudgetFailurePreserveThePreviousFiles() throws Exception {
        var limits = new CubePlayerEditSettings(1, 1048576, 4096, 1048576, 1000000000L);
        try (var journal = new PlayerEditJournal(directory, WORLD, limits)) {
            var huge = new PlayerEditJournal.Entry(1, UUID.randomUUID(), UUID.randomUUID(), 0, 9048, 0, 0, "x".repeat(6000), "old", "new");
            assertThrows(IOException.class, () -> journal.prepare(huge)); assertTrue(journal.reload().isEmpty());
            journal.prepare(entry(9048));
        }
        byte[] before = Files.readAllBytes(directory.resolve("pending.bin"));
        assertThrows(IOException.class, () -> new PlayerEditJournal(directory, CubeWorldDefinition.proposedPrimary(9, "another-world"), limits));
        assertArrayEquals(before, Files.readAllBytes(directory.resolve("pending.bin")));
    }
    @Test void missingJournalManifestOrSourceDescriptorCannotReinterpretPendingData() throws Exception {
        var path = CubeBootstrapSelection.playerEditsDirectory(directory);
        try (var journal = new PlayerEditJournal(path, WORLD, CubePlayerEditSettings.defaults())) { journal.prepare(entry(9048)); }
        byte[] saved = Files.readAllBytes(path.resolve("pending.bin"));
        assertThrows(IOException.class, () -> CubeBootstrapSelection.read(directory));
        var profile = new dev.neptune.config.CubeInterestSettings(1, 1, 64, 2, 4, 64, 8, 16);
        var paletteOnly = new CubeBootstrapSelection(1, CubeBootstrapSelection.EXISTING_PALETTES, WORLD, profile, profile,
            new CubeRoleBudgets(64, 16L * 1048576, 64, 16L * 1048576),
            new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 128), 32L * 1048576, 30000000000L);
        try (var ignored = new CubeFileStore(CubeBootstrapSelection.directory(directory), WORLD, paletteOnly.diskBytes(), 65536)) { }
        paletteOnly.writeNew(directory);
        assertThrows(IOException.class, () -> CubeBootstrapSelection.read(directory));
        Files.delete(path.resolve("world.json"));
        assertThrows(IOException.class, () -> new PlayerEditJournal(path, WORLD, CubePlayerEditSettings.defaults()));
        assertFalse(Files.exists(path.resolve("world.json"))); assertArrayEquals(saved, Files.readAllBytes(path.resolve("pending.bin")));
    }
}
