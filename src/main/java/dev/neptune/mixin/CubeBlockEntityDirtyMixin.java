package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeWorldAuthority;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockEntity.class)
public abstract class CubeBlockEntityDirtyMixin {
    @Inject(method = "markDirty()V", at = @At("HEAD"), cancellable = true)
    private void neptune$dirty(CallbackInfo callback) {
        var entity = (BlockEntity) (Object) this;
        var world = entity.getWorld();
        if (world != null) {
            var authority = CubeWorldAuthority.of(world);
            if (authority != null && authority.blockEntityDirty(entity)) { callback.cancel(); }
        }
    }
    @Inject(method = "markDirty(Lnet/minecraft/world/World;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/BlockState;)V", at = @At("HEAD"), cancellable = true)
    private static void neptune$dirtyAt(World world, BlockPos position, BlockState state, CallbackInfo callback) {
        var authority = CubeWorldAuthority.of(world);
        if (authority != null && authority.blockEntityDirty(position)) { callback.cancel(); }
    }
}
