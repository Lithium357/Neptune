package dev.neptune.world;

import com.mojang.serialization.MapCodec;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GridRequest;
import dev.neptune.geology.GeologicalMaterial;
import dev.neptune.geology.GeologyReference;
import dev.neptune.geology.GeologyRequest;
import dev.neptune.glaciation.GlacialReference;
import dev.neptune.glaciation.GlacialRequest;
import dev.neptune.landscape.LandscapeBiome;
import dev.neptune.landscape.LandscapeDataset;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.structure.StructureSet;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.random.CheckedRandom;
import net.minecraft.util.math.random.ChunkRandom;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.HeightLimitView;
import net.minecraft.world.Heightmap;
import net.minecraft.world.SpawnHelper;
import net.minecraft.world.biome.GenerationSettings;
import net.minecraft.world.biome.source.BiomeAccess;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.StructureAccessor;
import net.minecraft.world.gen.chunk.Blender;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.chunk.VerticalBlockSample;
import net.minecraft.world.gen.chunk.placement.StructurePlacementCalculator;
import net.minecraft.world.gen.feature.Feature;
import net.minecraft.world.gen.noise.NoiseConfig;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

public final class NeptuneChunkGenerator extends ChunkGenerator {
    public static final int DATA_VERSION = 1;
    public static final MapCodec<NeptuneChunkGenerator> CODEC = BiomeSource.CODEC.fieldOf("biome_source")
        .xmap(NeptuneChunkGenerator::new, generator -> generator.biomeSource);
    private volatile CompletableFuture<NeptuneWorldRuntime> runtime;
    private final java.util.LinkedHashMap<Long, Column> columns = new java.util.LinkedHashMap<>(16384, 0.75f, true);
    private static final BlockState[] ROCKS = java.util.Arrays.stream(GeologicalMaterial.values())
        .map(material -> Registries.BLOCK.get(Identifier.of(material.blockId())).getDefaultState()).toArray(BlockState[]::new);

    public NeptuneChunkGenerator(BiomeSource source) {
        super(source, entry -> filterFeatures(entry.value().getGenerationSettings()));
        if (!(source instanceof NeptuneBiomeSource)) { throw new IllegalArgumentException("Neptune generator requires its geographic biome source"); }
    }

    private static GenerationSettings filterFeatures(GenerationSettings original) {
        var builder = new GenerationSettings.Builder();
        original.getCarversForStep().forEach(builder::carver);
        for (int step = 0; step < original.getFeatures().size(); step++) {
            for (var entry : original.getFeatures().get(step)) {
                boolean ore = entry.value().getDecoratedFeatures().anyMatch(feature -> feature.feature() == Feature.ORE || feature.feature() == Feature.SCATTERED_ORE);
                if (!ore) { builder.addFeature(step, entry); }
            }
        }
        return builder.build();
    }

    @Override protected MapCodec<? extends ChunkGenerator> getCodec() { return CODEC; }
    @Override public StructurePlacementCalculator createStructurePlacementCalculator(RegistryWrapper<StructureSet> structures, NoiseConfig noise, long seed) {
        runtime = NeptuneWorldRuntime.bind(seed);
        ((NeptuneBiomeSource) biomeSource).bind(runtime);
        return super.createStructurePlacementCalculator(structures, noise, seed);
    }
    public NeptuneWorldRuntime model() {
        if (runtime == null) { throw new IllegalStateException("Neptune generator has not received the world seed"); }
        return runtime.join();
    }
    @Override public int getWorldHeight() { return 4064; }
    @Override public int getMinimumY() { return -2032; }
    @Override public int getSeaLevel() { return 48; }
    @Override public int getSpawnHeight(HeightLimitView view) { return view.getBottomY() - 1; }

    public record Column(LandscapeDataset.Sample sample, int bed, int ice) {
        int top() { return Math.max(Math.max(bed, ice), Math.max(sample.waterLevel(), bed < 48 ? 48 : Integer.MIN_VALUE)); }
    }

    public Column column(int x, int z) {
        long key = (long) x << 32 ^ (z & 0xffffffffL);
        synchronized (columns) {
            var saved = columns.get(key); if (saved != null) { return saved; }
        }
        var model = model();
        try {
            var sample = model.sample(x, z);
            int[] background = new int[4];
            model.glaciers.background(x, z, sample.elevation(), sample.temperature(), background, 0);
            var grid = new GridRequest(x, z, 1, 1, 1);
            int[] ice = GlacialReference.calculate(new GlacialRequest(model.settings, grid, new int[]{sample.elevation()}, model.glaciers.curves(grid), background));
            var result = new Column(sample, ice[GlacialRequest.BED], ice[GlacialRequest.ICE_SURFACE]);
            synchronized (columns) {
                columns.put(key, result);
                if (columns.size() > 16384) { columns.remove(columns.keySet().iterator().next()); }
            }
            return result;
        } catch (IOException failure) { throw new IllegalStateException("Neptune surface sampling failed", failure); }
    }

    @Override public CompletableFuture<Chunk> populateNoise(Blender blender, NoiseConfig noise, StructureAccessor structures, Chunk chunk) {
        return runtime.thenApplyAsync(model -> {
            try { fill(model, chunk); return chunk; }
            catch (IOException failure) { throw new CompletionException("Neptune chunk computation failed at " + chunk.getPos(), failure); }
        }, model().workers);
    }

    private void fill(NeptuneWorldRuntime model, Chunk chunk) throws IOException {
        if (chunk.getBottomY() != model.settings.minY() || chunk.getHeight() != model.settings.height()) {
            throw new IllegalStateException("Neptune dimension profile and saved generation settings differ");
        }
        int x = chunk.getPos().getStartX(), z = chunk.getPos().getStartZ();
        var grid = new GridRequest(x, z, 1, 16, 16);
        int[] geography = model.backend.geography(model.plan, grid).values();
        int[] geographic = new int[GeoField.COUNT];
        int[] heights = new int[256], background = new int[256 * 4], columns = new int[256 * GeologyRequest.STRIDE];
        LandscapeDataset.Sample[] samples = new LandscapeDataset.Sample[256];
        for (int cell = 0; cell < 256; cell++) {
            System.arraycopy(geography, cell * GeoField.COUNT, geographic, 0, GeoField.COUNT);
            int cx = x + cell % 16, cz = z + cell / 16;
            var sample = model.regional.refine(cx, cz, model.landscape.sample(cx, cz, geographic));
            samples[cell] = sample; heights[cell] = sample.elevation();
            model.glaciers.background(cx, cz, heights[cell], sample.temperature(), background, cell * 4);
            int at = cell * GeologyRequest.STRIDE;
            columns[at + GeologyRequest.WATER] = sample.waterLevel();
            columns[at + GeologyRequest.RUNOFF] = sample.accumulation();
            columns[at + GeologyRequest.TEMPERATURE] = sample.temperature();
            columns[at + GeologyRequest.PRECIPITATION] = sample.precipitation();
            columns[at + GeologyRequest.PLATE] = geographic[GeoField.PLATE.ordinal()];
            columns[at + GeologyRequest.MOUNTAIN] = geographic[GeoField.MOUNTAIN_INFLUENCE.ordinal()];
            columns[at + GeologyRequest.VOLCANIC] = geographic[GeoField.VOLCANIC_INFLUENCE.ordinal()];
            columns[at + GeologyRequest.VOLCANIC_FEATURE] = geographic[GeoField.VOLCANIC_FEATURE.ordinal()];
            columns[at + GeologyRequest.BOUNDARY] = geographic[GeoField.BOUNDARY.ordinal()];
            columns[at + GeologyRequest.CONTINENTALNESS] = geographic[GeoField.CONTINENTALNESS.ordinal()];
            columns[at + GeologyRequest.OCEAN_REGION] = geographic[GeoField.OCEAN_REGION.ordinal()];
        }
        int[] glaciers = model.backend.glacial(new GlacialRequest(model.settings, grid, heights, model.glaciers.curves(grid), background)).values();
        Column[] terrain = new Column[256];
        for (int cell = 0; cell < 256; cell++) {
            columns[cell * GeologyRequest.STRIDE] = glaciers[cell * GlacialRequest.FIELDS + GlacialRequest.BED];
            terrain[cell] = new Column(samples[cell], columns[cell * GeologyRequest.STRIDE], glaciers[cell * GlacialRequest.FIELDS + GlacialRequest.ICE_SURFACE]);
        }
        synchronized (this.columns) {
            for (int cell = 0; cell < 256; cell++) {
                long key = (long) (x + cell % 16) << 32 ^ ((z + cell / 16) & 0xffffffffL);
                this.columns.put(key, terrain[cell]);
            }
            while (this.columns.size() > 16384) { this.columns.remove(this.columns.keySet().iterator().next()); }
        }
        int[] materials = model.backend.geology(new GeologyRequest(model.settings, grid, columns, getMinimumY(), getWorldHeight(), 1, false)).values();
        for (int sectionIndex = 0; sectionIndex < chunk.getSectionArray().length; sectionIndex++) {
            var section = chunk.getSection(sectionIndex);
            section.lock();
            try {
                for (int ly = 0; ly < 16; ly++) {
                    int y = getMinimumY() + sectionIndex * 16 + ly;
                    for (int cell = 0; cell < 256; cell++) {
                        BlockState state = state(model, terrain[cell], x + cell % 16, y, z + cell / 16,
                            ROCKS[materials[(y - getMinimumY()) * 256 + cell]]);
                        if (!state.isAir()) { section.setBlockState(cell % 16, ly, cell / 16, state, false); }
                    }
                }
            } finally { section.unlock(); }
        }
        Heightmap.populateHeightmaps(chunk, Set.of(Heightmap.Type.OCEAN_FLOOR_WG, Heightmap.Type.WORLD_SURFACE_WG));
    }

    private BlockState state(NeptuneWorldRuntime model, Column column, int x, int y, int z, BlockState rock) {
        if (!model.settings.contains(x, z) || y == getMinimumY()) { return Blocks.BEDROCK.getDefaultState(); }
        if (y <= column.bed()) {
            var sample = column.sample();
            boolean exposed = column.ice() != Integer.MIN_VALUE || column.bed() > getSeaLevel() + 900 || sample.roughness() > 300;
            if (!exposed && y >= column.bed() - 3) {
                if (sample.biome() == LandscapeBiome.DESERT || sample.biome() == LandscapeBiome.BEACH) { return Blocks.SAND.getDefaultState(); }
                if (column.bed() < getSeaLevel()) { return (column.bed() > getSeaLevel() - 80 ? Blocks.SAND : Blocks.GRAVEL).getDefaultState(); }
                return (y == column.bed() ? Blocks.GRASS_BLOCK : Blocks.DIRT).getDefaultState();
            }
            return rock;
        }
        if (column.ice() != Integer.MIN_VALUE && y <= column.ice()) { return (y < column.ice() - 4 ? Blocks.BLUE_ICE : Blocks.PACKED_ICE).getDefaultState(); }
        if (y <= Math.max(column.sample().waterLevel(), column.bed() < getSeaLevel() ? getSeaLevel() : Integer.MIN_VALUE)) { return Blocks.WATER.getDefaultState(); }
        if (y == column.top() + 1 && column.sample().temperature() < 0 && column.sample().waterLevel() == Integer.MIN_VALUE) {
            return (column.ice() != Integer.MIN_VALUE ? Blocks.SNOW_BLOCK : Blocks.SNOW).getDefaultState();
        }
        return Blocks.AIR.getDefaultState();
    }

    @Override public void buildSurface(ChunkRegion region, StructureAccessor structures, NoiseConfig noise, Chunk chunk) {
        // Geological and surface palettes are assembled together during populateNoise.
    }
    @Override public void carve(ChunkRegion region, long seed, NoiseConfig noise, BiomeAccess access, StructureAccessor structures, Chunk chunk) {
        UndergroundPlacement.generate(this, region, chunk);
    }
    @Override public void populateEntities(ChunkRegion region) {
        ChunkPos pos = region.getCenterPos();
        var random = new ChunkRandom(new CheckedRandom(region.getSeed()));
        random.setPopulationSeed(region.getSeed(), pos.getStartX(), pos.getStartZ());
        SpawnHelper.populateEntities(region, region.getBiome(pos.getStartPos().withY(getSeaLevel())), pos, random);
    }
    @Override public int getHeight(int x, int z, Heightmap.Type type, HeightLimitView world, NoiseConfig noise) {
        var column = column(x, z);
        int top = type == Heightmap.Type.OCEAN_FLOOR || type == Heightmap.Type.OCEAN_FLOOR_WG ? Math.max(column.bed(), column.ice()) : column.top();
        if (top == column.top() && column.sample().temperature() < 0 && column.sample().waterLevel() == Integer.MIN_VALUE) { top++; }
        return Math.min(world.getTopYInclusive() + 1, top + 1);
    }
    @Override public VerticalBlockSample getColumnSample(int x, int z, HeightLimitView world, NoiseConfig noise) {
        var model = model(); var column = column(x, z);
        int[] context = new int[GeoField.COUNT]; model.plan.sample(x, z, context, 0);
        var geology = GeologyReference.prepare(x, z, new int[]{column.bed(), column.sample().waterLevel(), column.sample().accumulation(), column.sample().temperature(),
            column.sample().precipitation(), context[2], context[5], context[6], context[9], context[3], context[10], context[8]}, 0, getSeaLevel(), model.settings.seed());
        var states = new BlockState[getWorldHeight()];
        for (int index = 0; index < states.length; index++) {
            int y = getMinimumY() + index;
            states[index] = state(model, column, x, y, z, ROCKS[geology.at(x, y, z, getSeaLevel(), model.settings.seed()).ordinal()]);
        }
        return new VerticalBlockSample(getMinimumY(), states);
    }
    @Override public void appendDebugHudText(List<String> text, NoiseConfig noise, BlockPos pos) {
        var column = column(pos.getX(), pos.getZ());
        text.add("Neptune geography: bed=" + column.bed() + " ice=" + column.ice() + " sea=48 biome=" + column.sample().biome());
    }
}
