package dev.neptune.mixin;

import dev.neptune.world.cubic.CubeAuthorityAccess;
import dev.neptune.world.cubic.CubeWorldAuthority;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(World.class)
public abstract class CubeWorldAuthorityMixin implements CubeAuthorityAccess {
    @Unique private volatile CubeWorldAuthority neptune$authority;

    @Override public CubeWorldAuthority neptune$cubeAuthority() { return neptune$authority; }
    @Override public void neptune$cubeAuthority(CubeWorldAuthority authority) { neptune$authority = authority; }

    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
    private void neptune$block(BlockPos position, CallbackInfoReturnable<BlockState> result) {
        if (neptune$authority != null && neptune$authority.contains(position)) { result.setReturnValue(neptune$authority.block(position)); }
    }
    @Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
    private void neptune$fluid(BlockPos position, CallbackInfoReturnable<FluidState> result) {
        if (neptune$authority != null && neptune$authority.contains(position)) { result.setReturnValue(neptune$authority.fluid(position)); }
    }
    @Inject(method = "getBlockEntity", at = @At("HEAD"), cancellable = true)
    private void neptune$blockEntity(BlockPos position, CallbackInfoReturnable<BlockEntity> result) {
        if (neptune$authority != null && neptune$authority.contains(position)) { result.setReturnValue(neptune$authority.blockEntity(position)); }
    }
    @Inject(method = "markDirty", at = @At("HEAD"), cancellable = true)
    private void neptune$dirty(BlockPos position, CallbackInfo callback) {
        if (neptune$authority != null && neptune$authority.blockEntityDirty(position)) { callback.cancel(); }
    }
    @Inject(method = "getChunkAsView", at = @At("HEAD"), cancellable = true)
    private void neptune$collision(int x, int z, CallbackInfoReturnable<BlockView> result) {
        if (neptune$authority != null && neptune$authority.intersectsColumn(x, z)) { result.setReturnValue(neptune$authority.collisionView()); }
    }
}
