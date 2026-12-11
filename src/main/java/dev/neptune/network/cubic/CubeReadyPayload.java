package dev.neptune.network.cubic;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record CubeReadyPayload(int protocol, int maximumPendingMessages, int maximumResidentCubes, long maximumResidentBytes) implements CustomPayload {
    public static final Id<CubeReadyPayload> ID = new Id<>(Identifier.of("neptune", "cube_ready_v1"));
    public static final PacketCodec<RegistryByteBuf, CubeReadyPayload> CODEC = PacketCodec.ofStatic((buffer, value) -> {
        buffer.writeInt(value.protocol); buffer.writeInt(value.maximumPendingMessages); buffer.writeInt(value.maximumResidentCubes); buffer.writeLong(value.maximumResidentBytes);
    }, buffer -> new CubeReadyPayload(buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readLong()));
    public CubeReadyPayload {
        if (protocol < 0 || protocol > 65535 || maximumPendingMessages < 1 || maximumPendingMessages > 4096
            || maximumResidentCubes < 1 || maximumResidentCubes > 1048576 || maximumResidentBytes < 1048576) {
            throw new IllegalArgumentException("Invalid cube stream readiness limits");
        }
    }
    @Override public Id<CubeReadyPayload> getId() { return ID; }
}
