package dev.neptune.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.*;
import net.minecraft.util.math.random.Random;
import net.minecraft.util.shape.VoxelSet;
import net.minecraft.world.*;
import net.minecraft.world.gen.feature.*;
import net.minecraft.world.gen.foliage.FoliagePlacer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
import java.util.Set;
import java.util.function.BiConsumer;

@Mixin(TreeFeature.class)
public interface CubeTreeFeatureAccess {
    @Invoker("generate") boolean neptune$geometry(StructureWorldAccess world, Random random, BlockPos origin,
        BiConsumer<BlockPos, BlockState> roots, BiConsumer<BlockPos, BlockState> logs, FoliagePlacer.BlockPlacer leaves, TreeFeatureConfig config);
    @Invoker("placeLogsAndLeaves") static VoxelSet neptune$leafDistances(WorldAccess world, BlockBox bounds,
        Set<BlockPos> logs, Set<BlockPos> decorators, Set<BlockPos> roots) { throw new AssertionError("Native tree invoker was not applied"); }
}
