package dev.neptune.network.cubic;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.Hand;
import java.util.Objects;

/** Mining controls retain the full signed block coordinates and exact native ray hit. */
public record CubeMiningActionPayload(Action action, CubeBlockActionPayload target) implements CustomPayload {
    public enum Action { START, CONTINUE, CANCEL }
    public static final Id<CubeMiningActionPayload> ID = new Id<>(Identifier.of("neptune", "cube_mining_v1"));
    public static final PacketCodec<RegistryByteBuf, CubeMiningActionPayload> CODEC = PacketCodec.ofStatic((buffer, value) -> {
        buffer.writeEnumConstant(value.action); CubeBlockActionPayload.CODEC.encode(buffer, value.target);
    }, buffer -> new CubeMiningActionPayload(buffer.readEnumConstant(Action.class), CubeBlockActionPayload.CODEC.decode(buffer)));
    public CubeMiningActionPayload {
        Objects.requireNonNull(action); Objects.requireNonNull(target);
        if (target.placing() || target.hand() != Hand.MAIN_HAND) { throw new IllegalArgumentException("Invalid mining hand/action"); }
    }
    @Override public Id<CubeMiningActionPayload> getId() { return ID; }
}
