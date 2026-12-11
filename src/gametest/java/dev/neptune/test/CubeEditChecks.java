package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.world.cubic.NativeCubeRepository;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/** Ordered durable palette edits, not block events or gameplay-world mutation. */
public final class CubeEditChecks {
    private static final long DISK_BYTES = 16L * 1048576;
    private static final CubeResidency.Limits LIMITS = new CubeResidency.Limits(64L * 1048576, 1048576,
        64L * 1048576, 32L * 1048576, 2, 16, 64);
    private CubeEditChecks() { }

    public static void verify(PalettesFactory palettes, Path output) {
        long started = System.nanoTime();
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-cube-edit-diagnostic-v1");
        var highBlock = new BlockPos(7, 9048, 11);
        var lowBlock = new BlockPos(7, -10952, 11);
        var high = CubePosition.fromBlock(7, 9048, 11);
        var low = CubePosition.fromBlock(7, -10952, 11);
        var upper = new CubePosition(high.x(), high.y() + 1, high.z());
        var lowerFace = new BlockPos(high.minBlockX(), high.minBlockY() + 15, high.minBlockZ());
        var upperFace = lowerFace.up();
        try {
            Files.createDirectories(output);
            var directory = Files.createTempDirectory(output, "native-cube-edits-");
            try (var repository = new NativeCubeRepository(directory, definition, DISK_BYTES, LIMITS, palettes, position -> {
                require(position.equals(high) || position.equals(low) || position.equals(upper), "Only three requested edit cubes are generated");
                return solid(position, palettes);
            })) {
                var highLease = repository.acquire(high).get(5, TimeUnit.SECONDS);
                var lowLease = repository.acquire(low).get(5, TimeUnit.SECONDS);
                var upperLease = repository.acquire(upper).get(5, TimeUnit.SECONDS);
                try {
                    var before = highLease.value();
                    var first = repository.setBlock(highLease, highBlock, Blocks.GOLD_BLOCK.getDefaultState());
                    var second = repository.setBlock(highLease, highBlock, Blocks.DIAMOND_BLOCK.getDefaultState());
                    require(first.get(5, TimeUnit.SECONDS).blockState(7, 8, 11).isOf(Blocks.GOLD_BLOCK), "First edit receipt represents its committed immutable version");
                    require(second.get(5, TimeUnit.SECONDS).blockState(7, 8, 11).isOf(Blocks.DIAMOND_BLOCK), "Later admitted edit commits after earlier edit");
                    require(before.blockState(7, 8, 11).isOf(Blocks.STONE), "Previously captured snapshot remains immutable");
                    require(repository.view().getBlockState(highBlock).isOf(Blocks.DIAMOND_BLOCK), "Live leased view observes latest committed version");
                    repository.setBlocks(highLease, List.of(
                        new NativeCubeRepository.BlockEdit(0, 15, 0, Blocks.GOLD_BLOCK.getDefaultState()),
                        new NativeCubeRepository.BlockEdit(1, 15, 0, Blocks.GLASS.getDefaultState()))).get(5, TimeUnit.SECONDS);
                    repository.setBlock(upperLease, upperFace, Blocks.EMERALD_BLOCK.getDefaultState()).get(5, TimeUnit.SECONDS);
                    repository.setBlock(lowLease, lowBlock, Blocks.BLUE_ICE.getDefaultState()).get(5, TimeUnit.SECONDS);
                    require(repository.view().getBlockState(lowerFace).isOf(Blocks.GOLD_BLOCK)
                        && repository.view().getBlockState(upperFace).isOf(Blocks.EMERALD_BLOCK), "Adjacent cube-face edits retain independent absolute Y");
                    require(repository.residencyMetrics().committedWrites() == 5 && repository.residencyMetrics().pendingWrites() == 0,
                        "All five acknowledged palette transactions are committed");
                    try { repository.setBlock(highLease, highBlock, Blocks.CHEST.getDefaultState()); throw new AssertionError("Unsupported container placement must be rejected"); }
                    catch (UnsupportedOperationException expected) { }
                    try { repository.setBlock(highLease, lowBlock, Blocks.GOLD_BLOCK.getDefaultState()); throw new AssertionError("Wrong cube edit must be rejected"); }
                    catch (IllegalArgumentException expected) { }
                    var finalWrite = repository.setBlock(highLease, highBlock, Blocks.IRON_BLOCK.getDefaultState());
                    highLease.close(); lowLease.close(); upperLease.close();
                    repository.close();
                    require(finalWrite.get(5, TimeUnit.SECONDS).blockState(7, 8, 11).isOf(Blocks.IRON_BLOCK), "Shutdown drains accepted edit after user lease release");
                    require(repository.residencyMetrics().committedWrites() == 6 && repository.residencyMetrics().pendingWrites() == 0,
                        "Successful shutdown reports every accepted edit settled");
                    NeptuneMod.LOGGER.info("NATIVE CUBE EDIT DRAIN PASS: six committed transactions, three cube records, closed lease during final write, metrics={}", repository.residencyMetrics());
                } finally { highLease.close(); lowLease.close(); upperLease.close(); }
            }
            try (var reopened = new NativeCubeRepository(directory, definition, DISK_BYTES, LIMITS, palettes,
                position -> { throw new AssertionError("Edited cubes must restore from disk without regeneration"); })) {
                try (var a = reopened.acquire(high).get(5, TimeUnit.SECONDS);
                     var b = reopened.acquire(low).get(5, TimeUnit.SECONDS);
                     var c = reopened.acquire(upper).get(5, TimeUnit.SECONDS)) {
                    require(reopened.view().getBlockState(highBlock).isOf(Blocks.IRON_BLOCK), "Last pre-close edit survives reopening");
                    require(reopened.view().getBlockState(lowBlock).isOf(Blocks.BLUE_ICE), "Negative extreme edit survives reopening");
                    require(reopened.view().getBlockState(lowerFace).isOf(Blocks.GOLD_BLOCK)
                        && reopened.view().getBlockState(upperFace).isOf(Blocks.EMERALD_BLOCK), "Both edited boundary faces survive reopening");
                    require(reopened.storageMetrics().cubeCount() == 3 && reopened.generatedCubes() == 0, "No intervening columns/cubes regenerated");
                }
            }
            budgetFailure(palettes, output, definition, high, highBlock);
            NeptuneMod.LOGGER.info("NATIVE CUBE EDIT PASS: FIFO immutable palette transactions, positive/negative Y and adjacent faces, durable close/reopen, rejected unsafe/wrong-key edits, disk-budget rollback; elapsedMilliseconds={}; no gameplay block-event claim",
                (System.nanoTime() - started) / 1e6);
        } catch (Exception failure) { throw new AssertionError("Native cube edit diagnostic failed", failure); }
    }

    private static void budgetFailure(PalettesFactory palettes, Path output, CubeWorldDefinition definition,
                                      CubePosition position, BlockPos block) throws Exception {
        var directory = Files.createTempDirectory(output, "native-cube-edit-budget-");
        long exactBudget;
        try (var initial = new NativeCubeRepository(directory, definition, DISK_BYTES, LIMITS, palettes, key -> solid(key, palettes))) {
            try (var lease = initial.acquire(position).get(5, TimeUnit.SECONDS)) { exactBudget = initial.storageMetrics().accountedDiskBytes(); }
        }
        try (var limited = new NativeCubeRepository(directory, definition, exactBudget, LIMITS, palettes,
            key -> { throw new AssertionError("Budget fixture must read existing cube"); })) {
            try (var lease = limited.acquire(position).get(5, TimeUnit.SECONDS)) {
                long oldCharge = limited.residencyMetrics().residentBytes();
                try { limited.setBlock(lease, block, Blocks.GOLD_BLOCK.getDefaultState()).get(5, TimeUnit.SECONDS); throw new AssertionError("Replacement must honor old+pending peak disk budget"); }
                catch (ExecutionException expected) { require(expected.getCause() instanceof IOException, "Disk budget reports explicit write failure"); }
                require(limited.view().getBlockState(block).isOf(Blocks.STONE), "Failed edit leaves previous state visible");
                require(limited.residencyMetrics().residentBytes() == oldCharge && limited.residencyMetrics().reservedResidentBytes() == 0
                    && limited.residencyMetrics().pendingWrites() == 0 && limited.residencyMetrics().committedWrites() == 0, "Failed edit refunds reservations and commit bookkeeping");
            }
        }
        try (var recovered = new NativeCubeRepository(directory, definition, DISK_BYTES, LIMITS, palettes,
            key -> { throw new AssertionError("Failed edit must not damage saved cube"); })) {
            try (var lease = recovered.acquire(position).get(5, TimeUnit.SECONDS)) {
                require(recovered.view().getBlockState(block).isOf(Blocks.STONE), "Disk still contains old state after failed transaction");
                recovered.setBlock(lease, block, Blocks.GOLD_BLOCK.getDefaultState()).get(5, TimeUnit.SECONDS);
                require(recovered.view().getBlockState(block).isOf(Blocks.GOLD_BLOCK), "Transaction retries with sufficient disk budget");
            }
        }
        NeptuneMod.LOGGER.info("NATIVE CUBE EDIT BUDGET FAILURE PASS: peakDiskBudget={}, old cache and saved palette preserved, explicit failure and successful retry", exactBudget);
    }
    private static NativeCubeSnapshot solid(CubePosition position, PalettesFactory palettes) {
        return new NativeCubeSnapshot(position, new ChunkSection(new PalettedContainer<>(Blocks.STONE.getDefaultState(),
            palettes.blockStatesStrategy()), palettes.getBiomeContainer()));
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
