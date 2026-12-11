package dev.neptune.vegetation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Final per-owner proposals, retained even while another proposal wins. Resolution is a pure
 * function of this catalog, so a later canopy can invalidate an entire plant without losing
 * alternatives hidden by either of its halves. This class contains no Minecraft/world objects.
 */
public final class AtomicVegetationCandidates<S> {
    public record Candidate<S>(int position, int rank, int owner, S state) {
        public Candidate {
            if (position < 0 || rank < 0 || rank > 4 || owner < 0 || owner > 8) {
                throw new IllegalArgumentException("Invalid vegetation candidate");
            }
            Objects.requireNonNull(state, "Candidate state");
        }
        public int priority() { return rank * 9 + owner; }
    }

    public interface Pairing<S> {
        /** Zero for singles, positive offset for a lower half, negative for an upper half. */
        int partnerOffset(S state);
        boolean matches(S lower, S upper);
        /** Positive stride for a contiguous vertical growth family; zero keeps ordinary pair/single handling. */
        default int chainStep(S state) { return 0; }
        default boolean sameChain(S lower, S upper) { return false; }
        default boolean completeChain(List<S> states) { return true; }
    }

    @FunctionalInterface
    public interface Validator<S> {
        /** Inspect every member against the complete projection, with immutable reference fallback supplied by the caller. */
        boolean valid(List<Candidate<S>> group, Map<Integer, Candidate<S>> projected);
    }

    private record Proposal<S>(List<Candidate<S>> members, boolean validate) {
        int priority() { return members.getFirst().priority(); }
        int position() { return members.getFirst().position(); }
    }

    private final int maximumPosition;
    private final int maximumEntries;
    private final Map<Integer, Candidate<S>> candidates = new HashMap<>();

    public AtomicVegetationCandidates(int maximumPosition, int maximumEntries) {
        if (maximumPosition < 0 || maximumPosition > Integer.MAX_VALUE / 9 - 1 || maximumEntries < 1
            || maximumEntries > (maximumPosition + 1) * 9) {
            throw new IllegalArgumentException("Invalid vegetation candidate bounds");
        }
        this.maximumPosition = maximumPosition;
        this.maximumEntries = maximumEntries;
    }

    /** Owner batches must contain their final writes, not intermediate native setBlockState calls. */
    public void addAll(List<Candidate<S>> additions) {
        var staged = new HashMap<Integer, Candidate<S>>();
        for (var candidate : additions) {
            if (candidate.position() > maximumPosition) { throw new IllegalArgumentException("Vegetation candidate outside chunk"); }
            int key = candidate.position() * 9 + candidate.owner();
            var prior = staged.putIfAbsent(key, candidate);
            if (prior == null) { prior = candidates.get(key); }
            if (prior != null && !prior.equals(candidate)) {
                throw new IllegalArgumentException("Conflicting final vegetation writes for one owner and position");
            }
        }
        long additionsCount = staged.keySet().stream().filter(key -> !candidates.containsKey(key)).count();
        if (candidates.size() + additionsCount > maximumEntries) {
            throw new IllegalStateException("Vegetation candidate catalog exceeded configured bound " + maximumEntries);
        }
        candidates.putAll(staged);
    }

    /** Replace a complete owner batch atomically, including removal of its vanished positions. */
    public void replaceOwner(int owner, List<Candidate<S>> replacement) {
        if (owner < 0 || owner > 8 || replacement.stream().anyMatch(candidate -> candidate.owner() != owner)) {
            throw new IllegalArgumentException("Replacement batch must contain one valid vegetation owner");
        }
        var staged = new AtomicVegetationCandidates<S>(maximumPosition, maximumEntries);
        staged.addAll(candidates.values().stream().filter(candidate -> candidate.owner() != owner).toList());
        staged.addAll(replacement);
        candidates.clear();
        candidates.putAll(staged.candidates);
    }

    /** Sorted snapshots make persistence independent of hash-map iteration and arrival order. */
    public List<Candidate<S>> snapshot() {
        return candidates.values().stream().sorted(Comparator.comparingInt(Candidate<S>::position)
            .thenComparingInt(Candidate<S>::owner)).toList();
    }

    public int size() { return candidates.size(); }

    /**
     * Higher material/owner priorities claim first. Pairs and connected columns claim all cells or none.
     * Native validity is checked against the complete projected result, then invalid proposals are
     * excluded and alternatives are resolved again. No result or rejection survives the call.
     */
    public Map<Integer, Candidate<S>> resolve(Pairing<S> pairing, Validator<S> validator) {
        var proposals = new ArrayList<Proposal<S>>();
        for (var candidate : candidates.values()) {
            int chainStep = pairing.chainStep(candidate.state());
            if (chainStep < 0) { throw new IllegalArgumentException("Vegetation chain stride must be positive"); }
            if (chainStep > 0) {
                var previous = candidate.position() >= chainStep
                    ? candidates.get((candidate.position() - chainStep) * 9 + candidate.owner()) : null;
                if (previous != null && previous.rank() == candidate.rank()
                    && pairing.chainStep(previous.state()) == chainStep
                    && pairing.sameChain(previous.state(), candidate.state())) { continue; }
                var members = new ArrayList<Candidate<S>>();
                var member = candidate;
                while (true) {
                    members.add(member);
                    if (member.position() > maximumPosition - chainStep) { break; }
                    var next = candidates.get((member.position() + chainStep) * 9 + candidate.owner());
                    if (next == null || next.rank() != candidate.rank() || pairing.chainStep(next.state()) != chainStep
                        || !pairing.sameChain(member.state(), next.state())) { break; }
                    member = next;
                }
                if (pairing.completeChain(members.stream().map(Candidate::state).toList())) {
                    proposals.add(new Proposal<>(List.copyOf(members), true));
                }
                continue;
            }
            int offset = pairing.partnerOffset(candidate.state());
            if (offset == 0) {
                proposals.add(new Proposal<>(List.of(candidate), false));
            } else if (offset > 0 && candidate.position() <= maximumPosition - offset) {
                var partner = candidates.get((candidate.position() + offset) * 9 + candidate.owner());
                if (partner != null && partner.rank() == candidate.rank()
                    && pairing.partnerOffset(partner.state()) == -offset
                    && pairing.matches(candidate.state(), partner.state())) {
                    proposals.add(new Proposal<>(List.of(candidate, partner), true));
                }
            }
        }
        proposals.sort(Comparator.comparingInt(Proposal<S>::priority).reversed()
            .thenComparingInt(Proposal<S>::position));
        Set<Proposal<S>> rejected = new HashSet<>();
        while (true) {
            var projected = new HashMap<Integer, Candidate<S>>();
            var acceptedGroups = new ArrayList<Proposal<S>>();
            for (var proposal : proposals) {
                if (rejected.contains(proposal)
                    || proposal.members().stream().anyMatch(member -> projected.containsKey(member.position()))) {
                    continue;
                }
                for (var member : proposal.members()) { projected.put(member.position(), member); }
                if (proposal.validate()) { acceptedGroups.add(proposal); }
            }
            var view = Map.copyOf(projected);
            boolean invalid = false;
            for (var group : acceptedGroups) {
                if (!validator.valid(group.members(), view)) {
                    rejected.add(group);
                    invalid = true;
                }
            }
            if (!invalid) { return view; }
        }
    }
}
