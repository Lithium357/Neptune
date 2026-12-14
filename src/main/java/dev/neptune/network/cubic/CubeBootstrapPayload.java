package dev.neptune.network.cubic;

import dev.neptune.cubic.CubeWorldDefinition;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.Objects;
import java.util.UUID;

/** Registry-independent configuration fence, delivered before vanilla spawn preparation. */
public record CubeBootstrapPayload(long token, UUID actor, CubeWorldDefinition definition) implements CustomPayload {
    public static final Id<CubeBootstrapPayload> ID = new Id<>(Identifier.of("neptune", "cube_bootstrap_v1"));
    public CubeBootstrapPayload {
        if (token < 1) { throw new IllegalArgumentException("Invalid bootstrap identity"); }
        Objects.requireNonNull(actor); Objects.requireNonNull(definition);
    }
    @Override public Id<CubeBootstrapPayload> getId() { return ID; }
    public static final PacketCodec<PacketByteBuf, CubeBootstrapPayload> CODEC = PacketCodec.ofStatic((buffer, value) -> {
        buffer.writeLong(value.token()); buffer.writeUuid(value.actor());
        var d = value.definition(); buffer.writeLong(d.seed()); buffer.writeInt(d.width()); buffer.writeInt(d.length());
        buffer.writeInt(d.minimumY()); buffer.writeInt(d.height()); buffer.writeInt(d.seaLevel()); buffer.writeString(d.generatorFingerprint(), 256);
    }, buffer -> new CubeBootstrapPayload(buffer.readLong(), buffer.readUuid(), new CubeWorldDefinition(buffer.readLong(), buffer.readInt(),
        buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readString(256))));
    public record Receipt(long token) implements CustomPayload {
        public static final Id<Receipt> ID = new Id<>(Identifier.of("neptune", "cube_bootstrap_receipt_v1"));
        public Receipt { if (token < 1) { throw new IllegalArgumentException("Invalid bootstrap receipt"); } }
        @Override public Id<Receipt> getId() { return ID; }
        public static final PacketCodec<PacketByteBuf, Receipt> CODEC = PacketCodec.ofStatic((buffer, value) -> buffer.writeLong(value.token()), buffer -> new Receipt(buffer.readLong()));
    }
}
