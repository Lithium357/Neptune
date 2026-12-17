package dev.neptune.cubic;

import dev.neptune.config.CubeInterestSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class CubeBootstrapSelectionTest {
    @TempDir Path root;
    private CubeBootstrapSelection selection() {
        var profile = new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16);
        return new CubeBootstrapSelection(1, CubeBootstrapSelection.EXISTING_PALETTES, CubeWorldDefinition.proposedPrimary(1313165396L, "saved-bootstrap-test-v1"),
            profile, profile, new CubeRoleBudgets(256, 16L * 1048576, 256, 16L * 1048576),
            new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), 32L * 1048576, 30L * 1000000000);
    }
    private Path marker() { return root.resolve("neptune/cubic-bootstrap.json"); }
    @Test void explicitSelectionRoundTripsOnlyAfterDatasetExistsWithoutReplacingExistingMarker() throws Exception {
        var s = selection();
        assertTrue(CubeBootstrapSelection.read(root).isEmpty());
        assertThrows(IOException.class, () -> s.writeNew(root));
        try (var store = new CubeFileStore(CubeBootstrapSelection.directory(root), s.definition(), s.diskBytes(), 65536)) {
            store.write(CubePosition.fromBlock(0, 9048, 0), new byte[] {1, 4, 7});
        }
        s.writeNew(root); var before = Files.readAllBytes(marker());
        assertEquals(s, CubeBootstrapSelection.read(root).orElseThrow());
        assertThrows(IOException.class, () -> s.writeNew(root));
        assertArrayEquals(before, Files.readAllBytes(marker()));
    }
    @Test void malformedOversizedAndUnsupportedSelectionsFailInsteadOfFallingBackToNormalWorlds() throws Exception {
        Files.createDirectories(marker().getParent());
        for (String invalid : new String[] {"null", "{}", "{", " ".repeat(16385)}) {
            Files.writeString(marker(), invalid);
            assertThrows(IOException.class, () -> CubeBootstrapSelection.read(root));
        }
        Files.delete(marker());
        var s = selection();
        try (var ignored = new CubeFileStore(CubeBootstrapSelection.directory(root), s.definition(), s.diskBytes(), 65536)) { }
        s.writeNew(root); var text = Files.readString(marker());
        Files.writeString(marker(), text.replace("\"format\":1", "\"format\":2"));
        assertThrows(IOException.class, () -> CubeBootstrapSelection.read(root));
        Files.writeString(marker(), text.replace(CubeBootstrapSelection.EXISTING_PALETTES, "unknown-generation-mode"));
        assertThrows(IOException.class, () -> CubeBootstrapSelection.read(root));
    }
    @Test void underReservedAndUnboundedProfilesCannotBecomeSelections() {
        var s = selection();
        assertThrows(IllegalArgumentException.class, () -> new CubeBootstrapSelection(1, s.source(), s.definition(), s.visual(), s.physics(),
            new CubeRoleBudgets(1, 1, 1, 1), s.residency(), s.diskBytes(), s.timeoutNanos()));
        assertThrows(IllegalArgumentException.class, () -> new CubeBootstrapSelection(1, s.source(), s.definition(), s.visual(), s.physics(),
            s.roles(), s.residency(), s.diskBytes(), Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> new CubeBootstrapSelection(1, s.source(), s.definition(), s.visual(), s.physics(),
            s.roles(), new CubeResidency.Limits(1048576, 1048576, 1, 1, 1, 1, 1), s.diskBytes(), s.timeoutNanos()));
    }
    @Test void mismatchedDatasetIdentityCannotBePublished() throws Exception {
        var s = selection();
        try (var ignored = new CubeFileStore(CubeBootstrapSelection.directory(root), CubeWorldDefinition.proposedPrimary(72, "different-dataset"), s.diskBytes(), 65536)) { }
        assertThrows(IOException.class, () -> s.writeNew(root));
        assertFalse(Files.exists(marker()));
    }
    @Test void concurrentPublishersCannotReplaceEachOther() throws Exception {
        var s = selection();
        try (var ignored = new CubeFileStore(CubeBootstrapSelection.directory(root), s.definition(), s.diskBytes(), 65536)) { }
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<Boolean> publish = () -> {
                assertTrue(start.await(5, java.util.concurrent.TimeUnit.SECONDS));
                try { s.writeNew(root); return true; } catch (IOException expected) { return false; }
            };
            var first = executor.submit(publish); var second = executor.submit(publish); start.countDown();
            assertNotEquals(first.get(5, java.util.concurrent.TimeUnit.SECONDS), second.get(5, java.util.concurrent.TimeUnit.SECONDS));
        }
        assertEquals(s, CubeBootstrapSelection.read(root).orElseThrow());
    }
    @Test void itemDatasetsCannotBeSilentlyOrphanedOrOpenedAsLegacySources() throws Exception {
        var s = selection();
        try (var ignored = new CubeFileStore(CubeBootstrapSelection.directory(root), s.definition(), s.diskBytes(), 65536)) { }
        s.writeNew(root); var markerBytes = Files.readAllBytes(marker());
        for (var component : new String[] {"cube-items-v1/records", "cube-items-v2/records", "item-transfers-v1"}) {
            var manifest = root.resolve("neptune").resolve(component).resolve("world.json");
            Files.createDirectories(manifest.getParent()); Files.writeString(manifest, "retained component");
            assertThrows(IOException.class, () -> CubeBootstrapSelection.read(root));
            assertArrayEquals(markerBytes, Files.readAllBytes(marker()));
            Files.delete(marker());
            assertThrows(IOException.class, () -> CubeBootstrapSelection.read(root));
            assertEquals("retained component", Files.readString(manifest));
            Files.write(marker(), markerBytes); Files.delete(manifest);
        }
        assertEquals(s, CubeBootstrapSelection.read(root).orElseThrow());
    }
}
