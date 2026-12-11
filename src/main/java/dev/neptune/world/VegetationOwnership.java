package dev.neptune.world;

import com.mojang.serialization.Codec;
import dev.neptune.vegetation.WriteOwnership;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.util.Identifier;

public final class VegetationOwnership {
    public static final AttachmentType<NativeVegetationCandidates> CANDIDATES = AttachmentRegistry.createPersistent(
        Identifier.of("neptune", "vegetation_candidates"), NativeVegetationCandidates.CODEC);
    public static final AttachmentType<WriteOwnership> TYPE = AttachmentRegistry.createPersistent(Identifier.of("neptune", "vegetation_ownership"),
        Codec.INT_STREAM.xmap(stream -> WriteOwnership.unpack(stream.toArray()), value -> java.util.Arrays.stream(value.packed())));
    private VegetationOwnership() { }
    public static void initialize() { java.util.Objects.requireNonNull(TYPE, "Vegetation ownership attachment registration"); }
}
