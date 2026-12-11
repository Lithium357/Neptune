package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.CubeStreamPayload;
import dev.neptune.network.cubic.CubeTransferCodec;
import io.netty.buffer.Unpooled;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.world.World;
import net.minecraft.world.chunk.PalettesFactory;
import dev.neptune.world.cubic.NativeCubeSnapshot;

import java.io.IOException;
import java.util.List;

final class CubeNetworkCodecChecks {
    private CubeNetworkCodecChecks() { }
    static void verify(DynamicRegistryManager registries, NativeCubeSnapshot snapshot) {
        try {
            var data = CubeTransferCodec.encode(1, 1, snapshot, PalettesFactory.fromRegistryManager(registries));
            var definition = CubeWorldDefinition.proposedPrimary(1, "network-codec-check-v1");
            for (var message : List.of(new CubeStreamPayload.Begin(1, 0, World.OVERWORLD.getValue(), definition), data,
                new CubeStreamPayload.Forget(1, 2, snapshot.position()), new CubeStreamPayload.End(1, 3))) {
                var buffer = new RegistryByteBuf(Unpooled.buffer(), registries);
                var repeated = new RegistryByteBuf(Unpooled.buffer(), registries);
                try {
                    CubeStreamPayload.CODEC.encode(buffer, message);
                    byte[] encoded = new byte[buffer.readableBytes()]; buffer.getBytes(0, encoded);
                    var decoded = CubeStreamPayload.CODEC.decode(buffer);
                    require(buffer.readableBytes() == 0, "Exactly one bounded envelope decoded");
                    CubeStreamPayload.CODEC.encode(repeated, decoded);
                    byte[] roundtrip = new byte[repeated.readableBytes()]; repeated.readBytes(roundtrip);
                    require(java.util.Arrays.equals(encoded, roundtrip), "Exact signed coordinates, session, palettes and metadata roundtrip");
                } finally { buffer.release(); repeated.release(); }
            }
            reject(registries, buffer -> buffer.writeInt(CubeStreamPayload.PROTOCOL + 1), "Unknown protocol");
            reject(registries, buffer -> { header(buffer, 255); }, "Unknown operation");
            reject(registries, buffer -> {
                header(buffer, 1); buffer.writeInt(0); buffer.writeInt(565); buffer.writeInt(0);
                buffer.writeInt(1); buffer.writeVarInt(65537);
            }, "Oversized compressed envelope rejected before reading or allocating body");
            reject(registries, buffer -> { header(buffer, 1); buffer.writeInt(0); }, "Truncated signed position");
            var wrong = new CubePosition(snapshot.position().x(), snapshot.position().y() + 1, snapshot.position().z());
            try {
                CubeTransferCodec.decode(new CubeStreamPayload.Data(1, 1, wrong, data.uncompressedBytes(), data.compressed()),
                    PalettesFactory.fromRegistryManager(registries));
                throw new AssertionError("Mismatched inner/outer cube must fail");
            } catch (IOException expected) { }
            NeptuneMod.LOGGER.info("CUBE NETWORK CODEC PASS: four envelopes exact roundtrip; unknown protocol/op, oversized/truncated input and inner/outer identity mismatch rejected");
        } catch (IOException failure) { throw new AssertionError("Native cube network codec", failure); }
    }
    private static void header(RegistryByteBuf buffer, int operation) {
        buffer.writeInt(CubeStreamPayload.PROTOCOL); buffer.writeByte(operation); buffer.writeLong(1); buffer.writeLong(1);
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
