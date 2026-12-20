package dev.neptune.world.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.storage.BoundedByteOutput;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.nbt.*;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.storage.NbtReadView;
import net.minecraft.storage.NbtWriteView;
import net.minecraft.util.ErrorReporter;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.io.*;
import java.util.Arrays;
import java.util.Objects;

/** Frozen native data; worker threads never receive a live block entity or a registry lookup. */
public final class NativeCubeBlockEntityData {
    public static final int MAXIMUM_ENTRY_BYTES = 512 * 1024;
    public static final int MAXIMUM_CUBE_BYTES = 1024 * 1024;
    private final BlockPos position;
    private final byte[] bytes;
    private final BlockEntityType<?> type;

    private NativeCubeBlockEntityData(BlockPos position, byte[] bytes, BlockEntityType<?> type) {
        this.position = position.toImmutable();
        this.bytes = bytes;
        this.type = type;
    }

    /** Capture on the native owner before handing the immutable value to repository IO. */
    public static NativeCubeBlockEntityData capture(BlockEntity entity, RegistryWrapper.WrapperLookup registries) throws IOException {
        var errors = new ErrorReporter.Impl();
        var output = NbtWriteView.create(errors, registries);
        entity.writeFullData(output);
        requireNoErrors(errors);
        return fromNbt(entity.getPos(), entity.getCachedState(), output.getNbt());
    }

    public static NativeCubeBlockEntityData fromNbt(BlockPos position, BlockState state, NbtCompound nbt) throws IOException {
        Objects.requireNonNull(position);
        Objects.requireNonNull(state);
        Objects.requireNonNull(nbt);
        var type = validate(position, state, nbt);
        var bytes = new BoundedByteOutput(MAXIMUM_ENTRY_BYTES);
        try (var output = new DataOutputStream(bytes)) { NbtIo.writeCompound(nbt, output); }
        return new NativeCubeBlockEntityData(position, bytes.toByteArray(), type);
    }

    private static BlockEntityType<?> validate(BlockPos position, BlockState state, NbtCompound nbt) throws IOException {
        if (!(nbt.get("x") instanceof NbtInt) || !(nbt.get("y") instanceof NbtInt) || !(nbt.get("z") instanceof NbtInt)
            || nbt.getInt("x", 0) != position.getX() || nbt.getInt("y", 0) != position.getY() || nbt.getInt("z", 0) != position.getZ()
            || !(nbt.get("id") instanceof NbtString)) {
            throw new IOException("Block-entity data must retain its exact signed XYZ and native type");
        }
        var id = Identifier.tryParse(nbt.getString("id", ""));
        var type = id == null ? null : Registries.BLOCK_ENTITY_TYPE.getOptionalValue(id).orElse(null);
        if (!state.hasBlockEntity() || type == null || !type.supports(state)) {
            throw new IOException("Block-entity type does not support its native palette state");
        }
        return type;
    }

    public BlockPos position() { return position; }
    public CubePosition cube() { return CubePosition.fromBlock(position.getX(), position.getY(), position.getZ()); }
    public int localIndex() { return CubePosition.localIndex(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16)); }
    public int encodedBytes() { return bytes.length; }
    public long estimatedResidentBytes() { return 256L + bytes.length; }
    public boolean supports(BlockState state) { return state.hasBlockEntity() && type.supports(state); }

    /** A fresh, bounded tree is returned; callers cannot mutate the retained representation. */
    public NbtCompound copyNbt() throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var nbt = NbtIo.readCompound(input, NbtSizeTracker.of(16L * MAXIMUM_ENTRY_BYTES));
            if (input.read() != -1) { throw new IOException("Trailing block-entity data"); }
            return nbt;
        } catch (RuntimeException invalid) { throw new IOException("Invalid block-entity data", invalid); }
    }

    /** Rehydration belongs to the native owner; the returned entity is deliberately unattached. */
    public BlockEntity instantiate(BlockState state, RegistryWrapper.WrapperLookup registries) throws IOException {
        var nbt = copyNbt();
        if (!supports(state)) { throw new IOException("Block-entity restoration conflicts with palette state"); }
        var entity = type.instantiate(position, state);
        if (entity == null || !entity.getPos().equals(position) || !entity.supports(state)) {
            throw new IOException("Native block-entity restoration failed");
        }
        var errors = new ErrorReporter.Impl();
        entity.read(NbtReadView.create(errors, registries, nbt));
        requireNoErrors(errors);
        return entity;
    }

    private static void requireNoErrors(ErrorReporter.Impl errors) throws IOException {
        boolean[] invalid = {false};
        errors.apply((path, error) -> { invalid[0] = true; });
        if (invalid[0]) { throw new IOException("Native block-entity codec reported invalid data"); }
    }

    @Override public boolean equals(Object other) {
        return other instanceof NativeCubeBlockEntityData data && position.equals(data.position) && Arrays.equals(bytes, data.bytes);
    }
    @Override public int hashCode() { return 31 * position.hashCode() + Arrays.hashCode(bytes); }
}
