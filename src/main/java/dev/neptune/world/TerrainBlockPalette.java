package dev.neptune.world;

import dev.neptune.blocks.NeptuneBlocks;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geology.GeologicalMaterial;
import dev.neptune.glaciation.SurfaceColumn;
import dev.neptune.glaciation.SurfaceRequest;
import dev.neptune.landscape.LandscapeBiome;
import dev.neptune.landscape.LandscapeDataset;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

/** The same native surface/material assembly rules serve column and independent cube generation. */
public final class TerrainBlockPalette {
    public static final int VERSION = 1;
    private static final BlockState[] ROCKS = java.util.Arrays.stream(GeologicalMaterial.values()).map(material -> {
        var id = Identifier.of(material.blockId());
        if (!Registries.BLOCK.containsId(id)) { throw new IllegalStateException("Missing geographic material " + id); }
        return Registries.BLOCK.get(id).getDefaultState();
    }).toArray(BlockState[]::new);
    private TerrainBlockPalette() { }
    public static BlockState rock(int material) { return ROCKS[material]; }
    public static BlockState state(GenerationSettings settings, LandscapeDataset.Sample sample, int bed, int ice,
        SurfaceColumn surface, int x, int y, int z, BlockState rock) {
        if (!settings.contains(x, z)) { return (settings.cubic() ? Blocks.VOID_AIR : Blocks.BEDROCK).getDefaultState(); }
        if (y == settings.minY()) { return Blocks.BEDROCK.getDefaultState(); }
        int sea = settings.seaLevel();
        int water = Math.max(sample.potentialWaterLevel(), bed < sea ? sea : Integer.MIN_VALUE);
        if (y <= bed) {
            boolean exposed = ice != Integer.MIN_VALUE || bed > sea + 900 || sample.roughness() > 300;
            if (settings.cubic() && bed < sea - 1000 && sample.roughness() < 300 && y >= bed - 2
                && !rock.isOf(Blocks.BASALT) && !rock.isOf(ROCKS[GeologicalMaterial.SCORIA.ordinal()].getBlock())) { return Blocks.MUD.getDefaultState(); }
            if (!exposed && y >= bed - 3) {
                if (sample.biome() == LandscapeBiome.DESERT || sample.biome() == LandscapeBiome.BEACH) { return Blocks.SAND.getDefaultState(); }
                if (bed < sea) { return (bed > sea - 80 ? Blocks.SAND : Blocks.GRAVEL).getDefaultState(); }
                return (y == bed ? Blocks.GRASS_BLOCK : Blocks.DIRT).getDefaultState();
            }
            return rock;
        }
        if (ice == Integer.MIN_VALUE && y <= surface.surface()) { return Blocks.GRAVEL.getDefaultState(); }
        if (surface.fractured() && y > surface.crevasseFloor() && y <= ice) {
            if (surface.bridge() && y == ice) { return Blocks.POWDER_SNOW.getDefaultState(); }
            return (y <= water ? Blocks.WATER : Blocks.CAVE_AIR).getDefaultState();
        }
        if (ice != Integer.MIN_VALUE && y <= ice) { return (y < ice - 4 ? Blocks.BLUE_ICE : Blocks.PACKED_ICE).getDefaultState(); }
        if (y <= water) { return Blocks.WATER.getDefaultState(); }
        if (!surface.fractured() && y > surface.surface() && y <= surface.highestSolid()) {
            if (surface.snowKind() == SurfaceRequest.DEEP_SNOW) { return NeptuneBlocks.DEEP_SNOW.getDefaultState(); }
            if (surface.snowKind() == SurfaceRequest.POWDER_SNOW) { return Blocks.POWDER_SNOW.getDefaultState(); }
            if (surface.snowKind() == SurfaceRequest.REGULAR_SNOW) {
                return ice != Integer.MIN_VALUE ? Blocks.SNOW_BLOCK.getDefaultState()
                    : Blocks.SNOW.getDefaultState().with(net.minecraft.block.SnowBlock.LAYERS, surface.snowDepth());
            }
        }
        return Blocks.AIR.getDefaultState();
    }
}
