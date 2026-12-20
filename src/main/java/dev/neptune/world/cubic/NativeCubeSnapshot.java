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
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Objects;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;

/** An independent native 16x16x16 palette snapshot; this does not install a cube into Minecraft's column world. */
public final class NativeCubeSnapshot {
    public static final int FORMAT = 1;
    public static final int BLOCK_ENTITY_FORMAT = 2;
    public static final int CLIENT_BLOCK_ENTITY_FORMAT = 3;
    public static final int MAXIMUM_PAYLOAD_BYTES = 2 * 1024 * 1024;
    private static final int MINIMUM_CUBE_COORDINATE = Integer.MIN_VALUE / CubePosition.SIZE;
    private static final int MAXIMUM_CUBE_COORDINATE = (Integer.MAX_VALUE - (CubePosition.SIZE - 1)) / CubePosition.SIZE;
    private static final Codec<Integer> COORDINATE_CODEC = Codec.intRange(MINIMUM_CUBE_COORDINATE, MAXIMUM_CUBE_COORDINATE);

    private record Saved(int format, int x, int y, int z, PalettedContainer<BlockState> blocks,
        ReadableContainer<RegistryEntry<Biome>> biomes) { }

    private final CubePosition position;
    private final ChunkSection section;
    private final int format;
    private final Map<Integer, NativeCubeBlockEntityData> blockEntities;

    /** Caller owns/synchronizes the source section while this defensive copy is taken. */
    public NativeCubeSnapshot(CubePosition position, ChunkSection section) {
        this(position, section, FORMAT, Map.of());
    }

    /** Explicit new record format; legacy palette-only construction and encoding remain unchanged. */
    public NativeCubeSnapshot(CubePosition position, ChunkSection section, Map<Integer, NativeCubeBlockEntityData> blockEntities) {
        this(position, section, BLOCK_ENTITY_FORMAT, blockEntities);
    }

    private NativeCubeSnapshot(CubePosition position, ChunkSection section, int format, Map<Integer, NativeCubeBlockEntityData> blockEntities) {
        this.position = Objects.requireNonNull(position, "Cube position");
        checkCoordinate(position.x());
        checkCoordinate(position.y());
        checkCoordinate(position.z());
        this.section = Objects.requireNonNull(section, "Native cube section").copy();
        this.section.calculateCounts();
        this.format = format;
        if (blockEntities.size() > CubePosition.VOLUME || format == FORMAT && !blockEntities.isEmpty()) {
            throw new IllegalArgumentException("Invalid block-entity component count/format");
        }
        long total = 0;
        var ordered = new TreeMap<Integer, NativeCubeBlockEntityData>();
        for (var entry : blockEntities.entrySet()) {
            var data = Objects.requireNonNull(entry.getValue());
            var pos = data.position();
            if (!data.cube().equals(position) || entry.getKey() != data.localIndex()) {
                throw new IllegalArgumentException("Block-entity component belongs to another position");
            }
            var state = this.section.getBlockState(Math.floorMod(pos.getX(), 16), Math.floorMod(pos.getY(), 16), Math.floorMod(pos.getZ(), 16));
            if (!data.supports(state)) { throw new IllegalArgumentException("Block-entity component conflicts with palette"); }
            total = Math.addExact(total, data.encodedBytes());
            if (total > NativeCubeBlockEntityData.MAXIMUM_CUBE_BYTES) { throw new IllegalArgumentException("Cube block entities exceed their byte budget"); }
            ordered.put(entry.getKey(), data);
        }
        if (format != FORMAT) {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        if (this.section.getBlockState(x, y, z).hasBlockEntity() != ordered.containsKey(CubePosition.localIndex(x, y, z))) {
                            throw new IllegalArgumentException("Every native block-entity state requires exactly one matching component");
                        }
                    }
                }
            }
        }
        this.blockEntities = java.util.Collections.unmodifiableMap(ordered);
    }

    static NativeCubeSnapshot clientProjection(NativeCubeSnapshot source, Map<Integer, NativeCubeBlockEntityData> publicData) {
        return new NativeCubeSnapshot(source.position, source.section, CLIENT_BLOCK_ENTITY_FORMAT, publicData);
    }
    public int format() { return format; }
    public Map<Integer, NativeCubeBlockEntityData> blockEntities() { return blockEntities; }
    public NativeCubeSnapshot withSection(ChunkSection replacement) {
        return new NativeCubeSnapshot(position, replacement, format, blockEntities);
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
    public long estimatedResidentBytes() {
        long bytes = Math.addExact(4096L, Math.multiplyExact(16L, section.getPacketSize()));
        for (var data : blockEntities.values()) { bytes = Math.addExact(bytes, data.estimatedResidentBytes() + 64); }
        return bytes;
    }

    public byte[] encode(PalettesFactory palettes) throws IOException {
        Objects.requireNonNull(palettes, "Native palettes");
        var saved = new Saved(format, position.x(), position.y(), position.z(),
            section.getBlockStateContainer(), section.getBiomeContainer());
        try {
            var encoded = codec(palettes).encodeStart(NbtOps.INSTANCE, saved).getOrThrow();
            if (!(encoded instanceof net.minecraft.nbt.NbtCompound compound)) { throw new IOException("Native cube must encode as a compound"); }
            if (format != FORMAT) {
                var entities = new NbtList();
                for (var data : blockEntities.values()) { entities.add(data.copyNbt()); }
                compound.put("block_entities", entities);
            }
            var bytes = new dev.neptune.storage.BoundedByteOutput(MAXIMUM_PAYLOAD_BYTES);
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
            var section = new ChunkSection(saved.blocks(), saved.biomes());
            if (saved.format() == FORMAT) {
                if (compound.contains("block_entities")) { throw new IOException("Legacy palette record cannot carry block-entity components"); }
                return new NativeCubeSnapshot(position, section);
            }
            if (!(compound.get("block_entities") instanceof NbtList entities) || entities.size() > CubePosition.VOLUME) {
                throw new IOException("Missing/invalid native block-entity components");
            }
            var components = new TreeMap<Integer, NativeCubeBlockEntityData>();
            long total = 0;
            for (var value : entities) {
                if (!(value instanceof NbtCompound nbt) || nbt.getInt("x").isEmpty() || nbt.getInt("y").isEmpty() || nbt.getInt("z").isEmpty()) {
                    throw new IOException("Malformed native block-entity position");
                }
                var pos = new net.minecraft.util.math.BlockPos(nbt.getInt("x").orElseThrow(), nbt.getInt("y").orElseThrow(), nbt.getInt("z").orElseThrow());
                if (!CubePosition.fromBlock(pos.getX(), pos.getY(), pos.getZ()).equals(position)) { throw new IOException("Block entity belongs to another cube"); }
                var state = section.getBlockState(Math.floorMod(pos.getX(), 16), Math.floorMod(pos.getY(), 16), Math.floorMod(pos.getZ(), 16));
                var data = NativeCubeBlockEntityData.fromNbt(pos, state, nbt);
                total += data.encodedBytes();
                if (total > NativeCubeBlockEntityData.MAXIMUM_CUBE_BYTES || components.putIfAbsent(data.localIndex(), data) != null) {
                    throw new IOException("Duplicate or oversized native block-entity components");
                }
            }
            return new NativeCubeSnapshot(position, section, saved.format(), components);
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid native cube palette or envelope", invalid);
        }
    }

    private static Codec<Saved> codec(PalettesFactory palettes) {
        return RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(FORMAT, CLIENT_BLOCK_ENTITY_FORMAT).fieldOf("format").forGetter(Saved::format),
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
