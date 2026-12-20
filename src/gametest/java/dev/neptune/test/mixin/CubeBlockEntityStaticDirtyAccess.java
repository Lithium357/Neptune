package dev.neptune.test.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(BlockEntity.class)
public interface CubeBlockEntityStaticDirtyAccess {
    @Invoker("markDirty")
    static void neptune$markDirty(World world, BlockPos position, BlockState state) { throw new AssertionError("Native test invoker was not applied"); }
}
