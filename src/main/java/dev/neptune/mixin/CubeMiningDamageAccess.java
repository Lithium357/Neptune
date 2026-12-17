package dev.neptune.mixin;

import net.minecraft.item.ItemStack;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ItemStack.class)
public interface CubeMiningDamageAccess {
    @Invoker("calculateDamage") int neptune$miningDamage(int amount, ServerWorld world, ServerPlayerEntity player);
    @Invoker("onDurabilityChange") void neptune$miningWearEffects(int damage, ServerPlayerEntity player, java.util.function.Consumer<net.minecraft.item.Item> broken);
}
