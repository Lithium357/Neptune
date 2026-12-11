package dev.neptune.network.cubic;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record CubeReceiptPayload(long session, long sequence, boolean accepted, String reason) implements CustomPayload {
    public static final Id<CubeReceiptPayload> ID = new Id<>(Identifier.of("neptune", "cube_receipt_v1"));
    public static final PacketCodec<RegistryByteBuf, CubeReceiptPayload> CODEC = PacketCodec.ofStatic((buffer, value) -> {
        buffer.writeLong(value.session); buffer.writeLong(value.sequence); buffer.writeBoolean(value.accepted); buffer.writeString(value.reason, 256);
    }, buffer -> new CubeReceiptPayload(buffer.readLong(), buffer.readLong(), buffer.readBoolean(), buffer.readString(256)));
    public CubeReceiptPayload {
        if (session <= 0 || sequence < 0 || reason == null || reason.length() > 256) { throw new IllegalArgumentException("Invalid cube stream receipt"); }
    }
    @Override public Id<CubeReceiptPayload> getId() { return ID; }
}
