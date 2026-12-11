package dev.neptune.test.mixin;

import com.google.common.collect.ConcurrentHashMultiset;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.neptune.NeptuneMod;
import net.fabricmc.fabric.impl.client.gametest.threading.NetworkSynchronizer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;

/** Test-harness-only correction for the check-before-lock lost-wakeup window in Fabric4.3.5. */
@Mixin(value = NetworkSynchronizer.class, remap = false)
public abstract class NetworkSynchronizerWaitMixin {
    @Shadow @Final private AtomicInteger inFlightPackets;
    @Shadow @Final private ConcurrentHashMultiset<?> mainThreadPacketHandlers;

    @WrapOperation(method = "waitForPacketHandlers", at = @At(value = "INVOKE",
        target = "Ljava/util/concurrent/locks/Condition;await(JLjava/util/concurrent/TimeUnit;)Z", remap = false), remap = false)
    private boolean neptune$recheckLockedWait(Condition condition, long timeout, TimeUnit unit,
        Operation<Boolean> original) throws InterruptedException {
        boolean baseline = Boolean.getBoolean("neptune.test.networkRaceBaseline");
        // Fabric already holds morePacketsLock here. A last receiver may have signalled before lock acquisition.
        if (!baseline && (inFlightPackets.get() <= 0 || !mainThreadPacketHandlers.isEmpty())) { return true; }
        boolean signalled = original.call(condition, timeout, unit);
        if (!signalled) {
            int inFlight = inFlightPackets.get();
            int handlers = mainThreadPacketHandlers.size();
            boolean stillWaiting = inFlight > 0 && handlers == 0;
            NeptuneMod.LOGGER.warn("FABRIC NETWORK WAIT TIMEOUT: inFlight={}, queuedHandlers={}, baseline={}, predicateStillWaiting={}",
                inFlight, handlers, baseline, stillWaiting);
            if (!baseline && !stillWaiting) { return true; }
        }
        return signalled;
    }
}
