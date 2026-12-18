package dev.neptune.test.mixin;

import dev.neptune.NeptuneMod;
import dev.neptune.network.cubic.CubeMiningActionPayload;
import dev.neptune.world.cubic.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.Map;

@Mixin(value = ServerCubeMining.class, remap = false)
public abstract class CubeCraftMiningTraceMixin {
    @Shadow private static Map<MinecraftServer, ?> active;
    @Inject(method = "handle", at = @At("HEAD"), remap = false)
    private static void neptune$trace(ServerPlayerEntity player, CubeMiningActionPayload payload, CallbackInfo callback) {
        if (!Boolean.getBoolean("neptune.test.cubeCraftingSmoke")) { return; }
        var server = player.getEntityWorld().getServer();
        if (payload.action() == CubeMiningActionPayload.Action.CONTINUE && server.getTicks() % 20 != 0) { return; }
        NeptuneMod.LOGGER.info("CRAFT MINING SERVER TRACE: tick={} action={} target{} side={} progress={} held={} slot={} itemTransfer={} edits={} editReady={}",
            server.getTicks(), payload.action(), payload.target().position(), payload.target().side(), active.containsKey(server), player.getMainHandStack(), player.getInventory().getSelectedSlot(),
            CubeItemRuntime.of(server).map(CubeItemRuntime::transferBusy).orElse(false), CubeSurvivalEdits.of(server).map(CubeSurvivalEdits::busy).orElse(false),
            CubeSavedBootstrap.session(server).map(value -> value.interest().editReady()).orElse(false));
    }
}
