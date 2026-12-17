package dev.neptune.world.cubic;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.*;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.*;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Version-selected resource contracts; inherited native defaults are allowed, specialized callbacks are explicit. */
public final class CubeResourceRules {
    private record Contract(Class<?> base, String name, Class<?>[] parameters) {
        static Contract mapped(Class<?> base, String owner, String method, String descriptor, Class<?>... parameters) {
            var name = FabricLoader.getInstance().getMappingResolver().mapMethodName("intermediary", owner, method, descriptor);
            var contract = new Contract(base, name, parameters);
            if (contract.owner(base) != base) { throw new IllegalStateException("Pinned native resource contract is missing: " + method); }
            return contract;
        }
        Class<?> owner(Class<?> type) {
            for (var current = type; current != null; current = current.getSuperclass()) {
                try { return current.getDeclaredMethod(name, parameters).getDeclaringClass(); }
                catch (NoSuchMethodException inherited) { /* Continue to the actual native implementation. */ }
            }
            throw new IllegalStateException("Native resource method is unavailable: " + name);
        }
        boolean inheritedBy(Class<?> type) { return owner(type) == base; }
    }
    private static final class NativeContracts {
        static final Contract POST_MINE = Contract.mapped(Item.class, "net.minecraft.class_1792", "method_7879",
            "(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;Lnet/minecraft/class_2680;Lnet/minecraft/class_2338;Lnet/minecraft/class_1309;)Z",
            ItemStack.class, World.class, BlockState.class, BlockPos.class, LivingEntity.class);
        static final List<Contract> REMOVAL = List.of(
            Contract.mapped(Block.class, "net.minecraft.class_2248", "method_9576", "(Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_2680;Lnet/minecraft/class_1657;)Lnet/minecraft/class_2680;",
                World.class, BlockPos.class, BlockState.class, PlayerEntity.class),
            Contract.mapped(Block.class, "net.minecraft.class_2248", "method_9585", "(Lnet/minecraft/class_1936;Lnet/minecraft/class_2338;Lnet/minecraft/class_2680;)V",
                WorldAccess.class, BlockPos.class, BlockState.class),
            Contract.mapped(Block.class, "net.minecraft.class_2248", "method_9556", "(Lnet/minecraft/class_1937;Lnet/minecraft/class_1657;Lnet/minecraft/class_2338;Lnet/minecraft/class_2680;Lnet/minecraft/class_2586;Lnet/minecraft/class_1799;)V",
                World.class, PlayerEntity.class, BlockPos.class, BlockState.class, BlockEntity.class, ItemStack.class),
            Contract.mapped(AbstractBlock.class, "net.minecraft.class_4970", "method_9565", "(Lnet/minecraft/class_2680;Lnet/minecraft/class_3218;Lnet/minecraft/class_2338;Lnet/minecraft/class_1799;Z)V",
                BlockState.class, ServerWorld.class, BlockPos.class, ItemStack.class, boolean.class),
            Contract.mapped(AbstractBlock.class, "net.minecraft.class_4970", "method_66388", "(Lnet/minecraft/class_2680;Lnet/minecraft/class_3218;Lnet/minecraft/class_2338;Z)V",
                BlockState.class, ServerWorld.class, BlockPos.class, boolean.class));
        static final List<Contract> PLACEMENT = List.of(
            Contract.mapped(Block.class, "net.minecraft.class_2248", "method_9567", "(Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_2680;Lnet/minecraft/class_1309;Lnet/minecraft/class_1799;)V",
                World.class, BlockPos.class, BlockState.class, LivingEntity.class, ItemStack.class),
            Contract.mapped(AbstractBlock.class, "net.minecraft.class_4970", "method_9615", "(Lnet/minecraft/class_2680;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_2680;Z)V",
                BlockState.class, World.class, BlockPos.class, BlockState.class, boolean.class));
        static final List<Contract> SHAPES = List.of(
            Contract.mapped(AbstractBlock.class, "net.minecraft.class_4970", "method_9530", "(Lnet/minecraft/class_2680;Lnet/minecraft/class_1922;Lnet/minecraft/class_2338;Lnet/minecraft/class_3726;)Lnet/minecraft/class_265;",
                BlockState.class, BlockView.class, BlockPos.class, ShapeContext.class),
            Contract.mapped(AbstractBlock.class, "net.minecraft.class_4970", "method_9549", "(Lnet/minecraft/class_2680;Lnet/minecraft/class_1922;Lnet/minecraft/class_2338;Lnet/minecraft/class_3726;)Lnet/minecraft/class_265;",
                BlockState.class, BlockView.class, BlockPos.class, ShapeContext.class));
    }
    private final boolean inheritedDefaults;
    private final Map<Class<?>, Boolean> mining = new ConcurrentHashMap<>(), placing = new ConcurrentHashMap<>(), tools = new ConcurrentHashMap<>();
    public CubeResourceRules(boolean inheritedDefaults) { this.inheritedDefaults = inheritedDefaults; }
    public boolean requiresNeighborReadiness() { return inheritedDefaults; }
    public boolean block(BlockState state, boolean placement) {
        if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()) { return false; }
        var type = state.getBlock().getClass();
        if (!inheritedDefaults) { return type == Block.class; }
        return (placement ? placing : mining).computeIfAbsent(type, candidate -> NativeContracts.REMOVAL.stream().allMatch(rule -> rule.inheritedBy(candidate))
            && NativeContracts.SHAPES.stream().allMatch(rule -> rule.inheritedBy(candidate))
            && (!placement || NativeContracts.PLACEMENT.stream().allMatch(rule -> rule.inheritedBy(candidate))));
    }
    public boolean tool(ItemStack stack) {
        if (stack.isEmpty()) { return true; }
        var type = stack.getItem().getClass();
        return inheritedDefaults ? tools.computeIfAbsent(type, candidate -> NativeContracts.POST_MINE.inheritedBy(candidate))
            : type == Item.class || type == BlockItem.class;
    }
}
