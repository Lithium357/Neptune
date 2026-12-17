package dev.neptune.world.cubic;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.*;
import net.minecraft.registry.RegistryOps;
import net.minecraft.server.MinecraftServer;
import java.io.*;
import java.util.Base64;

final class CubeNativeItemCodec {
    private CubeNativeItemCodec() { }
    static String encode(MinecraftServer server, ItemStack item, int maximumBytes) throws IOException {
        return encode(server, item, maximumBytes, false);
    }
    static String encodeOptional(MinecraftServer server, ItemStack item, int maximumBytes) throws IOException { return encode(server, item, maximumBytes, true); }
    private static String encode(MinecraftServer server, ItemStack item, int maximumBytes, boolean optional) throws IOException {
        var root = new NbtCompound(); root.put("item", (optional ? ItemStack.OPTIONAL_CODEC : ItemStack.CODEC).encodeStart(RegistryOps.of(NbtOps.INSTANCE, server.getRegistryManager()), item).getOrThrow());
        var bytes = new dev.neptune.storage.BoundedByteOutput(maximumBytes);
        try (var output = new DataOutputStream(bytes)) { NbtIo.writeCompound(root, output); }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
    static ItemStack decode(MinecraftServer server, String encoded, int maximumBytes) throws IOException {
        return decode(server, encoded, maximumBytes, false);
    }
    static ItemStack decodeOptional(MinecraftServer server, String encoded, int maximumBytes) throws IOException { return decode(server, encoded, maximumBytes, true); }
    private static ItemStack decode(MinecraftServer server, String encoded, int maximumBytes, boolean optional) throws IOException {
        if (encoded.length() > (long) maximumBytes * 4 / 3 + 4) { throw new IOException("Oversized item transfer stack"); }
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length > maximumBytes) { throw new IOException("Oversized item transfer stack"); }
            try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
                var root = NbtIo.readCompound(input, NbtSizeTracker.of(16L * maximumBytes));
                if (input.read() != -1 || root.get("item") == null) { throw new IOException("Invalid transfer stack payload"); }
                var stack = (optional ? ItemStack.OPTIONAL_CODEC : ItemStack.CODEC).parse(RegistryOps.of(NbtOps.INSTANCE, server.getRegistryManager()), root.get("item")).getOrThrow();
                if (!optional && stack.isEmpty() || !stack.isEmpty() && stack.getCount() > stack.getMaxCount()) { throw new IOException("Invalid transfer item count"); }
                return stack;
            }
        } catch (RuntimeException failure) { throw new IOException("Invalid transfer item codec data", failure); }
    }
}
