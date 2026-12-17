package dev.neptune.world.cubic;

import dev.neptune.config.CubeItemSettings;
import dev.neptune.cubic.CubePosition;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.nbt.*;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.storage.NbtReadView;
import net.minecraft.storage.NbtWriteView;
import net.minecraft.util.ErrorReporter;

import java.io.*;
import java.util.*;

/** Native item codecs, with a separate independent-cube payload identity and bounded buffers. */
final class NativeCubeItems {
    private NativeCubeItems() { }
    static byte[] capture(CubePosition cube, Collection<ItemEntity> entities, CubeItemSettings limits) throws IOException {
        if (entities.size() > limits.entitiesPerCube()) { throw new IOException("Cube item count exceeds its saved limit"); }
        var root = new NbtCompound(); root.putInt("format", 2); var values = new NbtList();
        var ids = new HashSet<UUID>();
        for (var entity : entities.stream().sorted(Comparator.comparing(ItemEntity::getUuid)).toList()) {
            if (entity.isRemoved() || !CubePosition.fromBlock(entity.getBlockX(), entity.getBlockY(), entity.getBlockZ()).equals(cube)
                || entity.getStack().isEmpty() || !ids.add(entity.getUuid())) { throw new IOException("Invalid native cube item ownership"); }
            var view = NbtWriteView.create(ErrorReporter.EMPTY, entity.getRegistryManager()); entity.writeData(view);
            validateRecord(view.getNbt(), entity.getRegistryManager(), limits.itemBytes());
            values.add(view.getNbt());
        }
        root.put("items", values); var bytes = new dev.neptune.storage.BoundedByteOutput(limits.payloadBytes());
        try (var output = new DataOutputStream(bytes)) { NbtIo.writeCompound(root, output); }
        return bytes.toByteArray();
    }
    static List<ItemEntity> restore(ServerWorld world, CubePosition cube, byte[] bytes, CubeItemSettings limits) throws IOException {
        if (bytes.length > limits.payloadBytes()) { throw new IOException("Oversized cube item payload"); }
        var result = new ArrayList<ItemEntity>(); var ids = new HashSet<UUID>();
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var root = NbtIo.readCompound(input, NbtSizeTracker.of(16L * limits.payloadBytes()));
            if (input.read() != -1 || root.getInt("format", -1) != 2) { throw new IOException("Invalid cube item payload version/trailing bytes"); }
            receipt(root);
            var list = root.getList("items").orElseThrow(() -> new IOException("Missing cube item list"));
            if (list.size() > limits.entitiesPerCube()) { throw new IOException("Oversized cube item population"); }
            for (int index = 0; index < list.size(); index++) {
                var saved = list.getCompound(index).orElseThrow(() -> new IOException("Non-compound cube item"));
                validateRecord(saved, world.getRegistryManager(), limits.itemBytes());
                var entity = new ItemEntity(EntityType.ITEM, world);
                entity.readData(NbtReadView.create(ErrorReporter.EMPTY, world.getRegistryManager(), saved));
                if (entity.getStack().isEmpty() || !Double.isFinite(entity.getX()) || !Double.isFinite(entity.getY()) || !Double.isFinite(entity.getZ())
                    || !CubePosition.fromBlock(entity.getBlockX(), entity.getBlockY(), entity.getBlockZ()).equals(cube) || !ids.add(entity.getUuid())) {
                    throw new IOException("Invalid native item position/identity/stack");
                }
                result.add(entity);
            }
            return List.copyOf(result);
        } catch (RuntimeException failure) { throw new IOException("Invalid native item component data", failure); }
    }
    private static NbtCompound root(byte[] bytes, CubeItemSettings limits) throws IOException {
        if (bytes.length > limits.payloadBytes()) { throw new IOException("Oversized item component"); }
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var root = NbtIo.readCompound(input, NbtSizeTracker.of(16L * limits.payloadBytes()));
            if (input.read() != -1 || root.getInt("format", -1) != 2) { throw new IOException("Invalid item component version/trailing bytes"); }
            return root;
        }
    }
    private static Optional<UUID> receipt(NbtCompound root) throws IOException {
        var value = root.get("applied_transfer");
        if (value == null) { return Optional.empty(); }
        if (!(value instanceof NbtString)) { throw new IOException("Invalid item transfer receipt type"); }
        try { return Optional.of(UUID.fromString(root.getString("applied_transfer", ""))); }
        catch (IllegalArgumentException failure) { throw new IOException("Invalid item transfer receipt", failure); }
    }
    static Optional<UUID> receipt(byte[] bytes, CubeItemSettings limits) throws IOException { return receipt(root(bytes, limits)); }
    static byte[] withReceipt(byte[] bytes, UUID id, CubeItemSettings limits) throws IOException {
        var root = root(bytes, limits); root.putString("applied_transfer", id.toString());
        var output = new dev.neptune.storage.BoundedByteOutput(limits.payloadBytes());
        try (var data = new DataOutputStream(output)) { NbtIo.writeCompound(root, data); }
        return output.toByteArray();
    }
    private static void validateRecord(NbtCompound saved, net.minecraft.registry.RegistryWrapper.WrapperLookup registries, int maximumBytes) throws IOException {
        if (saved.get("UUID") == null || saved.get("Pos") == null || saved.get("Motion") == null || saved.get("Item") == null
            || !(saved.get("Age") instanceof NbtShort) || !(saved.get("PickupDelay") instanceof NbtShort) || !(saved.get("Health") instanceof NbtShort)) {
            throw new IOException("Missing/invalid required native item fields");
        }
        try {
            net.minecraft.util.Uuids.INT_STREAM_CODEC.parse(NbtOps.INSTANCE, saved.get("UUID")).getOrThrow();
            var position = net.minecraft.util.math.Vec3d.CODEC.parse(NbtOps.INSTANCE, saved.get("Pos")).getOrThrow();
            var motion = net.minecraft.util.math.Vec3d.CODEC.parse(NbtOps.INSTANCE, saved.get("Motion")).getOrThrow();
            if (!Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)
                || !Double.isFinite(motion.x) || !Double.isFinite(motion.y) || !Double.isFinite(motion.z)) { throw new IOException("Nonfinite native item data"); }
            var stack = net.minecraft.item.ItemStack.CODEC.parse(net.minecraft.registry.RegistryOps.of(NbtOps.INSTANCE, registries), saved.get("Item")).getOrThrow();
            if (stack.isEmpty() || stack.getCount() > stack.getMaxCount()) { throw new IOException("Invalid native item stack"); }
        } catch (RuntimeException failure) { throw new IOException("Invalid required native item codec data", failure); }
        try (var output = new DataOutputStream(new dev.neptune.storage.BoundedByteOutput(maximumBytes))) { NbtIo.writeCompound(saved, output); }
    }
}
