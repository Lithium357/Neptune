package dev.neptune.network.cubic;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/** Signed coordinates; placing carries a right-click interaction/placement, false carries creative breaking. */
public record CubeBlockActionPayload(long session, boolean placing, Hand hand, BlockPos position, Direction side,
                                     double hitX, double hitY, double hitZ) implements CustomPayload {
    public static final Id<CubeBlockActionPayload> ID = new Id<>(Identifier.of("neptune", "cube_block_action_v1"));
    public static final PacketCodec<RegistryByteBuf, CubeBlockActionPayload> CODEC = PacketCodec.ofStatic((buffer, value) -> {
        buffer.writeLong(value.session); buffer.writeBoolean(value.placing); buffer.writeEnumConstant(value.hand);
        buffer.writeInt(value.position.getX()); buffer.writeInt(value.position.getY()); buffer.writeInt(value.position.getZ());
        buffer.writeEnumConstant(value.side); buffer.writeDouble(value.hitX); buffer.writeDouble(value.hitY); buffer.writeDouble(value.hitZ);
    }, buffer -> new CubeBlockActionPayload(buffer.readLong(), buffer.readBoolean(), buffer.readEnumConstant(Hand.class),
        new BlockPos(buffer.readInt(), buffer.readInt(), buffer.readInt()), buffer.readEnumConstant(Direction.class),
        buffer.readDouble(), buffer.readDouble(), buffer.readDouble()));

    public CubeBlockActionPayload {
        java.util.Objects.requireNonNull(hand); java.util.Objects.requireNonNull(position); java.util.Objects.requireNonNull(side);
        position = position.toImmutable();
        if (session < 1 || !fraction(hitX) || !fraction(hitY) || !fraction(hitZ)) { throw new IllegalArgumentException("Invalid cubic block action"); }
    }
    private static boolean fraction(double value) { return Double.isFinite(value) && value >= 0 && value <= 1; }
    public Vec3d hit() { return new Vec3d(position.getX() + hitX, position.getY() + hitY, position.getZ() + hitZ); }
    @Override public Id<CubeBlockActionPayload> getId() { return ID; }
}
