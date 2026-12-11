package dev.neptune.vegetation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class AtomicVegetationCandidatesTest {
    private static final AtomicVegetationCandidates.Pairing<String> PAIRING = new AtomicVegetationCandidates.Pairing<>() {
        @Override public int partnerOffset(String state) {
            if (state.endsWith("_lower")) { return 256; }
            return state.endsWith("_upper") ? -256 : 0;
        }
        @Override public boolean matches(String lower, String upper) {
            return lower.substring(0, lower.length() - 6).equals(upper.substring(0, upper.length() - 6));
        }
        @Override public int chainStep(String state) { return state.startsWith("kelp_") ? 256 : 0; }
        @Override public boolean sameChain(String lower, String upper) {
            return lower.startsWith("kelp_") && upper.startsWith("kelp_");
        }
        @Override public boolean completeChain(List<String> states) {
            if (!states.getLast().equals("kelp_head")) { return false; }
            return states.subList(0, states.size() - 1).stream().allMatch(state -> state.equals("kelp_body"));
        }
    };

    @Test void laterCanopyRejectsBothHalvesAndRevealsRetainedAlternativesInEveryOrder() {
        // The higher fern overlaps and initially hides the lower-priority fern. A canopy
        // touches only its upper cell: the first fern must reappear complete after resolution.
        var batches = List.of(pair(0, 1, "fern"), pair(256, 2, "grass"),
            List.of(write(512, 3, 3, "leaves")), List.of(write(256, 1, 0, "flower")));
        Map<Integer, AtomicVegetationCandidates.Candidate<String>> expected = null;
        var random = new Random(177);
        for (int pass = 0; pass < 100; pass++) {
            var order = new ArrayList<>(batches);
            java.util.Collections.shuffle(order, random);
            var catalog = catalog();
            for (var batch : order) {
                catalog.addAll(batch);
                catalog.resolve(PAIRING, (pair, projected) -> true);
                // Simulate interruption/reload at every arrival, preserving losing alternatives.
                var restored = catalog();
                restored.addAll(catalog.snapshot());
                catalog = restored;
            }
            var result = catalog.resolve(PAIRING, (pair, projected) -> true);
            assertEquals("fern_lower", result.get(0).state());
            assertEquals("fern_upper", result.get(256).state());
            assertEquals("leaves", result.get(512).state());
            if (expected == null) { expected = result; }
            assertEquals(expected, result);
            assertEquals(6, catalog.size(), "Losing halves and the hidden flower remain candidates");
        }
    }

    @Test void directLowerHalfCanopyConflictCannotLeaveAnOrphanAndPreservesHealthyPlant() {
        var catalog = catalog();
        catalog.addAll(pair(0, 4, "fern"));
        catalog.addAll(pair(1, 2, "flower"));
        catalog.addAll(List.of(write(0, 3, 5, "leaves")));
        var result = catalog.resolve(PAIRING, (pair, projected) -> true);
        assertEquals("leaves", result.get(0).state());
        assertFalse(result.containsKey(256), "No orphan upper is selected; caller restores immutable fallback");
        assertEquals("flower_lower", result.get(1).state());
        assertEquals("flower_upper", result.get(257).state());
        assertEquals(5, catalog.size(), "Conflicting plant is retained as a complete proposal");
    }

    @Test void incompleteOrMismatchedOwnerFinalMapsNeverBecomeStandaloneHalves() {
        var catalog = catalog();
        catalog.addAll(List.of(write(0, 1, 2, "fern_lower"), write(256, 3, 2, "leaves"),
            write(1, 1, 2, "fern_lower"), write(257, 1, 2, "grass_upper"),
            write(258, 1, 3, "fern_upper"), write(3, 4, 2, "log")));
        var result = catalog.resolve(PAIRING, (pair, projected) -> true);
        assertEquals(2, result.size());
        assertEquals("leaves", result.get(256).state());
        assertEquals("log", result.get(3).state());
    }

    @Test void nativeValidationSeesBothHalvesAndFinalSoilThenSelectsFallback() {
        var catalog = catalog();
        catalog.addAll(pair(256, 5, "fern"));
        catalog.addAll(List.of(write(0, 1, 0, "dirt"), write(0, 4, 6, "log"), write(512, 1, 1, "flower")));
        int[] inspected = {0};
        var result = catalog.resolve(PAIRING, (pair, projected) -> {
            inspected[0]++;
            assertEquals("fern_lower", projected.get(256).state());
            assertEquals("fern_upper", projected.get(512).state());
            return projected.get(0).state().equals("dirt");
        });
        assertEquals(1, inspected[0]);
        assertEquals("log", result.get(0).state());
        assertFalse(result.containsKey(256));
        assertEquals("flower", result.get(512).state(), "A blocked singleton is restored instead of erased");
    }

    @Test void invalidHighPairAllowsCompleteLowerPairAndRejectionsAreNotRemembered() {
        var catalog = catalog();
        catalog.addAll(pair(0, 1, "fern"));
        catalog.addAll(pair(256, 5, "grass"));
        var result = catalog.resolve(PAIRING, (pair, projected) -> pair.getFirst().owner() != 5);
        assertEquals("fern_lower", result.get(0).state());
        assertEquals("fern_upper", result.get(256).state());
        var later = catalog.resolve(PAIRING, (pair, projected) -> true);
        assertEquals("grass_lower", later.get(256).state());
        assertEquals("grass_upper", later.get(512).state());
        assertFalse(later.containsKey(0));
    }

    @Test void ownerKeysBudgetsAndConflictingReplaysAreCheckedWithoutPartialMutation() {
        var catalog = new AtomicVegetationCandidates<String>(1023, 2);
        catalog.addAll(List.of(write(0, 1, 0, "flower")));
        catalog.addAll(List.of(write(0, 1, 0, "flower")));
        assertEquals(1, catalog.size(), "Exact owner replay is idempotent");
        assertThrows(IllegalArgumentException.class, () -> catalog.addAll(List.of(write(0, 1, 0, "other"))));
        assertThrows(IllegalArgumentException.class, () -> catalog.addAll(List.of(write(1024, 1, 0, "flower"))));
        assertThrows(IllegalStateException.class, () -> catalog.addAll(List.of(write(1, 1, 1, "a"), write(2, 1, 2, "b"))));
        assertEquals(1, catalog.size());
        catalog.addAll(List.of(write(0, 1, 8, "other")));
        assertEquals(2, catalog.size());
        assertEquals("other", catalog.resolve(PAIRING, (pair, projected) -> true).get(0).state());
    }

    @Test void allNineOwnersRemainBoundedAndSnapshotDoesNotShareMutableState() {
        var catalog = catalog();
        for (int owner = 0; owner < 9; owner++) { catalog.addAll(List.of(write(5, 1, owner, "flower" + owner))); }
        var snapshot = catalog.snapshot();
        assertEquals(9, snapshot.size());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.clear());
        assertEquals(8, catalog.resolve(PAIRING, (pair, projected) -> true).get(5).owner());
        assertThrows(IllegalArgumentException.class, () -> write(5, 1, 9, "flower"));
    }

    @Test void replacingAnOwnerBatchAfterReloadRemovesOldHalvesAndRevivesOtherOwners() {
        var catalog = catalog();
        catalog.addAll(pair(0, 1, "fern"));
        catalog.addAll(pair(256, 5, "grass"));
        var restored = catalog();
        restored.addAll(catalog.snapshot());
        restored.replaceOwner(5, List.of(write(512, 3, 5, "leaves")));
        var result = restored.resolve(PAIRING, (pair, projected) -> true);
        assertEquals("fern_lower", result.get(0).state());
        assertEquals("fern_upper", result.get(256).state());
        assertEquals("leaves", result.get(512).state());
        assertEquals(3, restored.size());
        assertEquals(4, catalog.size(), "Reload snapshots do not share catalog state");
        var snapshot = restored.snapshot();
        assertThrows(IllegalArgumentException.class, () -> restored.replaceOwner(5, pair(0, 1, "fern")));
        assertEquals(snapshot, restored.snapshot(), "Invalid replacement is atomic");
        restored.replaceOwner(5, List.of());
        assertEquals(2, restored.size());
    }

    @Test void seagrassClaimingKelpBaseRejectsWholeColumnAndPreservesOtherAlternatives() {
        var catalog = catalog();
        catalog.addAll(kelpColumn(4));
        catalog.addAll(List.of(write(0, 1, 7, "seagrass"), write(256, 1, 1, "flower")));
        var result = catalog.resolve(PAIRING, (group, projected) -> true);
        assertEquals("seagrass", result.get(0).state());
        assertEquals("flower", result.get(256).state());
        assertFalse(result.containsKey(512), "The unsupported kelp head cannot survive a clipped base");
        assertEquals(5, catalog.size(), "Every kelp alternative remains persisted");
    }

    @Test void rejectedHigherPairRevivesAnEntireHiddenKelpColumn() {
        var catalog = catalog();
        catalog.addAll(kelpColumn(4));
        catalog.addAll(pair(0, 7, "seagrass"));
        var result = catalog.resolve(PAIRING, (group, projected) -> {
            if (group.getFirst().state().startsWith("seagrass")) { return false; }
            assertEquals(3, group.size());
            for (var member : group) { assertEquals(member, projected.get(member.position())); }
            return true;
        });
        assertEquals("kelp_body", result.get(0).state());
        assertEquals("kelp_body", result.get(256).state());
        assertEquals("kelp_head", result.get(512).state());
        assertEquals(5, catalog.size());
    }

    @Test void kelpColumnsResolveIdenticallyAcrossShuffledArrivalAndInterruptedReplay() {
        var batches = List.of(kelpColumn(4), pair(0, 7, "seagrass"), List.of(write(768, 3, 5, "leaves")));
        var random = new Random(8907);
        Map<Integer, AtomicVegetationCandidates.Candidate<String>> expected = null;
        for (int pass = 0; pass < 50; pass++) {
            var order = new ArrayList<>(batches);
            java.util.Collections.shuffle(order, random);
            var catalog = catalog();
            for (var batch : order) {
                catalog.addAll(batch);
                catalog.resolve(PAIRING, (group, projected) -> !group.getFirst().state().startsWith("seagrass"));
                var reloaded = catalog();
                reloaded.addAll(catalog.snapshot());
                catalog = reloaded;
            }
            var result = catalog.resolve(PAIRING, (group, projected) -> !group.getFirst().state().startsWith("seagrass"));
            assertEquals(4, result.size());
            assertEquals("kelp_head", result.get(512).state());
            if (expected == null) { expected = result; }
            assertEquals(expected, result);
        }
    }

    @Test void isolatedKelpHeadStillRequiresNativeValidationAndCannotSkipAnUnsupportedGap() {
        var catalog = catalog();
        catalog.addAll(List.of(write(0, 1, 4, "kelp_body"), write(512, 1, 4, "kelp_head"), write(512, 1, 1, "flower")));
        var result = catalog.resolve(PAIRING, (group, projected) -> {
            assertEquals(1, group.size());
            return group.getFirst().position() == 0 || projected.containsKey(group.getFirst().position() - 256);
        });
        assertFalse(result.containsKey(0), "Body-only fragment is retained but cannot masquerade as a complete native column");
        assertEquals("flower", result.get(512).state());
    }

    @Test void adjacentKelpCandidatesFromDifferentOwnersOrRanksAreSeparateValidatedProposals() {
        var catalog = catalog();
        catalog.addAll(List.of(write(0, 1, 4, "kelp_head"), write(256, 1, 5, "kelp_head"), write(512, 2, 5, "kelp_head")));
        int[] groups = {0};
        var result = catalog.resolve(PAIRING, (group, projected) -> {
            groups[0]++;
            assertEquals(1, group.size());
            return true;
        });
        assertEquals(3, groups[0]);
        assertEquals(3, result.size());
    }

    @Test void overwrittenTerminalHeadDoesNotTurnRetainedBodyFragmentIntoACompleteColumn() {
        var catalog = catalog();
        catalog.addAll(List.of(write(0, 1, 4, "kelp_body"), write(256, 1, 4, "kelp_body"),
            write(512, 4, 4, "log"), write(0, 1, 1, "flower")));
        var result = catalog.resolve(PAIRING, (group, projected) -> {
            fail("An incomplete kelp column must not be offered as a complete proposal");
            return true;
        });
        assertEquals("flower", result.get(0).state());
        assertFalse(result.containsKey(256));
        assertEquals("log", result.get(512).state());
        assertEquals(4, catalog.size());
    }

    private static List<AtomicVegetationCandidates.Candidate<String>> kelpColumn(int owner) {
        return List.of(write(0, 1, owner, "kelp_body"), write(256, 1, owner, "kelp_body"), write(512, 1, owner, "kelp_head"));
    }

    private static AtomicVegetationCandidates<String> catalog() { return new AtomicVegetationCandidates<>(4095, 4096); }
    private static AtomicVegetationCandidates.Candidate<String> write(int position, int rank, int owner, String state) {
        return new AtomicVegetationCandidates.Candidate<>(position, rank, owner, state);
    }
    private static List<AtomicVegetationCandidates.Candidate<String>> pair(int position, int owner, String name) {
        return List.of(write(position, 1, owner, name + "_lower"), write(position + 256, 1, owner, name + "_upper"));
    }
}
