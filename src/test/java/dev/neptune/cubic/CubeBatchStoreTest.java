package dev.neptune.cubic;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CubeBatchStoreTest {
    @TempDir Path directory;
    private final CubeWorldDefinition world = CubeWorldDefinition.proposedPrimary(1313165396L, "item-components-test-v1");
    private final CubePosition deep = CubePosition.fromBlock(-17, -10952, 0), high = CubePosition.fromBlock(-17, 9048, 0);
    private CubeBatchStore open() throws IOException { return new CubeBatchStore(directory, world, 16L * 1048576, 65536, 1048576, 64); }
    private Path highPath() {
        return directory.resolve("records/r." + Math.floorDiv(high.x(), 16) + "." + Math.floorDiv(high.y(), 16) + "." + Math.floorDiv(high.z(), 16))
            .resolve("c." + high.x() + "." + high.y() + "." + high.z() + ".ncube");
    }
    @Test void independentCubesAndEmptyTombstonesSurviveCloseAndReopen() throws Exception {
        try (var store = open()) { store.write(Map.of(deep, new byte[]{1, 2}, high, new byte[]{3, 4})); }
        try (var store = open()) {
            assertArrayEquals(new byte[]{1, 2}, store.read(deep).orElseThrow());
            assertArrayEquals(new byte[]{3, 4}, store.read(high).orElseThrow());
            assertTrue(store.read(new CubePosition(0, 0, 0)).isEmpty());
            store.write(Map.of(deep, new byte[0]));
        }
        try (var store = open()) { assertArrayEquals(new byte[0], store.read(deep).orElseThrow()); assertEquals(2, store.metrics().cubeCount()); }
    }
    private void interruptBatch() throws Exception {
        try (var store = open()) {
            Files.createDirectories(highPath()); Files.writeString(highPath().resolve("blocker"), "force a real second-write failure");
            assertThrows(IOException.class, () -> store.write(Map.of(deep, new byte[]{7}, high, new byte[]{8})));
            assertTrue(Files.exists(directory.resolve("pending.bin")));
            assertThrows(IOException.class, () -> store.read(deep));
            assertThrows(IOException.class, () -> store.write(Map.of(deep, new byte[]{9})));
        }
    }
    @Test void actualPartialWriteReplaysBothCubesBeforePublishingReads() throws Exception {
        interruptBatch();
        Files.delete(highPath().resolve("blocker")); Files.delete(highPath());
        try (var store = open()) {
            assertArrayEquals(new byte[]{7}, store.read(deep).orElseThrow()); assertArrayEquals(new byte[]{8}, store.read(high).orElseThrow());
            assertFalse(Files.exists(directory.resolve("pending.bin")));
        }
    }
    @Test void corruptDecisionAndWrongWorldAreRetainedRatherThanGuessed() throws Exception {
        interruptBatch(); var file = directory.resolve("pending.bin"); byte[] original = Files.readAllBytes(file);
        assertThrows(IOException.class, () -> new CubeBatchStore(directory, CubeWorldDefinition.proposedPrimary(2, "wrong"), 16L * 1048576, 65536, 1048576, 64));
        assertArrayEquals(original, Files.readAllBytes(file));
        byte[] corrupt = original.clone(); corrupt[corrupt.length - 1] ^= 1; Files.write(file, corrupt);
        assertThrows(IOException.class, this::open); assertArrayEquals(corrupt, Files.readAllBytes(file));
    }
    @Test void countPayloadAndBatchBudgetsFailBeforeWritingADecision() throws Exception {
        try (var store = open()) {
            assertThrows(IOException.class, () -> store.write(Map.of(deep, new byte[65537])));
            assertThrows(IOException.class, () -> store.write(Map.of()));
            assertTrue(store.read(deep).isEmpty()); assertFalse(Files.exists(directory.resolve("pending.bin")));
        }
    }
    @Test void peakDiskReservationRejectsBeforeRedoDecisionAndKeepsOldRecordsReadable() throws Exception {
        var bytes = new byte[65536]; new java.util.Random(49).nextBytes(bytes);
        try (var store = new CubeBatchStore(directory, world, 720896, 65536, 262144, 2)) {
            store.write(Map.of(deep, bytes));
            assertThrows(CubeFileStore.DiskCapacityException.class, () -> store.requireWriteCapacity(Map.of(high, bytes)));
            assertThrows(CubeFileStore.DiskCapacityException.class, () -> store.write(Map.of(high, bytes)));
            assertFalse(Files.exists(directory.resolve("pending.bin")));
            assertArrayEquals(bytes, store.read(deep).orElseThrow()); assertTrue(store.read(high).isEmpty());
            store.write(Map.of(high, new byte[]{1})); assertArrayEquals(new byte[]{1}, store.read(high).orElseThrow());
        }
    }
}
