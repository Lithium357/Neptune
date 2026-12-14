package dev.neptune.world.cubic;

import dev.neptune.cubic.CubeWorldDefinition;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.Objects;
import java.util.Optional;

/** Bounded saved-position classification without world access, NBT mutation or retained NBT references. */
public final class CubeSavedSpawnMetadata {
    private CubeSavedSpawnMetadata() { }

    public static Optional<Vec3d> position(NbtCompound tag, CubeWorldDefinition definition) {
        Objects.requireNonNull(tag, "Saved player metadata");
        Objects.requireNonNull(definition, "Selected cube definition");
        if (tag.getString("Dimension").filter("minecraft:overworld"::equals).isEmpty() || !tag.contains("Pos")) {
            return Optional.empty();
        }
        var positionList = tag.getList("Pos").orElseThrow(() -> new IllegalStateException("Malformed saved cubic position"));
        if (positionList.size() != 3) {
            throw new IllegalStateException("Saved cubic position must contain exactly three coordinates");
        }
        if (tag.contains("Rotation")) {
            var rotation = tag.getList("Rotation").orElseThrow(() -> new IllegalStateException("Malformed saved cubic rotation"));
            if (rotation.size() != 2 || !Float.isFinite(rotation.getFloat(0).orElse(Float.NaN))
                || !Float.isFinite(rotation.getFloat(1).orElse(Float.NaN))) {
                throw new IllegalStateException("Saved cubic rotation must contain two finite angles");
            }
        }
        var saved = ServerPlayerEntity.SavePos.CODEC.codec().parse(NbtOps.INSTANCE, tag).result()
            .orElseThrow(() -> new IllegalStateException("Malformed saved cubic positioning metadata"));
        var position = saved.position().orElseThrow(() -> new IllegalStateException("Saved cubic position is absent"));
        if (!Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)
            || !definition.containsBlock(MathHelper.floor(position.x), MathHelper.floor(position.y), MathHelper.floor(position.z))) {
            throw new IllegalStateException("Saved cubic position is outside its selected dataset");
        }
        if (tag.contains("RootVehicle") || tag.contains("sleeping_pos")
            || tag.contains("ender_pearls") && tag.getList("ender_pearls").filter(list -> list.isEmpty()).isEmpty()) {
            throw new IllegalStateException("Selected cubic saved vehicle, pearl or sleeping restoration requires unsupported dependencies");
        }
        return Optional.of(position);
    }
}
