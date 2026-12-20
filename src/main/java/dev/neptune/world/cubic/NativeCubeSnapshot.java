package dev.neptune.world.cubic;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.neptune.cubic.CubePosition;
import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.PalettesFactory;
import net.minecraft.world.chunk.ReadableContainer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Objects;

/** An independent native16³ palette snapshot; this does not install a cube into Minecraft's column world. */
public final class NativeCubeSnapshot {
    public static final int FORMAT = 1;
    public static final int MAXIMUM_PAYLOAD_BYTES = 2 * 1024 * 1024;
    private static final int MINIMUM_CUBE_COORDINATE = Integer.MIN_VALUE / CubePosition.SIZE;
    private static final int MAXIMUM_CUBE_COORDINATE = (Integer.MAX_VALUE - (CubePosition.SIZE - 1)) / CubePosition.SIZE;
    private static final Codec<Integer> COORDINATE_CODEC = Codec.intRange(MINIMUM_CUBE_COORDINATE, MAXIMUM_CUBE_COORDINATE);

    private record Saved(int format, int x, int y, int z, PalettedContainer<BlockState> blocks,
        ReadableContainer<RegistryEntry<Biome>> biomes) { }

    private final CubePosition position;
    private final ChunkSection section;

    /** Caller owns/synchronizes the source section while this defensive copy is taken. */
    public NativeCubeSnapshot(CubePosition position, ChunkSection section) {
        this.position = Objects.requireNonNull(position, "Cube position");
        checkCoordinate(position.x());
        checkCoordinate(position.y());
        checkCoordinate(position.z());
        this.section = Objects.requireNonNull(section, "Native cube section").copy();
        this.section.calculateCounts();
    }

    public CubePosition position() { return position; }

    /** Native counts are recalculated after the defensive copy, including nonempty fluids. */
    public boolean isEmpty() { return section.isEmpty(); }

    public BlockState blockState(int localX, int localY, int localZ) {
        checkLocal(localX, localY, localZ);
        return section.getBlockState(localX, localY, localZ);
    }

    public ChunkSection copySection() { return section.copy(); }

    public RegistryEntry<Biome> biome(int x, int y, int z) {
        if (x < 0 || x > 3 || y < 0 || y > 3 || z < 0 || z > 3) { throw new IllegalArgumentException("Biome outside local cube"); }
        return section.getBiome(x, y, z);
    }

    /** Conservative cache charge derived from native palette/storage size, not measured JVM heap. */
    public long estimatedResidentBytes() { return Math.addExact(4096L, Math.multiplyExact(16L, section.getPacketSize())); }

    public byte[] encode(PalettesFactory palettes) throws IOException {
        Objects.requireNonNull(palettes, "Native palettes");
        var saved = new Saved(FORMAT, position.x(), position.y(), position.z(),
            section.getBlockStateContainer(), section.getBiomeContainer());
        try {
            var encoded = codec(palettes).encodeStart(NbtOps.INSTANCE, saved).getOrThrow();
            if (!(encoded instanceof net.minecraft.nbt.NbtCompound compound)) { throw new IOException("Native cube must encode as a compound"); }
            var bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(bytes)) { NbtIo.writeCompound(compound, output); }
            byte[] payload = bytes.toByteArray();
            if (payload.length > MAXIMUM_PAYLOAD_BYTES) { throw new IOException("Native cube exceeds bounded payload size"); }
            return payload;
        } catch (RuntimeException invalid) {
            throw new IOException("Cannot encode native cube palette", invalid);
        }
    }

    public static NativeCubeSnapshot decode(byte[] payload, PalettesFactory palettes) throws IOException {
        Objects.requireNonNull(payload, "Native cube payload");
        Objects.requireNonNull(palettes, "Native palettes");
        if (payload.length == 0 || payload.length > MAXIMUM_PAYLOAD_BYTES) { throw new IOException("Invalid native cube payload size"); }
        try (var input = new DataInputStream(new ByteArrayInputStream(payload))) {
            var compound = NbtIo.readCompound(input, NbtSizeTracker.of(8L * MAXIMUM_PAYLOAD_BYTES));
            if (input.available() != 0) { throw new IOException("Trailing data after native cube payload"); }
            var saved = codec(palettes).parse(NbtOps.INSTANCE, compound).getOrThrow();
            var position = new CubePosition(saved.x(), saved.y(), saved.z());
            return new NativeCubeSnapshot(position, new ChunkSection(saved.blocks(), saved.biomes()));
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid native cube palette or envelope", invalid);
        }
    }

    private static Codec<Saved> codec(PalettesFactory palettes) {
        return RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(FORMAT, FORMAT).fieldOf("format").forGetter(Saved::format),
            COORDINATE_CODEC.fieldOf("cube_x").forGetter(Saved::x),
            COORDINATE_CODEC.fieldOf("cube_y").forGetter(Saved::y),
            COORDINATE_CODEC.fieldOf("cube_z").forGetter(Saved::z),
            palettes.blockStatesContainerCodec().fieldOf("block_states").forGetter(Saved::blocks),
            palettes.biomeContainerCodec().fieldOf("biomes").forGetter(Saved::biomes)
        ).apply(instance, Saved::new));
    }

    private static void checkCoordinate(int coordinate) {
        if (coordinate < MINIMUM_CUBE_COORDINATE || coordinate > MAXIMUM_CUBE_COORDINATE) {
            throw new IllegalArgumentException("Cube coordinate cannot represent all16 local block positions");
        }
    }

    private static void checkLocal(int x, int y, int z) {
        if (x < 0 || x >= CubePosition.SIZE || y < 0 || y >= CubePosition.SIZE || z < 0 || z >= CubePosition.SIZE) {
            throw new IllegalArgumentException("Native cube local coordinates must be0..15");
        }
    }
}
