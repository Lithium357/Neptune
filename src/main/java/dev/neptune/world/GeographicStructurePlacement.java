package dev.neptune.world;

import dev.neptune.geography.FixedMath;
import dev.neptune.mixin.ShiftablePieceHeightAccess;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.structure.DesertTempleGenerator;
import net.minecraft.structure.ShiftableStructurePiece;
import net.minecraft.structure.StructurePiecesList;
import net.minecraft.structure.StructureStart;
import net.minecraft.util.math.BlockBox;
import net.minecraft.world.HeightLimitView;
import net.minecraft.world.Heightmap;
import net.minecraft.world.gen.structure.Structure;
import net.minecraft.world.gen.noise.NoiseConfig;

import java.util.Set;

/** Places native layouts against immutable geography before references and feature placement. */
public final class GeographicStructurePlacement {
    private static final Set<String> UNDERGROUND = Set.of("minecraft:trial_chambers", "minecraft:ancient_city",
        "minecraft:mineshaft", "minecraft:mineshaft_mesa", "minecraft:stronghold");
    private GeographicStructurePlacement() { }

    public static StructureStart align(NeptuneChunkGenerator generator, RegistryEntry<Structure> entry,
                                       StructureStart start, HeightLimitView height, NoiseConfig noise, long seed) {
        if (!start.hasChildren()) { return start; }
        String id = entry.getKey().map(key -> key.getValue().toString()).orElse("");
        if (UNDERGROUND.contains(id)) {
            var bounds = start.getBoundingBox();
            if (area(bounds) > 1048576L) { return StructureStart.DEFAULT; }
            int roof = minimumBed(generator, bounds) - 24;
            int shift = roof - bounds.getMaxY();
            if ((long) bounds.getMinY() + shift < height.getBottomY() + 16L) { return StructureStart.DEFAULT; }
            for (var piece : start.getChildren()) { piece.translate(0, shift, 0); }
            return rebuilt(start);
        }
        boolean moved = false;
        for (var piece : start.getChildren()) {
            if (!(piece instanceof ShiftableStructurePiece)) { continue; }
            var bounds = piece.getBoundingBox();
            long total = 0;
            int minimum = Integer.MAX_VALUE;
            for (int z = bounds.getMinZ(); z <= bounds.getMaxZ(); z++) {
                for (int x = bounds.getMinX(); x <= bounds.getMaxX(); x++) {
                    int ground = generator.getHeight(x, z, Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, height, noise);
                    total += ground;
                    minimum = Math.min(minimum, ground);
                }
            }
            int ground = piece instanceof DesertTempleGenerator ? minimum : (int) (total / area(bounds));
            int burial = piece instanceof DesertTempleGenerator
                ? Math.floorMod(FixedMath.hash(start.getPos().x, start.getPos().z, 983, seed), 3) : 0;
            piece.translate(0, ground - burial - bounds.getMinY(), 0);
            ((ShiftablePieceHeightAccess) piece).neptune$setGroundHeight(ground);
            moved = true;
        }
        return moved ? rebuilt(start) : start;
    }

    static int minimumBed(NeptuneChunkGenerator generator, BlockBox bounds) {
        int minimum = Integer.MAX_VALUE;
        for (int z = bounds.getMinZ(); z <= bounds.getMaxZ(); z++) {
            for (int x = bounds.getMinX(); x <= bounds.getMaxX(); x++) {
                minimum = Math.min(minimum, generator.column(x, z).bed());
            }
        }
        return minimum;
    }

    private static long area(BlockBox bounds) {
        return ((long) bounds.getMaxX() - bounds.getMinX() + 1) * ((long) bounds.getMaxZ() - bounds.getMinZ() + 1);
    }

    private static StructureStart rebuilt(StructureStart start) {
        return new StructureStart(start.getStructure(), start.getPos(), start.getReferences(), new StructurePiecesList(start.getChildren()));
    }
}
