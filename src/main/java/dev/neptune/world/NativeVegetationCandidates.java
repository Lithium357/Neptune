package dev.neptune.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.neptune.vegetation.AtomicVegetationCandidates;
import dev.neptune.vegetation.WriteOwnership;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PitcherCropBlock;
import net.minecraft.block.TallPlantBlock;
import net.minecraft.block.enums.DoubleBlockHalf;

import java.util.List;
import java.util.Map;

/**
 * Versioned, named-state persistence for final native vegetation owner proposals.
 * TallPlantBlock (including large ferns, tall grass, flowers and tall seagrass) is atomic,
 * as are contiguous same-owner kelp columns with body blocks followed by one terminal head.
 * Incomplete body-only fragments remain in the catalog but are not placed. Vines retain separate attachment
 * reconciliation; cactus, bamboo and sugar cane are not grouped by this adapter.
 */
public final class NativeVegetationCandidates {
    public static final int FORMAT = 1;
    public record NativeWrite(BlockState state, int flags, int depth) {
        public NativeWrite {
            java.util.Objects.requireNonNull(state, "Native vegetation state");
            if (depth < 0) { throw new IllegalArgumentException("Invalid native vegetation write depth"); }
        }
        private static final Codec<NativeWrite> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockState.CODEC.fieldOf("state").forGetter(NativeWrite::state),
            Codec.INT.fieldOf("flags").forGetter(NativeWrite::flags),
            Codec.intRange(0, Integer.MAX_VALUE).fieldOf("depth").forGetter(NativeWrite::depth)
        ).apply(instance, NativeWrite::new));
    }

    private static final Codec<AtomicVegetationCandidates.Candidate<NativeWrite>> CANDIDATE_CODEC =
        RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(0, WriteOwnership.MAX_POSITION).fieldOf("position")
                .forGetter(AtomicVegetationCandidates.Candidate<NativeWrite>::position),
            Codec.intRange(0, 4).fieldOf("rank").forGetter(AtomicVegetationCandidates.Candidate<NativeWrite>::rank),
            Codec.intRange(0, 8).fieldOf("owner").forGetter(AtomicVegetationCandidates.Candidate<NativeWrite>::owner),
            NativeWrite.CODEC.fieldOf("write").forGetter(AtomicVegetationCandidates.Candidate<NativeWrite>::state)
        ).apply(instance, AtomicVegetationCandidates.Candidate::new));

    private record Saved(int format, int maximumOwnerWrites, List<AtomicVegetationCandidates.Candidate<NativeWrite>> candidates) { }
    private static final Codec<Saved> SAVED_CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.intRange(FORMAT, FORMAT).fieldOf("format").forGetter(Saved::format),
        Codec.intRange(1024, WriteOwnership.MAX_POSITION + 1).fieldOf("maximum_owner_writes").forGetter(Saved::maximumOwnerWrites),
        CANDIDATE_CODEC.listOf(0, (WriteOwnership.MAX_POSITION + 1) * 9).fieldOf("candidates").forGetter(Saved::candidates)
    ).apply(instance, Saved::new));

    public static final Codec<NativeVegetationCandidates> CODEC = SAVED_CODEC.comapFlatMap(saved -> {
        try {
            var result = new NativeVegetationCandidates(saved.maximumOwnerWrites());
            if (saved.candidates().stream().map(candidate -> candidate.position() * 9 + candidate.owner()).distinct().count()
                != saved.candidates().size()) {
                return DataResult.error(() -> "Duplicate persisted vegetation candidate");
            }
            result.addAll(saved.candidates());
            return DataResult.success(result);
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return DataResult.error(() -> "Invalid persisted vegetation candidates: " + invalid.getMessage());
        }
    }, value -> new Saved(FORMAT, value.maximumOwnerWrites, value.snapshot()));

    private static final AtomicVegetationCandidates.Pairing<NativeWrite> PAIRING = new AtomicVegetationCandidates.Pairing<>() {
        @Override public int partnerOffset(NativeWrite write) {
            if (!(write.state().getBlock() instanceof TallPlantBlock)) { return 0; }
            if (write.state().getBlock() instanceof PitcherCropBlock
                && write.state().get(TallPlantBlock.HALF) == DoubleBlockHalf.LOWER
                && write.state().get(PitcherCropBlock.AGE) < 3) { return 0; }
            return write.state().get(TallPlantBlock.HALF) == DoubleBlockHalf.LOWER ? 256 : -256;
        }
        @Override public boolean matches(NativeWrite lower, NativeWrite upper) {
            return lower.state().isOf(upper.state().getBlock());
        }
        @Override public int chainStep(NativeWrite write) {
            return write.state().isOf(Blocks.KELP) || write.state().isOf(Blocks.KELP_PLANT) ? 256 : 0;
        }
        @Override public boolean sameChain(NativeWrite lower, NativeWrite upper) {
            return chainStep(lower) == 256 && chainStep(upper) == 256;
        }
        @Override public boolean completeChain(List<NativeWrite> states) {
            if (!states.getLast().state().isOf(Blocks.KELP)) { return false; }
            for (int index = 0; index < states.size() - 1; index++) {
                if (!states.get(index).state().isOf(Blocks.KELP_PLANT)) { return false; }
            }
            return true;
        }
    };

    private final int maximumOwnerWrites;
    private final AtomicVegetationCandidates<NativeWrite> catalog;

    public NativeVegetationCandidates(int maximumOwnerWrites) {
        if (maximumOwnerWrites < 1024 || maximumOwnerWrites > WriteOwnership.MAX_POSITION + 1) {
            throw new IllegalArgumentException("Invalid native vegetation candidate owner budget");
        }
        this.maximumOwnerWrites = maximumOwnerWrites;
        catalog = new AtomicVegetationCandidates<>(WriteOwnership.MAX_POSITION, maximumOwnerWrites * 9);
    }

    public synchronized void addAll(List<AtomicVegetationCandidates.Candidate<NativeWrite>> additions) {
        int[] counts = new int[9];
        var keys = new java.util.HashSet<Integer>();
        for (var candidate : catalog.snapshot()) {
            counts[candidate.owner()]++;
            keys.add(candidate.position() * 9 + candidate.owner());
        }
        for (var candidate : additions) {
            if (keys.add(candidate.position() * 9 + candidate.owner()) && ++counts[candidate.owner()] > maximumOwnerWrites) {
                throw new IllegalStateException("Native vegetation owner exceeded persisted candidate budget " + maximumOwnerWrites);
            }
        }
        catalog.addAll(additions);
    }

    public synchronized List<AtomicVegetationCandidates.Candidate<NativeWrite>> snapshot() { return catalog.snapshot(); }

    public synchronized int[] positions() { return catalog.snapshot().stream().mapToInt(AtomicVegetationCandidates.Candidate::position).distinct().toArray(); }

    public synchronized void replaceOwner(int owner, List<AtomicVegetationCandidates.Candidate<NativeWrite>> replacement) {
        if (replacement.stream().map(AtomicVegetationCandidates.Candidate::position).distinct().count() > maximumOwnerWrites) {
            throw new IllegalStateException("Native vegetation replacement exceeded persisted candidate owner budget " + maximumOwnerWrites);
        }
        catalog.replaceOwner(owner, replacement);
    }

    /** Validator must invoke native canPlaceAt for every pair/column member against this projected overlay. */
    public synchronized Map<Integer, AtomicVegetationCandidates.Candidate<NativeWrite>> resolve(
        AtomicVegetationCandidates.Validator<NativeWrite> validator) {
        return catalog.resolve(PAIRING, validator);
    }
}
