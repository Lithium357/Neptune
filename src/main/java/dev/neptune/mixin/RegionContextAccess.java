package dev.neptune.mixin;

import net.minecraft.util.collection.BoundedRegionArray;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.chunk.AbstractChunkHolder;
import net.minecraft.world.chunk.ChunkGenerationStep;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChunkRegion.class)
public interface RegionContextAccess {
    @Accessor("chunks") BoundedRegionArray<AbstractChunkHolder> neptune$getChunks();
    @Accessor("generationStep") ChunkGenerationStep neptune$getGenerationStep();
}
