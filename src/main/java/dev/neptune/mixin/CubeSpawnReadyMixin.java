package dev.neptune.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.neptune.world.cubic.CubeSavedBootstrap;
import net.minecraft.server.network.PrepareSpawnTask;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.server.network.PrepareSpawnTask$PlayerSpawn")
public abstract class CubeSpawnReadyMixin {
    @Unique private PrepareSpawnTask neptune$task;
    @Unique private Vec3d neptune$position;
    @Unique private ServerWorld neptune$world;
    @Unique private boolean neptune$selected;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void neptune$captureTask(PrepareSpawnTask task, ServerWorld world, Vec3d position, Vec2f rotation, CallbackInfo ci) {
        neptune$task = task; neptune$position = position; neptune$world = world;
        neptune$selected = CubeSavedBootstrap.selectedSpawn(task, world, position);
    }
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/world/ServerChunkManager;addTicket(Lnet/minecraft/server/world/ChunkTicketType;Lnet/minecraft/util/math/ChunkPos;I)V"))
    private void neptune$retainIndependentSupport(ServerChunkManager manager, ChunkTicketType type, ChunkPos position, int radius, Operation<Void> original) {
        if (neptune$selected) {
            CubeSavedBootstrap.prepareSpawn(neptune$task, neptune$world, neptune$position).bypassRefreshTicket();
        } else { original.call(manager, type, position, radius); }
    }
    @WrapOperation(method = "onReady", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/world/ServerWorld;loadChunks(Lnet/minecraft/util/math/ChunkPos;I)V"))
    private void neptune$preserveEntityRestoration(ServerWorld world, ChunkPos position, int radius, Operation<Void> original) {
        if (neptune$selected) { CubeSavedBootstrap.prepareSpawn(neptune$task, world, neptune$position).preserveEntityWait(); }
        original.call(world, position, radius);
    }
}
