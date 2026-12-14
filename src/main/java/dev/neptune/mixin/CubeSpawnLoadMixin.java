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
import net.minecraft.world.chunk.ChunkLoadingCounter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.CompletableFuture;

@Mixin(targets = "net.minecraft.server.network.PrepareSpawnTask$LoadPlayerChunks")
public abstract class CubeSpawnLoadMixin {
    @Shadow @Final private ServerWorld world;
    @Shadow @Final private CompletableFuture<Vec3d> spawnPos;
    @Unique private PrepareSpawnTask neptune$task;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void neptune$captureTask(PrepareSpawnTask task, ServerWorld world, CompletableFuture<Vec3d> spawnPos, Vec2f rotation, CallbackInfo ci) {
        neptune$task = task;
    }
    @Unique private boolean neptune$selected() { return CubeSavedBootstrap.selectedSpawn(neptune$task, world, spawnPos.join()); }

    @WrapOperation(method = "tryFinish", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/ChunkLoadingCounter;load(Lnet/minecraft/server/world/ServerWorld;Ljava/lang/Runnable;)V"))
    private void neptune$independentProgress(ChunkLoadingCounter counter, ServerWorld world, Runnable request, Operation<Void> original) {
        if (neptune$selected()) { request.run(); } else { original.call(counter, world, request); }
    }
    @WrapOperation(method = "method_72300", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/world/ServerChunkManager;addChunkLoadingTicket(Lnet/minecraft/server/world/ChunkTicketType;Lnet/minecraft/util/math/ChunkPos;I)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<?> neptune$prepareCubes(ServerChunkManager manager, ChunkTicketType type, ChunkPos position, int radius, Operation<CompletableFuture<?>> original) {
        if (!neptune$selected()) { return original.call(manager, type, position, radius); }
        var preparation = CubeSavedBootstrap.prepareSpawn(neptune$task, world, spawnPos.join());
        preparation.bypassInitialTicket();
        return preparation.readiness();
    }
    @WrapOperation(method = "tryFinish", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;isDone()Z", ordinal = 1))
    private boolean neptune$pollAndCheckFailure(CompletableFuture<?> future, Operation<Boolean> original) {
        if (!neptune$selected()) { return original.call(future); }
        CubeSavedBootstrap.prepareSpawn(neptune$task, world, spawnPos.join()).poll();
        if (!future.isDone()) { return false; }
        future.join();
        return true;
    }
    @WrapOperation(method = "tryFinish", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/ChunkLoadingCounter;getTotalChunks()I"))
    private int neptune$totalCubes(ChunkLoadingCounter counter, Operation<Integer> original) {
        return neptune$selected() ? CubeSavedBootstrap.prepareSpawn(neptune$task, world, spawnPos.join()).metrics().requestedCubes() : original.call(counter);
    }
    @WrapOperation(method = "tryFinish", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/ChunkLoadingCounter;getFullChunks()I"))
    private int neptune$preparedCubes(ChunkLoadingCounter counter, Operation<Integer> original) {
        return neptune$selected() ? CubeSavedBootstrap.prepareSpawn(neptune$task, world, spawnPos.join()).metrics().preparedCubes() : original.call(counter);
    }
}
