package dev.neptune.network.cubic;

import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.minecraft.world.chunk.PalettesFactory;
import java.io.IOException;

public final class CubeTransferCodec {
    public static final int MAXIMUM_WIRE_BYTES = CubeTransferCompression.MAXIMUM_WIRE_BYTES;
    private CubeTransferCodec() { }
    public static CubeStreamPayload.Data encode(long session, long sequence, NativeCubeSnapshot snapshot, PalettesFactory palettes) throws IOException {
        return encode(session, sequence, snapshot, palettes, dev.neptune.cubic.CubeRole.VISUAL);
    }
    public static CubeStreamPayload.Data encode(long session, long sequence, NativeCubeSnapshot snapshot, PalettesFactory palettes, dev.neptune.cubic.CubeRole role) throws IOException {
        if (snapshot.format() == NativeCubeSnapshot.BLOCK_ENTITY_FORMAT) { throw new IOException("Private block-entity records require an owner-captured client projection"); }
        byte[] raw = snapshot.encode(palettes);
        return new CubeStreamPayload.Data(session, sequence, snapshot.position(), raw.length, CubeTransferCompression.pack(raw), role);
    }
    public static NativeCubeSnapshot decode(CubeStreamPayload.Data data, PalettesFactory palettes) throws IOException {
        var snapshot = NativeCubeSnapshot.decode(CubeTransferCompression.unpack(data.uncompressedBytes(), data.compressed()), palettes);
        if (snapshot.format() == NativeCubeSnapshot.BLOCK_ENTITY_FORMAT) { throw new IOException("Private block-entity record received on the client stream"); }
        if (!snapshot.position().equals(data.position())) { throw new IOException("Cube transfer envelope/palette identity mismatch"); }
        return snapshot;
    }
}
