package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubeBootstrapSelection;
import dev.neptune.cubic.CubePosition;
import dev.neptune.world.cubic.CubeSavedBootstrap;
import dev.neptune.world.cubic.CubeWorldSession;
import dev.neptune.world.cubic.NativeCubeRepository;
import dev.neptune.world.cubic.ServerCubeInterest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

/** Actual client quit with physical cube IO paused until its production actor session starts retiring. */
public final class CubeQuitWriteChecks implements AutoCloseable {
    private static final AtomicReference<CubeQuitWriteChecks> active = new AtomicReference<>();
    private final CubeWorldSession scene;
    private final NativeCubeRepository repository;
    private final CubeSkyWriteGate.Hold gate;
    private final BlockPos position;
    private ServerCubeInterest.Edit operation;
    private volatile boolean observedStop, pendingAtStop;

    private CubeQuitWriteChecks(CubeWorldSession scene, NativeCubeRepository repository, Path directory, BlockPos position) {
        this.scene = scene; this.repository = repository; this.position = position;
        gate = CubeSkyWriteGate.arm(directory, cube(position), false);
    }
    static CubeQuitWriteChecks arm(ClientGameTestContext context, TestSingleplayerContext game) {
        var captured = new AtomicReference<CubeQuitWriteChecks>();
        game.getServer().runOnServer(server -> {
            var position = server.getPlayerManager().getPlayerList().getFirst().getBlockPos().up(4);
            require(server.getOverworld().getBlockState(position).isAir(), "Quit-write target starts as actual source air above the saved actor");
            var proof = new CubeQuitWriteChecks(CubeSavedBootstrap.session(server).orElseThrow(), CubeSavedBootstrap.repository(server).orElseThrow(),
                CubeBootstrapSelection.directory(server.getSavePath(WorldSavePath.ROOT)), position);
            if (!active.compareAndSet(null, proof)) { proof.gate.close(); throw new IllegalStateException("Only one quit-write probe can be active"); }
            captured.set(proof);
        });
        var proof = captured.get();
        try {
            proof.operation = CubeLiveEditChecks.admit(context, game, cube(proof.position), proof.position, Blocks.GOLD_BLOCK.getDefaultState());
            context.waitFor(client -> proof.gate.entered() || proof.operation.applied().isDone(), 1200);
            if (!proof.gate.entered()) { proof.operation.applied().join(); throw new AssertionError("Quit-write never entered its physical write gate"); }
            require(!proof.operation.committed().isDone() && !proof.operation.applied().isDone(), "Quit begins with an unresolved physical commit and application");
            context.runOnClient(client -> require(client.world.getBlockState(proof.position).isAir(), "Client still sees old air immediately before quit"));
            return proof;
        } catch (RuntimeException | Error failure) { proof.close(); throw failure; }
    }
    /** Test-only mixin hook; unrelated actor stops cannot release this scoped writer. Never waits on the native owner. */
    public static void actorStopping(CubeWorldSession scene) {
        var proof = active.get();
        if (proof != null && proof.scene == scene && !proof.observedStop) {
            proof.pendingAtStop = proof.operation != null && !proof.operation.committed().isDone();
            proof.observedStop = true; proof.gate.close();
        }
    }
    BlockPos verifyClosed() {
        require(observedStop && pendingAtStop, "The actual actor lifecycle starts stopping while the physical write is still pending");
        var committed = operation.committed().join();
        require(committed.blockState(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16)).isOf(Blocks.GOLD_BLOCK), "Accepted edit reports its real successful commit despite client quit");
        require(operation.applied().isCompletedExceptionally(), "Disconnected application is not misreported as a client acknowledgement");
        require(repository.residencyMetrics().pendingWrites() == 0 && repository.residencyMetrics().activeLeases() == 0,
            "Actual world shutdown drains physical writes and leases");
        NeptuneMod.LOGGER.info("CUBIC QUIT DURING WRITE PASS: position={} physical commit pending at native actor stop, writer drained, GOLD committed, application failed truthfully; {}",
            position, repository.residencyMetrics());
        return position;
    }
    private static CubePosition cube(BlockPos position) { return CubePosition.fromBlock(position.getX(), position.getY(), position.getZ()); }
    @Override public void close() { active.compareAndSet(this, null); gate.close(); }
    private static void require(boolean value, String message) { if (!value) { throw new AssertionError(message); } }
}
