package dev.neptune.mixin;

import net.minecraft.structure.ShiftableStructurePiece;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ShiftableStructurePiece.class)
public interface ShiftablePieceHeightAccess {
    @Accessor("hPos") void neptune$setGroundHeight(int height);
}
