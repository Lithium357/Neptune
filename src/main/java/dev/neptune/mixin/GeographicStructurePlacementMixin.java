package dev.neptune.mixin;

import dev.neptune.world.GeographicStructurePlacement;
import dev.neptune.world.NeptuneChunkGenerator;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.structure.StructureStart;
import net.minecraft.structure.StructureTemplateManager;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.HeightLimitView;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.gen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

@Mixin(Structure.class)
public abstract class GeographicStructurePlacementMixin {
    @Inject(method = "createStructureStart", at = @At("RETURN"), cancellable = true)
    private void neptune$align(RegistryEntry<Structure> entry, RegistryKey<World> dimension, DynamicRegistryManager registries,
                               ChunkGenerator generator, BiomeSource biomes, NoiseConfig noise, StructureTemplateManager templates,
                               long seed, ChunkPos origin, int references, HeightLimitView height,
                               Predicate<RegistryEntry<Biome>> allowedBiomes, CallbackInfoReturnable<StructureStart> callback) {
        if (generator instanceof NeptuneChunkGenerator neptune && dimension.equals(World.OVERWORLD)) {
            callback.setReturnValue(GeographicStructurePlacement.align(neptune, entry, callback.getReturnValue(), height, noise, seed));
        }
    }
}
