package dev.neptune.mixin;

import net.minecraft.entity.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import java.util.UUID;

@Mixin(ItemEntity.class)
public interface CubeItemAccess {
    @Accessor("owner") UUID neptune$pickupOwner();
}
