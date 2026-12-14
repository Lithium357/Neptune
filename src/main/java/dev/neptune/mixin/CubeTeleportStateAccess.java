package dev.neptune.mixin;

import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerPlayNetworkHandler.class)
public interface CubeTeleportStateAccess {
    @Accessor("requestedTeleportPos") Vec3d neptune$pendingTeleport();
    @Accessor("requestedTeleportId") int neptune$teleportId();
}
