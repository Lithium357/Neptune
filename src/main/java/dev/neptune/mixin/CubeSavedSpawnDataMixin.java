package dev.neptune.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.neptune.world.cubic.CubeSavedBootstrap;
import dev.neptune.world.cubic.CubeSavedSpawnTask;
import dev.neptune.world.cubic.CubeInventoryPersistence;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.PlayerConfigEntry;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.network.PrepareSpawnTask;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;

@Mixin(PrepareSpawnTask.class)
public abstract class CubeSavedSpawnDataMixin implements CubeSavedSpawnTask {
    @Unique private volatile boolean neptune$independentSpawn;
    @Override public boolean neptune$independentSpawn() { return neptune$independentSpawn; }
    @Override public void neptune$selectIndependentSpawn() { neptune$independentSpawn = true; }
    @WrapOperation(method = "sendPacket", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/PlayerManager;loadPlayerData(Lnet/minecraft/server/PlayerConfigEntry;)Ljava/util/Optional;"))
    private Optional<NbtCompound> neptune$inspectSavedDependencies(PlayerManager manager, PlayerConfigEntry player, Operation<Optional<NbtCompound>> original) {
        var data = CubeInventoryPersistence.loadIfSelected(manager, player, () -> original.call(manager, player));
        CubeSavedBootstrap.inspectSavedData((PrepareSpawnTask) (Object) this, data);
        return data;
    }
    @WrapOperation(method = "sendPacket", at = @At(value = "INVOKE", target = "Ljava/util/Optional;orElseGet(Ljava/util/function/Supplier;)Ljava/lang/Object;", ordinal = 1))
    private Object neptune$initialGeographicPosition(Optional<?> saved, java.util.function.Supplier<?> fallback, Operation<Object> original) {
        if (saved.isEmpty()) {
            var initial = CubeSavedBootstrap.initialSpawn((PrepareSpawnTask) (Object) this);
            if (initial.isPresent()) { return java.util.concurrent.CompletableFuture.completedFuture(initial.orElseThrow()); }
        }
        return original.call(saved, fallback);
    }
}
