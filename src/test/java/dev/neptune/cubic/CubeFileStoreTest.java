package dev.neptune.cubic;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CubeFileStoreTest {
    @TempDir Path temporary;
    private static final CubeWorldDefinition WORLD = CubeWorldDefinition.proposedPrimary(47, "cube-storage-test-v1");
    private CubeFileStore open(Path path) throws IOException { return new CubeFileStore(path, WORLD, 8L * 1024 * 1024, 65536); }

    @Test void explicitPayloadIdentityIsPersistedBeforeAnyRecordsAndRejectsOtherOwners() throws Exception {
        try (var store = new CubeFileStore(temporary, WORLD, 8L * 1024 * 1024, 65536, "native-block-entities-v1")) {
            assertEquals(0, store.metrics().cubeCount());
        }
        byte[] original = Files.readAllBytes(temporary.resolve("world.json"));
        var json = com.google.gson.JsonParser.parseString(new String(original, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals(2, json.get("format").getAsInt());
        assertEquals("native-block-entities-v1", json.get("payloadIdentity").getAsString());
        assertThrows(IOException.class, () -> open(temporary));
        assertThrows(IOException.class, () -> new CubeFileStore(temporary, WORLD, 8L * 1024 * 1024, 65536, "another-payload-v1"));
        assertArrayEquals(original, Files.readAllBytes(temporary.resolve("world.json")));
        try (var reopened = new CubeFileStore(temporary, WORLD, 8L * 1024 * 1024, 65536, "native-block-entities-v1")) {
            var cube = new CubePosition(0, 0, 0); reopened.write(cube, new byte[]{7});
            assertArrayEquals(new byte[]{7}, reopened.read(cube).orElseThrow());
        }
    }

    @Test void historicalManifestBytesRemainReadableUnchangedAndCannotBePromoted() throws Exception {
        record LegacyManifest(int format, int cubeSize, CubeWorldDefinition definition) { }
        var gson = new com.google.gson.GsonBuilder().setPrettyPrinting().create();
        String legacy = gson.toJson(new LegacyManifest(1, 16, WORLD));
        try (var store = open(temporary)) { assertEquals(legacy, Files.readString(temporary.resolve("world.json"))); }
        assertThrows(IOException.class, () -> new CubeFileStore(temporary, WORLD, 8L * 1024 * 1024, 65536, "native-block-entities-v1"));
        assertEquals(legacy, Files.readString(temporary.resolve("world.json")));
        try (var reopened = open(temporary)) { assertEquals(0, reopened.metrics().cubeCount()); }
    }

    @Test void signedCubeCoordinatesRoundTripAcrossNegativeBoundariesAndIntegerExtremes() {
        for (int coordinate : new int[]{Integer.MIN_VALUE, -12288, -10952, -17, -16, -1, 0, 15, 16, 9048, 12287, Integer.MAX_VALUE}) {
            var cube = CubePosition.fromBlock(coordinate, coordinate, coordinate);
            assertEquals(coordinate, cube.minBlockX() + Math.floorMod(coordinate, 16));
            assertEquals(coordinate, cube.minBlockY() + Math.floorMod(coordinate, 16));
            assertEquals(coordinate, cube.minBlockZ() + Math.floorMod(coordinate, 16));
        }
        var indices = new java.util.HashSet<Integer>();
        for (int y = 0; y < 16; y++) { for (int z = 0; z < 16; z++) { for (int x = 0; x < 16; x++) {
            assertTrue(indices.add(CubePosition.localIndex(x, y, z)));
        } } }
        assertEquals(4096, indices.size());
        assertThrows(IllegalArgumentException.class, () -> CubePosition.localIndex(0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new CubePosition(Integer.MAX_VALUE, 0, 0));
    }

    @Test void independentExtremeCubesAndBoundaryEditsSurviveAtomicReplacementAndReopen() throws Exception {
        var positions = new ArrayList<>(java.util.List.of(CubePosition.fromBlock(7, 9048, 11), CubePosition.fromBlock(7, -10952, 11),
            CubePosition.fromBlock(-1, -1, -1), CubePosition.fromBlock(-1, 0, -1)));
        var payloads = new java.util.HashMap<CubePosition, byte[]>();
        var random = new Random(9182);
        for (var position : positions) { var payload = new byte[8192]; random.nextBytes(payload); payloads.put(position, payload); }
        Collections.shuffle(positions, random);
        try (var store = open(temporary)) {
            for (var position : positions) { store.write(position, payloads.get(position)); }
            assertEquals(4, store.metrics().cubeCount());
            assertTrue(store.read(CubePosition.fromBlock(400, 0, 400)).isEmpty());
            byte[] replacement = {9, 0, 4, 8};
            store.write(positions.getFirst(), replacement);
            payloads.put(positions.getFirst(), replacement.clone());
            replacement[0] = 33;
            assertArrayEquals(payloads.get(positions.getFirst()), store.read(positions.getFirst()).orElseThrow());
        }
        Collections.reverse(positions);
        try (var reopened = open(temporary)) {
            for (var position : positions) { assertArrayEquals(payloads.get(position), reopened.read(position).orElseThrow()); }
            assertEquals(4, reopened.metrics().cubeCount());
        }
        try (var paths = Files.walk(temporary)) {
            assertEquals(4, paths.filter(path -> path.toString().endsWith(".ncube")).count());
        }
    }

    @Test void seedBoundsAndGeneratorIdentityAreNotSilentlyConverted() throws Exception {
        try (var store = open(temporary)) { store.write(new CubePosition(0, 0, 0), new byte[]{1}); }
        for (var wrong : java.util.List.of(CubeWorldDefinition.proposedPrimary(48, "cube-storage-test-v1"),
            CubeWorldDefinition.proposedPrimary(47, "other-generator"),
            new CubeWorldDefinition(47, 250000, 250000, -12288, 24560, 48, "cube-storage-test-v1"))) {
            assertThrows(IOException.class, () -> new CubeFileStore(temporary, wrong, 8L * 1024 * 1024, 65536));
        }
        try (var reopened = open(temporary)) { assertArrayEquals(new byte[]{1}, reopened.read(new CubePosition(0, 0, 0)).orElseThrow()); }
    }

    @Test void unsupportedOrUnversionedDirectoriesAndConcurrentOwnersFailExplicitly() throws Exception {
        try (var first = open(temporary)) { assertThrows(IOException.class, () -> open(temporary)); }
        var unknown = temporary.resolve("unversioned"); Files.createDirectories(unknown); Files.writeString(unknown.resolve("level.dat"), "old-world");
        assertThrows(IOException.class, () -> open(unknown));
        assertEquals("old-world", Files.readString(unknown.resolve("level.dat")));
    }

    @Test void budgetFailureLeavesPreviousCubeReadableAndNoPendingFiles() throws Exception {
        long initialCharge;
        var position = new CubePosition(0, 0, 0);
        try (var store = open(temporary)) { store.write(position, new byte[]{8}); initialCharge = store.metrics().accountedDiskBytes(); }
        try (var limited = new CubeFileStore(temporary, WORLD, initialCharge, 65536)) {
            assertThrows(IOException.class, () -> limited.write(position, new byte[]{9}));
            assertThrows(IOException.class, () -> limited.write(new CubePosition(1, 0, 0), new byte[]{9}));
            assertArrayEquals(new byte[]{8}, limited.read(position).orElseThrow());
            assertEquals(1, limited.metrics().cubeCount());
            assertEquals(initialCharge, limited.metrics().accountedDiskBytes());
        }
        try (var paths = Files.walk(temporary)) { assertFalse(paths.anyMatch(path -> path.toString().endsWith(".pending"))); }
    }

    @Test void envelopeCorruptionTruncationAndInflationLengthsAreRejected() throws Exception {
        var position = new CubePosition(0, 0, 0);
        try (var store = open(temporary)) {
            store.write(position, new byte[]{1, 2, 3});
            Path path;
            try (var paths = Files.walk(temporary)) { path = paths.filter(file -> file.toString().endsWith(".ncube")).findFirst().orElseThrow(); }
            byte[] original = Files.readAllBytes(path);
            try (var file = new RandomAccessFile(path.toFile(), "rw")) { file.seek(12); file.writeInt(565); }
            assertThrows(IOException.class, () -> store.read(position));
            Files.write(path, original);
            try (var file = new RandomAccessFile(path.toFile(), "rw")) { file.seek(20); file.writeInt(Integer.MAX_VALUE); }
            assertThrows(IOException.class, () -> store.read(position));
            Files.write(path, original);
            try (var file = new RandomAccessFile(path.toFile(), "rw")) { file.seek(24); file.writeInt(0); }
            assertThrows(IOException.class, () -> store.read(position));
            Files.write(path, java.util.Arrays.copyOf(original, original.length - 2));
            assertThrows(IOException.class, () -> store.read(position));
        }
    }

    @Test void explicitReplacementOfADamagedEmptyRecordDoesNotDoubleCountIt() throws Exception {
        var position = new CubePosition(0, 0, 0);
        try (var store = open(temporary)) { store.write(position, new byte[]{1}); }
        Path path;
        try (var paths = Files.walk(temporary)) { path = paths.filter(file -> file.toString().endsWith(".ncube")).findFirst().orElseThrow(); }
        Files.write(path, new byte[0]);
        try (var store = open(temporary)) {
            assertThrows(IOException.class, () -> store.read(position));
            assertEquals(1, store.metrics().cubeCount());
            store.write(position, new byte[]{2});
            assertEquals(1, store.metrics().cubeCount());
            assertArrayEquals(new byte[]{2}, store.read(position).orElseThrow());
        }
    }

    @Test void payloadAndWorldLimitsFailBeforeCreatingNewRecordsAndClosedStoresRejectWork() throws Exception {
        var store = open(temporary);
        assertTrue(WORLD.contains(CubePosition.fromBlock(0, 9048, 0)));
        assertTrue(WORLD.contains(CubePosition.fromBlock(0, -10952, 0)));
        assertTrue(WORLD.containsBlock(-125000, 9048, 124999));
        assertFalse(WORLD.containsBlock(-125001, 9048, 0));
        assertFalse(WORLD.containsBlock(125000, 9048, 0));
        assertThrows(IllegalArgumentException.class, () -> store.write(CubePosition.fromBlock(0, -12289, 0), new byte[]{1}));
        assertThrows(IllegalArgumentException.class, () -> store.read(CubePosition.fromBlock(200000, 0, 0)));
        assertThrows(IOException.class, () -> store.write(new CubePosition(0, 0, 0), new byte[65537]));
        assertEquals(0, store.metrics().cubeCount());
        store.close(); store.close();
        assertThrows(IllegalStateException.class, () -> store.read(new CubePosition(0, 0, 0)));
        assertThrows(IllegalStateException.class, () -> store.write(new CubePosition(0, 0, 0), new byte[]{1}));
    }
}
