package dev.neptune.mixin;

import dev.neptune.blocks.NeptuneBlocks;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Entity.class)
public abstract class DeepSnowMovementMixin {
    @Redirect(method = "getVelocityMultiplier", at = @At(value = "INVOKE", target = "Lnet/minecraft/block/Block;getVelocityMultiplier()F"), require = 1)
    private float neptune$deepSnowBoots(Block block) {
        Entity entity = (Entity) (Object) this;
        if (block == NeptuneBlocks.DEEP_SNOW && entity instanceof LivingEntity living
            && living.getEquippedStack(EquipmentSlot.FEET).isOf(Items.LEATHER_BOOTS)) {
            return 1.0f;
        }
        return block.getVelocityMultiplier();
    }
}
