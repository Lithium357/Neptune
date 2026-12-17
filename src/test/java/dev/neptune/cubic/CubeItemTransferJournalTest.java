package dev.neptune.cubic;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class CubeItemTransferJournalTest {
    @TempDir Path directory;
    private final CubeWorldDefinition world = CubeWorldDefinition.proposedPrimary(1313165396L, "item-transfer-test-v1");
    private CubeItemTransferJournal open() throws IOException { return new CubeItemTransferJournal(directory, world, 65536); }
    private CubeItemTransferJournal.Intent intent(CubeItemTransferJournal.Kind kind, int y) {
        return new CubeItemTransferJournal.Intent(1, UUID.randomUUID(), UUID.randomUUID(), kind, 2, CubePosition.fromBlock(-17, y, 0), UUID.randomUUID(), "encoded-stack", "AA==", "AQ==");
    }
    @Test void dropAndPickupIntentRetainIdentityAcrossRealCloseAndReopen() throws Exception {
        for (var kind : new CubeItemTransferJournal.Kind[] {CubeItemTransferJournal.Kind.DROP, CubeItemTransferJournal.Kind.PICKUP}) {
            var value = intent(kind, kind == CubeItemTransferJournal.Kind.DROP ? 9048 : -10952);
            try (var journal = open()) {
                assertTrue(journal.pending().isEmpty()); journal.prepare(value);
                assertThrows(IOException.class, () -> journal.prepare(intent(kind, 9048)));
                assertThrows(IOException.class, () -> journal.clear(UUID.randomUUID()));
            }
            try (var journal = open()) { assertEquals(value, journal.pending().orElseThrow()); journal.clear(value.id()); }
            try (var journal = open()) { assertTrue(journal.pending().isEmpty()); }
        }
    }
    @Test void wrongWorldAndSecondOwnerCannotAdoptTheReservedStack() throws Exception {
        var value = intent(CubeItemTransferJournal.Kind.DROP, 9048);
        try (var journal = open()) {
            journal.prepare(value); assertThrows(IOException.class, this::open);
        }
        assertThrows(IOException.class, () -> new CubeItemTransferJournal(directory, CubeWorldDefinition.proposedPrimary(9, "another-world"), 65536));
        try (var journal = open()) { assertEquals(value, journal.pending().orElseThrow()); }
    }
    @Test void maximumNativeComponentAndItemEncodingsFitTheDurableEnvelope() throws Exception {
        int payload = 1048576;
        var base64 = java.util.Base64.getEncoder().encodeToString(new byte[payload]);
        var value = new CubeItemTransferJournal.Intent(1, UUID.randomUUID(), UUID.randomUUID(), CubeItemTransferJournal.Kind.DROP,
            0, CubePosition.fromBlock(0, 9048, 0), UUID.randomUUID(), base64, base64, base64.substring(0, base64.length() - 4) + "AQ==");
        try (var journal = new CubeItemTransferJournal(directory, world, payload)) { journal.prepare(value); }
        try (var journal = new CubeItemTransferJournal(directory, world, payload)) {
            assertEquals(value, journal.pending().orElseThrow()); journal.clear(value.id());
        }
        try (var journal = new CubeItemTransferJournal(directory, world, payload)) { assertTrue(journal.pending().isEmpty()); }
    }
    private CubeItemTransferJournal.Intent mining(int x, int y) {
        return new CubeItemTransferJournal.Intent(2, UUID.randomUUID(), UUID.randomUUID(), CubeItemTransferJournal.Kind.MINE, 1,
            CubePosition.fromBlock(x, y, 0), UUID.randomUUID(), "original-tool", "AA==", "AQ==",
            new CubeItemTransferJournal.Mining(x, y, 0, "native-block", "worn-tool", 1));
    }
    @Test void miningDecisionRequiresExplicitSupportAndSurvivesReopeningWithoutLosingEscrow() throws Exception {
        var value = mining(-17, -10952);
        try (var journal = open()) { assertThrows(IOException.class, () -> journal.prepare(value)); }
        try (var journal = new CubeItemTransferJournal(directory, world, 65536, true)) { journal.prepare(value); }
        assertThrows(IOException.class, this::open);
        try (var journal = new CubeItemTransferJournal(directory, world, 65536, true)) { assertEquals(value, journal.pending().orElseThrow()); journal.clear(value.id()); }
        try (var journal = open()) { assertTrue(journal.pending().isEmpty()); }
    }
    @Test void miningCoordinatesAndFormatsCannotDisagreeWithTheirCubeOrWorld() throws Exception {
        var value = mining(-17, 9048);
        assertThrows(IllegalArgumentException.class, () -> new CubeItemTransferJournal.Intent(1, value.id(), value.player(), value.kind(), value.slot(), value.cube(), value.entity(),
            value.item(), value.before(), value.after(), value.mining()));
        assertThrows(IllegalArgumentException.class, () -> new CubeItemTransferJournal.Intent(2, value.id(), value.player(), value.kind(), value.slot(), new CubePosition(0, 0, 0), value.entity(),
            value.item(), value.before(), value.after(), value.mining()));
        try (var journal = new CubeItemTransferJournal(directory, world, 65536, true)) {
            assertThrows(IOException.class, () -> journal.prepare(mining(125000, 9048)));
            assertTrue(journal.pending().isEmpty());
        }
    }
}
