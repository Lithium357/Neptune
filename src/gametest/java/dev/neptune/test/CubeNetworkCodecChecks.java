package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.CubeStreamPayload;
import dev.neptune.network.cubic.CubeRespawnPayload;
import dev.neptune.network.cubic.CubeTransferCodec;
import io.netty.buffer.Unpooled;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.world.World;
import net.minecraft.world.chunk.PalettesFactory;
import dev.neptune.world.cubic.NativeCubeSnapshot;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

final class CubeNetworkCodecChecks {
    private CubeNetworkCodecChecks() { }
    static void verify(DynamicRegistryManager registries, NativeCubeSnapshot snapshot) {
        try {
            var data = CubeTransferCodec.encode(1, 1, snapshot, PalettesFactory.fromRegistryManager(registries));
            var definition = CubeWorldDefinition.proposedPrimary(1, "network-codec-check-v1");
            var actor = UUID.fromString("57d79c1c-3d29-4059-aa96-45ef6a62e1a7");
            int[] skyHeights = new int[256];
            for (int i = 0; i < 256; i++) { skyHeights[i] = i % 2 == 0 ? 11000 : -10952; }
            for (var message : List.of(new CubeStreamPayload.Begin(1, 0, World.OVERWORLD.getValue(), definition), data,
                new CubeStreamPayload.Forget(1, 2, snapshot.position()), new CubeStreamPayload.End(1, 3),
                CubeTransferCodec.encode(1, 4, snapshot, PalettesFactory.fromRegistryManager(registries), dev.neptune.cubic.CubeRole.PHYSICS),
                new CubeStreamPayload.Forget(1, 5, snapshot.position(), dev.neptune.cubic.CubeRole.PHYSICS),
                new CubeStreamPayload.ActorControl(1, 6, actor, 17, CubeStreamPayload.ActorControl.Action.HOLD, -17.5, 9048.25, -1.5),
                new CubeStreamPayload.ActorControl(1, 7, actor, 17, CubeStreamPayload.ActorControl.Action.BIND, -17.5, -10952.25, -1.5),
                new CubeStreamPayload.ActorControl(1, 8, actor, 17, CubeStreamPayload.ActorControl.Action.RELEASE, -17.5, 9048.25, -1.5),
                new CubeStreamPayload.ActorControl(1, 9, actor, 17, CubeStreamPayload.ActorControl.Action.DETACH, -17.5, -10952.25, -1.5),
                new CubeStreamPayload.Sky(1, 10, new dev.neptune.cubic.CubeSkyColumn(-3014, 4666, skyHeights)),
                new CubeStreamPayload.ForgetSky(1, 11, -3014, 4666),
                new CubeStreamPayload.Render(1, 12, snapshot.position(), 4, 2, true))) {
                var buffer = new RegistryByteBuf(Unpooled.buffer(), registries);
                var repeated = new RegistryByteBuf(Unpooled.buffer(), registries);
                try {
                    CubeStreamPayload.CODEC.encode(buffer, message);
                    byte[] encoded = new byte[buffer.readableBytes()]; buffer.getBytes(0, encoded);
                    var decoded = CubeStreamPayload.CODEC.decode(buffer);
                    if (message instanceof CubeStreamPayload.ActorControl) {
                        require(message.equals(decoded), "Actor UUID, transition, action and full signed coordinates roundtrip exactly");
                    }
                    require(buffer.readableBytes() == 0, "Exactly one bounded envelope decoded");
                    CubeStreamPayload.CODEC.encode(repeated, decoded);
                    byte[] roundtrip = new byte[repeated.readableBytes()]; repeated.readBytes(roundtrip);
                    require(java.util.Arrays.equals(encoded, roundtrip), "Exact signed coordinates, session, palettes and metadata roundtrip");
                } finally { buffer.release(); repeated.release(); }
            }
            reject(registries, buffer -> buffer.writeInt(CubeStreamPayload.PROTOCOL + 1), "Unknown protocol");
            reject(registries, buffer -> buffer.writeInt(CubeStreamPayload.PROTOCOL - 1), "Older protocol");
            reject(registries, buffer -> { header(buffer, 255); }, "Unknown operation");
            var oversized = new RegistryByteBuf(Unpooled.buffer(), registries);
            try {
                header(oversized, 1); oversized.writeInt(0); oversized.writeInt(565); oversized.writeInt(0);
                oversized.writeByte(dev.neptune.cubic.CubeRole.VISUAL.ordinal()); oversized.writeInt(1); oversized.writeVarInt(65537);
                boolean rejectedByLimit = false;
                try { CubeStreamPayload.CODEC.decode(oversized); }
                catch (RuntimeException expected) {
                    rejectedByLimit = expected.getMessage() != null && expected.getMessage().contains("65537") && expected.getMessage().contains("65536");
                }
                require(rejectedByLimit, "Oversized compressed envelope rejected by its length limit, rather than truncated metadata");
            } finally { oversized.release(); }
            reject(registries, buffer -> { header(buffer, 1); buffer.writeInt(0); }, "Truncated signed position");
            reject(registries, buffer -> { header(buffer, 5); buffer.writeInt(-3014); buffer.writeInt(4666); buffer.writeInt(11000); }, "Truncated fixed256-ray sky record");
            reject(registries, buffer -> { header(buffer, 6); buffer.writeInt(-3014); }, "Truncated sky invalidation");
            reject(registries, buffer -> { header(buffer, 7); buffer.writeInt(-3014); }, "Truncated certified render window");
            rejectRecord(() -> new CubeStreamPayload.Render(1, 1, snapshot.position(), -1, 2, false), "Negative horizontal render distance");
            rejectRecord(() -> new CubeStreamPayload.Render(1, 1, snapshot.position(), 2, 1025, false), "Excessive vertical render distance");
            verifyActorControls(registries, actor);
            verifyRespawnFence(registries, actor);
            var wrong = new CubePosition(snapshot.position().x(), snapshot.position().y() + 1, snapshot.position().z());
            try {
                CubeTransferCodec.decode(new CubeStreamPayload.Data(1, 1, wrong, data.uncompressedBytes(), data.compressed()),
                    PalettesFactory.fromRegistryManager(registries));
                throw new AssertionError("Mismatched inner/outer cube must fail");
            } catch (IOException expected) { }
            NeptuneMod.LOGGER.info("CUBE NETWORK CODEC PASS: thirteen visual/physics/control/sky/render envelopes exact roundtrip; unknown protocol/op/action, explicit length-limit rejection, truncated input/sky/render, invalid distances/actor metadata/coordinates and inner/outer identity mismatch rejected");
            NeptuneMod.LOGGER.info("CUBE RESPAWN FENCE CODEC PASS: exact32-byte session/transition/UUID roundtrip; nonpositive IDs, null actor and truncated fields rejected");
        } catch (IOException failure) { throw new AssertionError("Native cube network codec", failure); }
    }
    private static void header(RegistryByteBuf buffer, int operation) {
        buffer.writeInt(CubeStreamPayload.PROTOCOL); buffer.writeByte(operation); buffer.writeLong(1); buffer.writeLong(1);
    }
    private static void verifyRespawnFence(DynamicRegistryManager registries, UUID actor) {
        for (var fence : List.of(new CubeRespawnPayload(1, 1, actor),
            new CubeRespawnPayload(Long.MAX_VALUE, Long.MAX_VALUE - 1, new UUID(Long.MIN_VALUE, Long.MAX_VALUE)))) {
            var buffer = new RegistryByteBuf(Unpooled.buffer(), registries);
            try {
                CubeRespawnPayload.CODEC.encode(buffer, fence);
                require(buffer.readableBytes() == 32, "Respawn fence has exactly four fixed-width longs");
                var decoded = CubeRespawnPayload.CODEC.decode(buffer);
                require(fence.equals(decoded) && buffer.readableBytes() == 0,
                    "Respawn session, transition token and full signed UUID bits roundtrip exactly");
            } finally { buffer.release(); }
        }
        for (long invalid : new long[] {0, -1, Long.MIN_VALUE}) {
            rejectRecord(() -> new CubeRespawnPayload(invalid, 1, actor), "Nonpositive respawn session");
            rejectRecord(() -> new CubeRespawnPayload(1, invalid, actor), "Nonpositive respawn transition");
            for (boolean invalidSession : new boolean[] {true, false}) {
                var buffer = new RegistryByteBuf(Unpooled.buffer(), registries);
                try {
                    buffer.writeLong(invalidSession ? invalid : 1); buffer.writeLong(invalidSession ? 1 : invalid);
                    buffer.writeUuid(actor);
                    boolean rejected = false;
                    try { CubeRespawnPayload.CODEC.decode(buffer); }
                    catch (IllegalArgumentException expected) { rejected = true; }
                    require(rejected, "Complete respawn fence rejects invalid wire identity");
                } finally { buffer.release(); }
            }
        }
        boolean nullRejected = false;
        try { new CubeRespawnPayload(1, 1, null); }
        catch (NullPointerException expected) { nullRejected = true; }
        require(nullRejected, "Respawn fence rejects a null actor");
        for (int length : new int[] {0, 7, 8, 15, 16, 23, 24, 31}) {
            var buffer = new RegistryByteBuf(Unpooled.buffer(), registries);
            try {
                CubeRespawnPayload.CODEC.encode(buffer, new CubeRespawnPayload(1, 2, actor));
                buffer.writerIndex(length);
                boolean rejected = false;
                try { CubeRespawnPayload.CODEC.decode(buffer); }
                catch (IndexOutOfBoundsException expected) { rejected = true; }
                require(rejected, "Truncated respawn field rejects at wire length " + length);
            } finally { buffer.release(); }
        }
    }
    private static void verifyActorControls(DynamicRegistryManager registries, UUID actor) {
        var unknown = new RegistryByteBuf(Unpooled.buffer(), registries);
        try {
            control(unknown, actor, 1, 255, 0, 9048, 0);
            boolean rejected = false;
            try { CubeStreamPayload.CODEC.decode(unknown); }
            catch (IllegalArgumentException expected) {
                rejected = expected.getMessage() != null && expected.getMessage().contains("Unknown cube actor control action");
            }
            require(rejected, "Complete unknown-action envelope fails action validation rather than truncation");
        } finally { unknown.release(); }
        var truncated = new RegistryByteBuf(Unpooled.buffer(), registries);
        try {
            control(truncated, actor, 1, 0, 0, 9048, 0);
            truncated.writerIndex(truncated.writerIndex() - 1);
            boolean rejected = false;
            try { CubeStreamPayload.CODEC.decode(truncated); }
            catch (IndexOutOfBoundsException expected) { rejected = true; }
            require(rejected, "Truncated control coordinate cannot decode a complete actor envelope");
        } finally { truncated.release(); }
        rejectRecord(() -> new CubeStreamPayload.ActorControl(1, 1, null, 1, CubeStreamPayload.ActorControl.Action.HOLD, 0, 0, 0), "Null actor");
        rejectRecord(() -> new CubeStreamPayload.ActorControl(1, 1, actor, 1, null, 0, 0, 0), "Null control action");
        for (long invalid : new long[] {0, -1, Long.MIN_VALUE}) {
            rejectRecord(() -> new CubeStreamPayload.ActorControl(1, 1, actor, invalid, CubeStreamPayload.ActorControl.Action.HOLD, 0, 0, 0), "Nonpositive transition");
            reject(registries, buffer -> control(buffer, actor, invalid, 0, 0, 9048, 0), "Invalid wire transition");
        }
        for (double invalid : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            for (int axis = 0; axis < 3; axis++) {
                double x = axis == 0 ? invalid : -17.5, y = axis == 1 ? invalid : -10952.25, z = axis == 2 ? invalid : -1.5;
                rejectRecord(() -> new CubeStreamPayload.ActorControl(1, 1, actor, 1, CubeStreamPayload.ActorControl.Action.BIND, x, y, z), "Nonfinite control coordinate");
                reject(registries, buffer -> control(buffer, actor, 1, 1, x, y, z), "Nonfinite wire coordinate");
            }
        }
    }
    private static void control(RegistryByteBuf buffer, UUID actor, long transition, int action, double x, double y, double z) {
        header(buffer, 4);
        buffer.writeLong(actor.getMostSignificantBits()); buffer.writeLong(actor.getLeastSignificantBits());
        buffer.writeLong(transition); buffer.writeByte(action);
        buffer.writeDouble(x); buffer.writeDouble(y); buffer.writeDouble(z);
    }
    private static void rejectRecord(Runnable construct, String label) {
        try { construct.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(label);
    }
    private static void reject(DynamicRegistryManager registries, java.util.function.Consumer<RegistryByteBuf> write, String label) {
        var buffer = new RegistryByteBuf(Unpooled.buffer(), registries);
        try {
            write.accept(buffer);
            try { CubeStreamPayload.CODEC.decode(buffer); }
            catch (RuntimeException expected) { return; }
            throw new AssertionError(label);
        } finally { buffer.release(); }
    }
    private static void require(boolean result, String message) { if (!result) { throw new AssertionError(message); } }
}
