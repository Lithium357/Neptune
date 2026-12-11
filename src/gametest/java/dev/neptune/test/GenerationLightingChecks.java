package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.lighting.ReferenceSkyLight;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.LightType;

import java.util.HashMap;
import java.util.List;

/** Synthetic diagnostic fixtures; these deliberately placed roofs are not natural-world evidence. */
public final class GenerationLightingChecks {
    private record Roof(String name, BlockPos center, int radius, BlockState state) { }
    private record Probe(String name, BlockPos position, int expected) { }

    private static final List<Roof> ROOFS = List.of(
        new Roof("stone-3x3", new BlockPos(32, 80, 32), 1, Blocks.STONE.getDefaultState()),
        new Roof("stone-5x5", new BlockPos(48, 80, 32), 2, Blocks.STONE.getDefaultState()),
        new Roof("persistent-oak-leaves-17x17", new BlockPos(32, 80, 48), 8,
            Blocks.OAK_LEAVES.getDefaultState().with(LeavesBlock.PERSISTENT, true)),
        new Roof("maximum-height-persistent-oak-leaves-17x17", new BlockPos(64, 2031, 48), 8,
            Blocks.OAK_LEAVES.getDefaultState().with(LeavesBlock.PERSISTENT, true))
    );
    private static final List<Probe> PROBES = List.of(
        new Probe("stone-3x3-center-below", new BlockPos(32, 79, 32), 13),
        new Probe("stone-3x3-open-control", new BlockPos(34, 79, 32), 15),
        new Probe("stone-5x5-center-below", new BlockPos(48, 79, 32), 12),
        new Probe("stone-5x5-open-control", new BlockPos(51, 79, 32), 15),
        new Probe("oak-leaf-center-below", new BlockPos(32, 79, 48), 13),
        new Probe("oak-leaf-center-two-below", new BlockPos(32, 78, 48), 12),
        new Probe("oak-leaf-open-control", new BlockPos(41, 79, 48), 15),
        new Probe("maximum-height-oak-leaf-center-below", new BlockPos(64, 2030, 48), 13),
        new Probe("maximum-height-oak-leaf-center-two-below", new BlockPos(64, 2029, 48), 12),
        new Probe("maximum-height-oak-leaf-open-control", new BlockPos(73, 2030, 48), 15)
    );

    private GenerationLightingChecks() { }

    /** Call only in the synthetic M0 world, before its existing lighting wait and first save. */
    public static void place(ServerWorld world) {
        for (var probe : PROBES) {
            require(world.getBlockState(probe.position()).isAir(), "Probe requires diagnostic air at " + probe.position());
        }
        for (var roof : ROOFS) {
            for (var position : BlockPos.iterate(roof.center().add(-roof.radius(), 0, -roof.radius()),
                roof.center().add(roof.radius(), 0, roof.radius()))) {
                require(world.getBlockState(position).isAir(), "Roof requires diagnostic air at " + position);
                require(world.setBlockState(position, roof.state(), Block.NOTIFY_ALL), "Place diagnostic roof at " + position);
            }
        }
        NeptuneMod.LOGGER.info("SYNTHETIC GENERATION LIGHTING PLACED: stone3x3/stone5x5/persistent-oak-leaf17x17 at Y80 and persistent-oak-leaf17x17 at maximum Y2031; awaiting native light updates");
    }

    /** Call after native lighting has settled, then again after the same diagnostic world reloads. */
    public static void verify(ServerWorld world) {
        for (var roof : ROOFS) {
            for (var position : BlockPos.iterate(roof.center().add(-roof.radius(), 0, -roof.radius()),
                roof.center().add(roof.radius(), 0, roof.radius()))) {
                var actual = world.getBlockState(position);
                require(actual.isOf(roof.state().getBlock()), "Diagnostic roof persists at " + position + ": " + actual);
                if (actual.isOf(Blocks.OAK_LEAVES)) {
                    require(actual.get(LeavesBlock.PERSISTENT), "Diagnostic oak leaves remain persistent at " + position);
                }
            }
        }
        var ceilings = new HashMap<Long, Integer>();
        ReferenceSkyLight.SkyCeiling ceiling = (x, z) -> ceilings.computeIfAbsent((long) x << 32 ^ (z & 0xffffffffL), ignored -> {
            int y = world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z) - 1;
            var position = new BlockPos.Mutable(x, y, z);
            while (y >= world.getBottomY() && world.getBlockState(position.setY(y)).getOpacity() == 0) { y--; }
            return y + 1;
        });
        for (var probe : PROBES) {
            var position = probe.position();
            require(world.getBlockState(position).isAir(), "Diagnostic probe remains air at " + position);
            int reference = ReferenceSkyLight.sample(position.getX(), position.getY(), position.getZ(), world.getBottomY(),
                world.getTopYInclusive() + 1, (x, y, z) -> world.getBlockState(new BlockPos(x, y, z)).getOpacity(), ceiling);
            int stored = world.getLightLevel(LightType.SKY, position);
            NeptuneMod.LOGGER.info("SYNTHETIC GENERATION LIGHTING: scene={} pos={} reference={} nativeStoredSky={} expected={}",
                probe.name(), position, reference, stored, probe.expected());
            require(stored == probe.expected(), "Native diagnostic skylight for " + probe.name() + ": " + stored + " != " + probe.expected());
            require(reference == stored, "Reference/native diagnostic skylight for " + probe.name() + ": " + reference + " != " + stored);
        }
        NeptuneMod.LOGGER.info("SYNTHETIC GENERATION LIGHTING PASS: ten actual stored-SKY comparisons including maximum-height leaf boundary; full stone/leaves only, no partial-shape or emission claim");
    }

    private static void require(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }
}
