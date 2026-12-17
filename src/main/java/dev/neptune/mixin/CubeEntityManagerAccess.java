package dev.neptune.mixin;

import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.world.entity.EntityTrackingStatus;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ServerEntityManager.class)
public interface CubeEntityManagerAccess {
    @Invoker("readIfFresh") void neptune$readIfFresh(long position);
    @Invoker("startTracking") void neptune$startTracking(net.minecraft.world.entity.EntityLike entity);
    @Invoker("stopTracking") void neptune$stopTracking(net.minecraft.world.entity.EntityLike entity);
    @Accessor("trackingStatuses") Long2ObjectMap<EntityTrackingStatus> neptune$trackingStatuses();
    @Accessor("pendingUnloads") LongSet neptune$pendingUnloads();
}
