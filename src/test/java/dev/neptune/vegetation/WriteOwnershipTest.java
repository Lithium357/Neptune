package dev.neptune.vegetation;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WriteOwnershipTest {
    @Test void everyScheduleSelectsTheSameMaterialAndCoordinatePriority() {
        var writes = new java.util.ArrayList<Integer>();
        for (int rank = 0; rank < 4; rank++) {
            for (int owner = 0; owner < 9; owner++) { writes.add(rank * 9 + owner); }
        }
        var random = new java.util.Random(177);
        for (int pass = 0; pass < 100; pass++) {
            java.util.Collections.shuffle(writes, random);
            var ownership = new WriteOwnership();
            int winner = -1;
            for (int write : writes) {
                if (ownership.accept(717, write / 9, write % 9)) { winner = write; }
            }
            assertEquals(35, winner);
            assertEquals(35, ownership.packed()[0] & 63);
        }
    }
    @Test void persistedPrioritiesContinueResolvingAfterReloadWithoutSharingState() {
        var original = new WriteOwnership();
        original.accept(0, 3, 4);
        original.accept(WriteOwnership.MAX_POSITION, 2, 7);
        var restored = WriteOwnership.unpack(original.packed());
        assertArrayEquals(original.packed(), restored.packed());
        assertFalse(restored.accept(0, 2, 8));
        assertTrue(restored.accept(0, 3, 8));
        assertFalse(original.accept(0, 3, 3));
        assertFalse(java.util.Arrays.equals(original.packed(), restored.packed()));
    }
    @Test void malformedPrioritiesAreRejectedRatherThanSilentlyChangingOwnership() {
        assertThrows(IllegalArgumentException.class, () -> WriteOwnership.unpack(new int[]{-1}));
        assertThrows(IllegalArgumentException.class, () -> WriteOwnership.unpack(new int[]{63}));
        assertThrows(IllegalArgumentException.class, () -> WriteOwnership.unpack(new int[]{64, 64}));
        assertThrows(IllegalArgumentException.class, () -> new WriteOwnership().accept(0, 4, 0));
        assertThrows(IllegalArgumentException.class, () -> new WriteOwnership().accept(WriteOwnership.MAX_POSITION + 1, 0, 0));
    }
}
