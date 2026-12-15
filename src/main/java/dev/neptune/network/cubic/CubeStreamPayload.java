package dev.neptune.network.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeRole;
import dev.neptune.cubic.CubeWorldDefinition;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Explicit cube envelopes; no native packed block positions or full-column packet format. */
public sealed interface CubeStreamPayload extends CustomPayload {
    int PROTOCOL = 6;
    Id<CubeStreamPayload> ID = new Id<>(Identifier.of("neptune", "cube_stream_v6"));
    long session();
    long sequence();
    @Override default Id<CubeStreamPayload> getId() { return ID; }
    record Begin(long session, long sequence, Identifier dimension, CubeWorldDefinition definition) implements CubeStreamPayload {
        public Begin {
            check(session, sequence);
            if (sequence != 0 || dimension == null || dimension.toString().length() > 256 || definition == null) { throw new IllegalArgumentException("Invalid cube stream begin"); }
        }
    }
    record Data(long session, long sequence, CubePosition position, int uncompressedBytes, byte[] compressed, CubeRole role) implements CubeStreamPayload {
        public Data(long session, long sequence, CubePosition position, int uncompressedBytes, byte[] compressed) {
            this(session, sequence, position, uncompressedBytes, compressed, CubeRole.VISUAL);
        }
        public Data {
            check(session, sequence);
            if (sequence == 0 || position == null || role == null || uncompressedBytes < 1 || uncompressedBytes > CubeTransferCompression.MAXIMUM_RAW_BYTES
                || compressed == null || compressed.length == 0 || compressed.length > CubeTransferCompression.MAXIMUM_WIRE_BYTES) {
                throw new IllegalArgumentException("Invalid cube stream data");
            }
            compressed = compressed.clone();
        }
        @Override public byte[] compressed() { return compressed.clone(); }
        public int wireBytes() { return compressed.length; }
    }
    record Forget(long session, long sequence, CubePosition position, CubeRole role) implements CubeStreamPayload {
        public Forget(long session, long sequence, CubePosition position) { this(session, sequence, position, CubeRole.VISUAL); }
        public Forget { check(session, sequence); if (sequence == 0 || position == null || role == null) { throw new IllegalArgumentException("Invalid cube forget"); } }
    }
    record End(long session, long sequence) implements CubeStreamPayload {
        public End { check(session, sequence); if (sequence == 0) { throw new IllegalArgumentException("Invalid cube end"); } }
    }
    record Sky(long session, long sequence, dev.neptune.cubic.CubeSkyColumn column) implements CubeStreamPayload {
        public Sky { check(session, sequence); if (sequence == 0 || column == null) { throw new IllegalArgumentException("Invalid sky delivery"); } }
    }
    record ForgetSky(long session, long sequence, int x, int z) implements CubeStreamPayload {
        public ForgetSky {
            check(session, sequence); new CubePosition(x, 0, z);
            if (sequence == 0) { throw new IllegalArgumentException("Invalid sky invalidation"); }
        }
    }
    record Render(long session, long sequence, CubePosition center, int horizontal, int vertical, boolean following) implements CubeStreamPayload {
        public Render {
            check(session, sequence);
            if (sequence == 0 || center == null || horizontal < 0 || horizontal > 1024 || vertical < 0 || vertical > 1024) {
                throw new IllegalArgumentException("Invalid certified render window");
            }
        }
    }
    record ActorControl(long session, long sequence, java.util.UUID actor, long transition, Action action, double x, double y, double z) implements CubeStreamPayload {
        public enum Action { HOLD, BIND, RELEASE, DETACH }
        public ActorControl {
            check(session, sequence);
            if (sequence == 0 || actor == null || transition < 1 || action == null || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("Invalid cube actor control");
            }
        }
    }
    private static void check(long session, long sequence) {
        if (session <= 0 || sequence < 0) { throw new IllegalArgumentException("Invalid cube stream session/sequence"); }
    }
    private static CubePosition readPosition(RegistryByteBuf buffer) { return new CubePosition(buffer.readInt(), buffer.readInt(), buffer.readInt()); }
    private static void writePosition(RegistryByteBuf buffer, CubePosition position) {
        buffer.writeInt(position.x()); buffer.writeInt(position.y()); buffer.writeInt(position.z());
    }
    private static CubeRole readRole(RegistryByteBuf buffer) {
        return switch (buffer.readUnsignedByte()) {
            case 0 -> CubeRole.VISUAL;
            case 1 -> CubeRole.PHYSICS;
            default -> throw new IllegalArgumentException("Unknown cube ownership role");
        };
    }
    PacketCodec<RegistryByteBuf, CubeStreamPayload> CODEC = PacketCodec.ofStatic((buffer, value) -> {
        buffer.writeInt(PROTOCOL);
        buffer.writeByte(value instanceof Begin ? 0 : value instanceof Data ? 1 : value instanceof Forget ? 2 : value instanceof End ? 3 : value instanceof ActorControl ? 4 : value instanceof Sky ? 5 : value instanceof ForgetSky ? 6 : 7);
        buffer.writeLong(value.session()); buffer.writeLong(value.sequence());
        if (value instanceof Begin begin) {
            buffer.writeString(begin.dimension().toString(), 256);
            var d = begin.definition();
            buffer.writeLong(d.seed()); buffer.writeInt(d.width()); buffer.writeInt(d.length());
            buffer.writeInt(d.minimumY()); buffer.writeInt(d.height()); buffer.writeInt(d.seaLevel()); buffer.writeString(d.generatorFingerprint(), 256);
        } else if (value instanceof Data data) {
            writePosition(buffer, data.position()); buffer.writeByte(data.role().ordinal()); buffer.writeInt(data.uncompressedBytes()); buffer.writeByteArray(data.compressed);
        } else if (value instanceof Forget forget) { writePosition(buffer, forget.position()); buffer.writeByte(forget.role().ordinal()); }
        else if (value instanceof Sky sky) {
            buffer.writeInt(sky.column().x()); buffer.writeInt(sky.column().z());
            for (int height : sky.column().blockers()) { buffer.writeInt(height); }
        } else if (value instanceof ForgetSky sky) { buffer.writeInt(sky.x()); buffer.writeInt(sky.z()); }
        else if (value instanceof Render render) {
            writePosition(buffer, render.center()); buffer.writeInt(render.horizontal()); buffer.writeInt(render.vertical()); buffer.writeBoolean(render.following());
        } else if (value instanceof ActorControl control) {
            buffer.writeLong(control.actor().getMostSignificantBits()); buffer.writeLong(control.actor().getLeastSignificantBits());
            buffer.writeLong(control.transition()); buffer.writeByte(control.action().ordinal());
            buffer.writeDouble(control.x()); buffer.writeDouble(control.y()); buffer.writeDouble(control.z());
        }
    }, buffer -> {
        if (buffer.readInt() != PROTOCOL) { throw new IllegalArgumentException("Unsupported Neptune cube stream protocol"); }
        int operation = buffer.readUnsignedByte(); long session = buffer.readLong(), sequence = buffer.readLong();
        return switch (operation) {
            case 0 -> new Begin(session, sequence, Identifier.of(buffer.readString(256)), new CubeWorldDefinition(buffer.readLong(), buffer.readInt(), buffer.readInt(),
                buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readString(256)));
            case 1 -> readData(buffer, session, sequence);
            case 2 -> new Forget(session, sequence, readPosition(buffer), readRole(buffer));
            case 3 -> new End(session, sequence);
            case 4 -> readControl(buffer, session, sequence);
            case 5 -> readSky(buffer, session, sequence);
            case 6 -> new ForgetSky(session, sequence, buffer.readInt(), buffer.readInt());
            case 7 -> new Render(session, sequence, readPosition(buffer), buffer.readInt(), buffer.readInt(), buffer.readBoolean());
            default -> throw new IllegalArgumentException("Unknown cube stream operation");
        };
    });
    private static Sky readSky(RegistryByteBuf buffer, long session, long sequence) {
        int x = buffer.readInt(), z = buffer.readInt();
        int[] blockers = new int[256];
        for (int i = 0; i < blockers.length; i++) { blockers[i] = buffer.readInt(); }
        return new Sky(session, sequence, new dev.neptune.cubic.CubeSkyColumn(x, z, blockers));
    }
    private static Data readData(RegistryByteBuf buffer, long session, long sequence) {
        var position = readPosition(buffer); var role = readRole(buffer);
        return new Data(session, sequence, position, buffer.readInt(), buffer.readByteArray(CubeTransferCompression.MAXIMUM_WIRE_BYTES), role);
    }
    private static ActorControl readControl(RegistryByteBuf buffer, long session, long sequence) {
        var actor = new java.util.UUID(buffer.readLong(), buffer.readLong()); long transition = buffer.readLong();
        int operation = buffer.readUnsignedByte();
        if (operation >= ActorControl.Action.values().length) { throw new IllegalArgumentException("Unknown cube actor control action"); }
        return new ActorControl(session, sequence, actor, transition, ActorControl.Action.values()[operation], buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
    }
}
