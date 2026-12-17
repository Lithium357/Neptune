package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeItemOwnership;
import net.minecraft.entity.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ItemEntity.class)
public abstract class CubeItemOwnershipMixin implements CubeItemOwnership {
    @Unique private volatile boolean neptune$cubeItem;
    @Override public boolean neptune$cubeItem() { return neptune$cubeItem; }
    @Override public void neptune$cubeItem(boolean owned) { neptune$cubeItem = owned; }
}
