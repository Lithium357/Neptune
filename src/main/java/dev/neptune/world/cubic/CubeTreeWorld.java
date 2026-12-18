package dev.neptune.world.cubic;

import net.minecraft.block.BlockState;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.StructureWorldAccess;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.function.Predicate;

/** A typed feature sandbox. Unimplemented live-world operations fail rather than escaping into ServerWorld. */
public interface CubeTreeWorld extends StructureWorldAccess {
    NativeCubeForest.Plan neptune$plan();
    static CubeTreeWorld create(NativeCubeForest.Plan plan) {
        return (CubeTreeWorld) Proxy.newProxyInstance(CubeTreeWorld.class.getClassLoader(), new Class<?>[]{CubeTreeWorld.class}, (proxy, method, arguments) -> {
            if (method.getName().equals("neptune$plan")) { return plan; }
            if (method.isDefault()) { return InvocationHandler.invokeDefault(proxy, method, arguments == null ? new Object[0] : arguments); }
            throw new UnsupportedOperationException("Live world API is forbidden during native tree planning: " + method);
        });
    }
    @Override default int getBottomY() { return neptune$plan().definition.minimumY(); }
    @Override default int getHeight() { return neptune$plan().definition.height(); }
    @Override default int getTopYInclusive() { return neptune$plan().definition.maxYInclusive(); }
    @Override default BlockState getBlockState(BlockPos position) { return neptune$plan().state(position); }
    @Override default FluidState getFluidState(BlockPos position) { return getBlockState(position).getFluidState(); }
    @Override default boolean testBlockState(BlockPos position, Predicate<BlockState> test) { return test.test(getBlockState(position)); }
    @Override default boolean testFluidState(BlockPos position, Predicate<FluidState> test) { return test.test(getFluidState(position)); }
    @Override default boolean setBlockState(BlockPos position, BlockState state, int flags) { return neptune$plan().put(position, state); }
    @Override default boolean setBlockState(BlockPos position, BlockState state, int flags, int depth) { return neptune$plan().put(position, state); }
}
