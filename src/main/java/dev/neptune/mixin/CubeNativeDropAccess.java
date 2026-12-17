package dev.neptune.mixin;

import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LivingEntity.class)
public interface CubeNativeDropAccess {
    @Invoker("createItemEntity") ItemEntity neptune$createItemEntity(ItemStack stack, boolean scatter, boolean retainOwnership);
}
