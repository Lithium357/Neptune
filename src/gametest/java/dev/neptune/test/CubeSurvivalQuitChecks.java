package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.block.Blocks;
import net.minecraft.item.Items;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;

/** One paid native placement, physically paused until actual quit begins. */
public final class CubeSurvivalQuitChecks implements AutoCloseable {
    private static final AtomicReference<CubeSurvivalQuitChecks> active = new AtomicReference<>();
    private final CubeWorldSession scene;
    private final net.minecraft.server.network.ServerPlayerEntity player;
    private final CubeSkyWriteGate.Hold gate;
    private final Path journal;
    private final BlockPos target;
    private volatile boolean stopping, reservedAtStop;
    private CubeSurvivalQuitChecks(TestSingleplayerContext game, BlockPos support) {
        var capture = new AtomicReference<CubeWorldSession>(); var actor = new AtomicReference<net.minecraft.server.network.ServerPlayerEntity>(); var root = new AtomicReference<Path>();
        game.getServer().runOnServer(server -> { capture.set(CubeSavedBootstrap.session(server).orElseThrow()); actor.set(CubeSurvivalInputChecks.player(server)); root.set(server.getSavePath(WorldSavePath.ROOT)); });
        scene = capture.get(); player = actor.get(); target = support.west();
        journal = root.get().resolve("neptune/player-edits-v1/pending.bin"); gate = CubeSurvivalInputChecks.gate(game, target, false);
    }
    static CubeSurvivalQuitChecks arm(ClientGameTestContext context, TestSingleplayerContext game) {
        var support = new AtomicReference<BlockPos>(); var operation = new AtomicReference<ServerCubeInterest.Edit>();
        game.getServer().runOnServer(server -> support.set(CubeSurvivalInputChecks.player(server).getBlockPos().add(2, 1, 0)));
        var fixture = support.get();
        operation.set(CubeLiveEditChecks.admit(context, game, CubeSurvivalInputChecks.cube(fixture), fixture, Blocks.GLOWSTONE.getDefaultState()));
        context.waitFor(client -> operation.get().applied().isDone(), 2400); operation.get().applied().join();
        game.getServer().runOnServer(server -> CubeSurvivalInputChecks.require(server.getOverworld().getBlockState(fixture.west()).isAir(), "Pending-quit placement target is source air"));
        var proof = new CubeSurvivalQuitChecks(game, fixture);
        if (!active.compareAndSet(null, proof)) { proof.gate.close(); throw new IllegalStateException("A survival quit probe is already armed"); }
        try {
            CubeSurvivalInputChecks.place(context, game, fixture, 7);
            CubeSurvivalInputChecks.entered(context, game, proof.gate);
            game.getServer().runOnServer(server -> CubeSurvivalInputChecks.require(CubeSurvivalInputChecks.stones(proof.player) == 0
                && ((CubePlayerEditMetadata) proof.player).neptune$inventoryEditPending(), "The final real item is reserved and native-saved before pending quit"));
            return proof;
        } catch (RuntimeException | Error failure) { proof.close(); throw failure; }
    }
    public static void actorStopping(CubeWorldSession scene) {
        var proof = active.get();
        if (proof != null && proof.scene == scene && !proof.stopping) {
            proof.reservedAtStop = proof.gate.entered() && CubeSurvivalInputChecks.stones(proof.player) == 0
                && ((CubePlayerEditMetadata) proof.player).neptune$inventoryEditPending();
            proof.stopping = true; proof.gate.close();
        }
    }
    BlockPos verifyClosed() {
        CubeSurvivalInputChecks.require(stopping && reservedAtStop, "Actual actor quit begins with a reserved survival item and a pending physical write");
        CubeSurvivalInputChecks.require(!((CubePlayerEditMetadata) player).neptune$inventoryEditPending() && CubeSurvivalInputChecks.stones(player) == 0
            && !Files.exists(journal), "Shutdown settles the successful cost and clears its journal without refunding it");
        NeptuneMod.LOGGER.info("SURVIVAL COMMIT DURING QUIT PASS: target={} last named stone consumed once, pending write released on actual actor stop, native receipt/journal settled", target);
        return target;
    }
    static void verifyReopened(ClientGameTestContext context, TestSingleplayerContext game, BlockPos target) {
        game.getServer().runOnServer(server -> {
            CubeSurvivalInputChecks.require(CubeSurvivalInputChecks.stones(CubeSurvivalInputChecks.player(server)) == 0
                && !((CubePlayerEditMetadata) CubeSurvivalInputChecks.player(server)).neptune$inventoryEditPending()
                && !CubeSurvivalInputChecks.edits(server).busy(), "Reopen does not duplicate the consumed/refunded item or replay a settled transaction");
            CubeSurvivalInputChecks.require(server.getOverworld().getBlockState(target).isOf(Blocks.STONE), "Reopen retains the paid block committed during quit");
            verifyInventoryAuthority(server);
            NeptuneMod.LOGGER.info("SURVIVAL COST/BLOCK REOPEN PASS: target={} stone inventory0, block STONE, no pending transaction or duplicate refund", target);
        });
        context.runOnClient(client -> CubeSurvivalInputChecks.require(client.world.getBlockState(target).isOf(Blocks.STONE), "Client restores the paid quit placement"));
    }
    private static void verifyInventoryAuthority(net.minecraft.server.MinecraftServer server) {
        var player = CubeSurvivalInputChecks.player(server);
        var manager = server.getPlayerManager();
        var path = server.getSavePath(WorldSavePath.PLAYERDATA).resolve(player.getUuidAsString() + ".dat");
        var host = server.getSaveProperties().getPlayerData();
        CubeSurvivalInputChecks.require(host != null, "Reopened singleplayer world has a native host snapshot for the stale-host negative control");
        var old = host == null ? null : host.get("neptune_edit_id_v1");
        try {
            if (host != null) { host.putString("neptune_edit_id_v1", "deliberately-stale-host-fixture"); }
            var saved = CubeInventoryPersistence.loadIfSelected(manager, player.getPlayerConfigEntry(), () -> { throw new AssertionError("Format3 must not use native cached host loading"); }).orElseThrow();
            CubeSurvivalInputChecks.require(saved.getString("neptune_edit_id_v1", "").equals(((CubePlayerEditMetadata) player).neptune$lastInventoryEdit().toString()), "UUID primary overrides a deliberately stale cached host");
            byte[] bytes = Files.readAllBytes(path);
            try {
                Files.write(path, new byte[]{1});
                boolean refused = false;
                try { CubeInventoryPersistence.loadIfSelected(manager, player.getPlayerConfigEntry(), () -> { throw new AssertionError("Corruption must not fall back to host/backup"); }); }
                catch (IllegalStateException expected) { refused = expected.getCause() instanceof java.io.IOException; }
                CubeSurvivalInputChecks.require(refused && java.util.Arrays.equals(new byte[]{1}, Files.readAllBytes(path)), "Corrupt primary is retained and refused without stale fallback");
            } finally { Files.write(path, bytes); }
            NeptuneMod.LOGGER.info("SURVIVAL UUID AUTHORITY PASS: stale host ignored, corrupt primary refused/retained, disposable fixture restored");
        } catch (java.io.IOException failure) { throw new AssertionError("Inventory authority fixture failed", failure); }
        finally {
            if (host != null) { if (old == null) { host.remove("neptune_edit_id_v1"); } else { host.put("neptune_edit_id_v1", old); } }
        }
    }
    @Override public void close() { active.compareAndSet(this, null); gate.close(); }
}
