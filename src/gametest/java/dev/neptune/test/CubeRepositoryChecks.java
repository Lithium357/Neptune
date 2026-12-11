package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.world.cubic.CubePaletteView;
import dev.neptune.world.cubic.NativeCubeRepository;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.PalettesFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual immutable native palette acquisition/query test; does not install a gameplay cube engine. */
public final class CubeRepositoryChecks {
    private CubeRepositoryChecks() { }
    public static void verify(PalettesFactory palettes, Path output) {
        long started = System.nanoTime();
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-cube-repository-diagnostic-v1");
        var highBlock = new BlockPos(7, 9048, 11);
        var lowBlock = new BlockPos(7, -10952, 11);
        var high = CubePosition.fromBlock(highBlock.getX(), highBlock.getY(), highBlock.getZ());
        var low = CubePosition.fromBlock(lowBlock.getX(), lowBlock.getY(), lowBlock.getZ());
        var limits = new CubeResidency.Limits(64L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 16, 64);
        var calls = new AtomicInteger();
        try {
            Files.createDirectories(output);
            var directory = Files.createTempDirectory(output, "native-cube-repository-");
            try (var repository = new NativeCubeRepository(directory, definition, 16L * 1048576, limits, palettes, position -> {
                require(Thread.currentThread().getName().startsWith("neptune-cube-io-"), "Native palette work executes on its bounded I/O worker");
                require(position.equals(high) || position.equals(low), "Only requested cubes reach the generator");
                calls.incrementAndGet();
                var state = position.equals(high) ? Blocks.STONE.getDefaultState() : Blocks.WATER.getDefaultState();
                return new NativeCubeSnapshot(position, new ChunkSection(new PalettedContainer<>(state, palettes.blockStatesStrategy()), palettes.getBiomeContainer()));
            })) {
                try { repository.view().getBlockState(highBlock); throw new AssertionError("Missing native cube must not look like air"); }
                catch (CubePaletteView.CubeNotResidentException expected) { require(expected.position().equals(high), "Missing query identifies cube"); }
                require(calls.get() == 0 && repository.residencyMetrics().pendingLoads() == 0, "Native query never implicitly schedules generation");
                var highFuture = repository.acquire(high);
                var duplicateFuture = repository.acquire(high);
                var lowFuture = repository.acquire(low);
                try (var highLease = highFuture.get(5, TimeUnit.SECONDS);
                     var duplicate = duplicateFuture.get(5, TimeUnit.SECONDS);
                     var lowLease = lowFuture.get(5, TimeUnit.SECONDS)) {
                    require(highLease.value() == duplicate.value(), "Duplicate native request shares one immutable snapshot");
                    require(repository.view().getBlockState(highBlock).isOf(Blocks.STONE), "Resident high-Y native query");
                    require(repository.view().getFluidState(lowBlock).isStill(), "Resident low-Y native water query");
                    require(repository.view().getBlockState(lowBlock).isOf(Blocks.WATER), "High and low native cubes do not alias");
                    require(repository.storageMetrics().cubeCount() == 2 && calls.get() == 2, "Exactly two independently requested cubes generated and persisted");
                    try { repository.evict(high); throw new AssertionError("Live native cube must stay pinned"); }
                    catch (IllegalStateException expected) { }
                }
                require(repository.evict(high), "Released native cube can unload");
                try (var reloaded = repository.acquire(high).get(5, TimeUnit.SECONDS)) {
                    require(reloaded.value().blockState(7, 8, 11).isOf(Blocks.STONE), "Evicted native cube reload retains blocks");
                    require(calls.get() == 2 && repository.diskLoads() == 1, "Reload reads disk without regenerating cube");
                }
                require(repository.residencyMetrics().activeLeases() == 0, "All native query leases released");
                NeptuneMod.LOGGER.info("NATIVE CUBE REPOSITORY FIRST PASS: generated={}, diskLoads={}, residency={}, storage={}",
                    repository.generatedCubes(), repository.diskLoads(), repository.residencyMetrics(), repository.storageMetrics());
            }
            try (var reopened = new NativeCubeRepository(directory, definition, 16L * 1048576, limits, palettes,
                position -> { throw new AssertionError("Persisted native cube must not regenerate after reopening"); })) {
                try (var highLease = reopened.acquire(high).get(5, TimeUnit.SECONDS);
                     var lowLease = reopened.acquire(low).get(5, TimeUnit.SECONDS)) {
                    require(reopened.view().getBlockState(highBlock).isOf(Blocks.STONE), "Reopened high native cube query");
                    require(reopened.view().getBlockState(lowBlock).isOf(Blocks.WATER), "Reopened low native cube query");
                    require(reopened.diskLoads() == 2 && reopened.generatedCubes() == 0, "Both exact cubes restored through bounded workers");
                }
            }
            NeptuneMod.LOGGER.info("NATIVE CUBE REPOSITORY PASS: bounded asynchronous exact-Y acquisition, duplicate suppression, pinned queries, eviction and disk reopen; elapsedMilliseconds={}; no gameplay engine claim",
                (System.nanoTime() - started) / 1e6);
        } catch (Exception failure) { throw new AssertionError("Native cube repository diagnostic failed", failure); }
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
