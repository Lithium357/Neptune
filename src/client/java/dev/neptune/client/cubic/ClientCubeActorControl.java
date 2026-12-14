package dev.neptune.client.cubic;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.neptune.network.cubic.CubeStreamPayload;
import dev.neptune.world.cubic.CubeActorHolds;
import dev.neptune.world.cubic.CubeWorldAuthority;
import net.minecraft.client.MinecraftClient;
import net.minecraft.world.World;

/** Explicit server-controlled actor activation; visual data never activates world physics. */
public final class ClientCubeActorControl {
    private static long session, transition;
    private static java.util.UUID actor;
    private static CubeActorHolds.Hold hold;
    private enum Stage { NONE, HELD, BOUND, RELEASED, DETACHED }
    private static Stage stage = Stage.NONE;
    private static double targetX, targetY, targetZ;
    private ClientCubeActorControl() { }
    public static void reset() { RenderSystem.assertOnRenderThread(); session = 0; transition = 0; actor = null; hold = null; stage = Stage.NONE; }
    public static CubeActorHolds.Metrics holdMetrics() { RenderSystem.assertOnRenderThread(); return hold == null ? new CubeActorHolds.Metrics(0, 0, 0, 0) : hold.metrics(); }
    public static void apply(MinecraftClient client, CubeStreamPayload.ActorControl control) {
        RenderSystem.assertOnRenderThread();
        if (client.player == null || client.world == null || !client.world.getRegistryKey().equals(World.OVERWORLD)
            || !client.player.getUuid().equals(control.actor())) { throw new IllegalArgumentException("Cube control does not identify the current local Overworld player"); }
        if (control.action() == CubeStreamPayload.ActorControl.Action.HOLD) {
            if (stage == Stage.HELD || stage == Stage.BOUND) { throw new IllegalStateException("An actor transition is already pending"); }
            if (session == control.session() && control.transition() <= transition) { throw new IllegalArgumentException("Stale actor transition"); }
            hold = CubeActorHolds.held(client.player) ? ClientCubeBootstrap.adopt(client, control)
                : CubeActorHolds.begin(client.player, control.session(), control.transition());
            session = control.session(); transition = control.transition(); actor = control.actor(); stage = Stage.HELD;
            targetX = control.x(); targetY = control.y(); targetZ = control.z(); return;
        }
        if (session != control.session() || transition != control.transition() || !control.actor().equals(actor)) { throw new IllegalStateException("Actor control does not match its held transition"); }
        Stage expected = switch (control.action()) {
            case BIND -> Stage.HELD;
            case RELEASE -> Stage.BOUND;
            case DETACH -> Stage.RELEASED;
            default -> throw new IllegalStateException("Unexpected actor action");
        };
        if (stage != expected) { throw new IllegalStateException("Actor action " + control.action() + " is invalid while " + stage); }
        if (Double.compare(control.x(), targetX) != 0 || Double.compare(control.y(), targetY) != 0 || Double.compare(control.z(), targetZ) != 0) { throw new IllegalStateException("Actor target changed within its transition"); }
        var authority = CubeWorldAuthority.of(client.world);
        if (control.action() == CubeStreamPayload.ActorControl.Action.DETACH) {
            if (authority != null && authority.touches(client.player.getBoundingBox(), net.minecraft.util.math.Vec3d.ZERO)) { throw new IllegalStateException("Actor still depends on cube support during detach"); }
            if (authority != null) { authority.close(); }
            stage = Stage.DETACHED;
            return;
        }
        if (!CubeActorHolds.matches(client.player, session, transition)) { throw new IllegalStateException("Actor is not held for this transition"); }
        if (control.action() == CubeStreamPayload.ActorControl.Action.BIND) {
            boolean fresh = authority == null;
            if (fresh) { authority = new CubeWorldAuthority(client.world, ClientCubeStreams.state().definition(), java.util.Set.of(actor), ClientCubeStreams.physicsSource()); }
            if (!authority.definition().equals(ClientCubeStreams.state().definition()) || !authority.participates(client.player)) { throw new IllegalStateException("Existing actor authority has another dataset or owner"); }
            var target = client.player.getBoundingBox().offset(control.x() - client.player.getX(), control.y() - client.player.getY(), control.z() - client.player.getZ());
            if (!authority.ready(target, net.minecraft.util.math.Vec3d.ZERO, client.player.getStepHeight())) {
                if (fresh) { authority.close(); }
                throw new IllegalStateException("Target physics is not resident at actor binding");
            }
            if (fresh) { CubeWorldAuthority.attach(client.world, authority); }
            stage = Stage.BOUND;
        } else if (control.action() == CubeStreamPayload.ActorControl.Action.RELEASE) {
            if (authority == null || !authority.ready(client.player.getBoundingBox(), net.minecraft.util.math.Vec3d.ZERO, client.player.getStepHeight())) {
                throw new IllegalStateException("Current actor physics is not ready for simulation release");
            }
            if (Math.abs(client.player.getX() - targetX) > 0.00001 || Math.abs(client.player.getY() - targetY) > 0.00001 || Math.abs(client.player.getZ() - targetZ) > 0.00001) { throw new IllegalStateException("Native actor position does not match its prepared target"); }
            CubeActorHolds.release(client.player, session, transition);
            stage = Stage.RELEASED;
        }
    }
}
