package dev.neptune.network.cubic;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import java.util.Objects;
import java.util.UUID;

/** Tiny owner-thread fence sent before the native replacement packet, independently of worker encoding. */
public record CubeRespawnPayload(long session, long transition, UUID actor) implements CustomPayload {
    public static final Id<CubeRespawnPayload> ID = new Id<>(Identifier.of("neptune", "cube_respawn_v1"));
    public CubeRespawnPayload {
        if (session < 1 || transition < 1) { throw new IllegalArgumentException("Invalid cube replacement identity"); }
        Objects.requireNonNull(actor);
    }
    @Override public Id<CubeRespawnPayload> getId() { return ID; }
    public static final PacketCodec<RegistryByteBuf, CubeRespawnPayload> CODEC = PacketCodec.ofStatic((buffer, value) -> {
        buffer.writeLong(value.session()); buffer.writeLong(value.transition()); buffer.writeUuid(value.actor());
    }, buffer -> new CubeRespawnPayload(buffer.readLong(), buffer.readLong(), buffer.readUuid()));
}
