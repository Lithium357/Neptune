package dev.neptune.world;

import com.mojang.serialization.MapCodec;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GridRequest;
import dev.neptune.geology.GeologicalMaterial;
import dev.neptune.geology.GeologyReference;
import dev.neptune.geology.GeologyRequest;
import dev.neptune.glaciation.SurfaceColumn;
import dev.neptune.landscape.LandscapeBiome;
import dev.neptune.landscape.LandscapeDataset;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.structure.StructureSet;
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
    public static final int DATA_VERSION = 9;
    public static final MapCodec<NeptuneChunkGenerator> CODEC = BiomeSource.CODEC.fieldOf("biome_source")
        .xmap(NeptuneChunkGenerator::new, generator -> generator.biomeSource);
    private volatile CompletableFuture<NeptuneWorldRuntime> runtime;
    private final UndergroundReferenceCache undergroundReference = new UndergroundReferenceCache();
    public record ReferenceMetrics(long hits, long misses, long evictions, int entries, long estimatedBytes, long peakEstimatedBytes) { }
    public ReferenceMetrics undergroundReferenceMetrics() { return undergroundReference.metrics(); }
    private volatile java.util.List<net.minecraft.world.gen.feature.util.PlacedFeatureIndexer.IndexedFeatures> vegetationIndices;
    private record StructureOrigin(net.minecraft.world.gen.structure.Structure structure, long position) { }
    private final java.util.LinkedHashMap<StructureOrigin, net.minecraft.util.math.BlockBox> structureBounds = new java.util.LinkedHashMap<>(128, 0.75f, true);
    private final java.util.concurrent.atomic.LongAdder reconstructedStructureBounds = new java.util.concurrent.atomic.LongAdder();

    public long reconstructedStructureBounds() { return reconstructedStructureBounds.sum(); }

    public synchronized net.minecraft.util.math.BlockBox structureBounds(net.minecraft.server.world.ServerWorld world, net.minecraft.world.gen.structure.Structure structure, ChunkPos origin) {
        var key = new StructureOrigin(structure, origin.toLong());
        var existing = structureBounds.get(key);
        if (existing != null) { return existing; }
        var registry = world.getRegistryManager().getOrThrow(net.minecraft.registry.RegistryKeys.STRUCTURE);
        var start = structure.createStructureStart(registry.getEntry(structure), world.getRegistryKey(), world.getRegistryManager(),
            this, getBiomeSource(), world.getChunkManager().getNoiseConfig(), world.getStructureTemplateManager(), world.getSeed(),
            origin, 0, world, structure.getValidBiomes()::contains);
        if (!start.hasChildren()) { throw new IllegalStateException("Unable to reconstruct referenced structure bounds at " + origin); }
        var bounds = structureProtectionBounds(start, world);
        structureBounds.put(key, bounds);
        if (structureBounds.size() > 128) { structureBounds.remove(structureBounds.keySet().iterator().next()); }
        reconstructedStructureBounds.increment();
        return bounds;
    }

    public static net.minecraft.util.math.BlockBox structureProtectionBounds(net.minecraft.structure.StructureStart start, HeightLimitView height) {
        var bounds = start.getBoundingBox();
        boolean shiftsDuringPlacement = start.getChildren().stream().anyMatch(piece ->
            piece instanceof net.minecraft.structure.ShipwreckGenerator.Piece
                || piece instanceof net.minecraft.structure.OceanRuinGenerator.Piece
                || piece instanceof net.minecraft.structure.BuriedTreasureGenerator.Piece
                || piece instanceof net.minecraft.structure.IglooGenerator.Piece);
        if (shiftsDuringPlacement) {
            var world = (net.minecraft.server.world.ServerWorld) height;
            var generator = (NeptuneChunkGenerator) world.getChunkManager().getChunkGenerator();
            int minimum = Integer.MAX_VALUE, maximum = Integer.MIN_VALUE;
            for (int z = bounds.getMinZ(); z <= bounds.getMaxZ(); z++) {
                for (int x = bounds.getMinX(); x <= bounds.getMaxX(); x++) {
                    int ground = generator.column(x, z).ground();
                    minimum = Math.min(minimum, ground); maximum = Math.max(maximum, ground);
                }
            }
            boolean igloo = start.getChildren().stream().anyMatch(piece -> piece instanceof net.minecraft.structure.IglooGenerator.Piece);
            return new net.minecraft.util.math.BlockBox(bounds.getMinX(), Math.max(height.getBottomY(), minimum - (igloo ? 128 : 32)), bounds.getMinZ(),
                bounds.getMaxX(), Math.min(height.getTopYInclusive(), maximum + 48), bounds.getMaxZ());
        }
        return new net.minecraft.util.math.BlockBox(bounds.getMinX(), bounds.getMinY(), bounds.getMinZ(),
            bounds.getMaxX(), bounds.getMaxY(), bounds.getMaxZ());
    }
    private final java.util.concurrent.atomic.LongAdder assembledChunks = new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder geologyVoxels = new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder visitedVoxels = new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.AtomicLong peakGeologyBatchDeviceBytes = new java.util.concurrent.atomic.AtomicLong();

    public record AssemblyMetrics(long chunks, long geologyVoxels, long visitedVoxels, long fullHeightReferenceVoxels,
                                  long peakGeologyBatchDeviceBytes) { }
    public AssemblyMetrics assemblyMetrics() {
        long chunks = assembledChunks.sum();
        return new AssemblyMetrics(chunks, geologyVoxels.sum(), visitedVoxels.sum(), chunks * 256 * getWorldHeight(), peakGeologyBatchDeviceBytes.get());
    }
    private static final BlockState[] ROCKS = java.util.Arrays.stream(GeologicalMaterial.values())
        .map(material -> TerrainBlockPalette.rock(material.ordinal())).toArray(BlockState[]::new);

    public NeptuneChunkGenerator(BiomeSource source) {
        super(source, entry -> filterFeatures(entry.value().getGenerationSettings()));
        if (!(source instanceof NeptuneBiomeSource)) { throw new IllegalArgumentException("Neptune generator requires its geographic biome source"); }
    }

    private static GenerationSettings filterFeatures(GenerationSettings original) {
        var builder = new GenerationSettings.Builder();
        original.getCarversForStep().forEach(builder::carver);
        for (int step = 0; step < original.getFeatures().size(); step++) {
            for (var entry : original.getFeatures().get(step)) {
                boolean replaced = entry.value().getDecoratedFeatures().anyMatch(feature -> feature.feature() == Feature.ORE
                    || feature.feature() == Feature.SCATTERED_ORE || feature.feature() == Feature.FREEZE_TOP_LAYER);
                if (!replaced) { builder.addFeature(step, entry); }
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

    public record Column(LandscapeDataset.Sample sample, int bed, int ice, int speed, int flowX, int flowZ, int arc,
                         int outlet, int source, boolean glacialContext) {
        int ground() { return Math.max(bed, ice); }
        int top() { return Math.max(Math.max(bed, ice), Math.max(sample.waterLevel(), bed < 48 ? 48 : Integer.MIN_VALUE)); }
        static Column from(dev.neptune.geography.GeographicTerrain.Column column) {
            return new Column(column.sample(), column.bed(), column.ice(), column.speed(), column.flowX(), column.flowZ(), column.arc(),
                column.outlet(), column.source(), column.glacialContext());
        }
    }

    public Column column(int x, int z) {
        try { return Column.from(model().terrain.column(x, z)); }
        catch (IOException failure) { throw new IllegalStateException("Neptune surface sampling failed", failure); }
    }

    public SurfaceColumn surface(int x, int z) {
        try { return model().terrain.surface(x, z); }
        catch (IOException failure) { throw new IllegalStateException("Neptune snow sampling failed", failure); }
    }
    private int water(Column column) { return Math.max(column.sample().potentialWaterLevel(), column.bed() < getSeaLevel() ? getSeaLevel() : Integer.MIN_VALUE); }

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
        var sampled = model.terrain.region(grid);
        int[] columns = sampled.geologyColumns();
        Column[] terrain = new Column[256];
        for (int cell = 0; cell < 256; cell++) { terrain[cell] = Column.from(sampled.column(cell)); }
        SurfaceColumn[] surface = new SurfaceColumn[256];
        for (int cell = 0; cell < 256; cell++) { surface[cell] = surface(x + cell % 16, z + cell / 16); }
        int highestBed = getMinimumY(), highestVisible = getMinimumY();
        for (int cell = 0; cell < 256; cell++) {
            highestBed = Math.max(highestBed, terrain[cell].bed());
            int top = Math.max(surface[cell].highestSolid(), water(terrain[cell]));
            if (!model.settings.contains(x + cell % 16, z + cell / 16)) { top = model.settings.maximumY(); }
            highestVisible = Math.max(highestVisible, Math.min(model.settings.maximumY(), top));
        }
        int geologicalLayers = highestBed - getMinimumY() + 1;
        var geology = model.backend.geology(new GeologyRequest(model.settings, grid, columns, getMinimumY(), geologicalLayers, 1, false));
        int[] materials = geology.values();
        int sectionCount = (highestVisible - getMinimumY()) / 16 + 1;
        for (int sectionIndex = 0; sectionIndex < sectionCount; sectionIndex++) {
            var section = chunk.getSection(sectionIndex);
            section.lock();
            try {
                for (int ly = 0; ly < 16; ly++) {
                    int y = getMinimumY() + sectionIndex * 16 + ly;
                    for (int cell = 0; cell < 256; cell++) {
                        BlockState state = state(model, terrain[cell], surface[cell], x + cell % 16, y, z + cell / 16,
                            y <= highestBed ? ROCKS[materials[(y - getMinimumY()) * 256 + cell]] : Blocks.STONE.getDefaultState());
                        if (!state.isAir()) { section.setBlockState(cell % 16, ly, cell / 16, state, false); }
                    }
                }
            } finally { section.unlock(); }
        }
        Heightmap.populateHeightmaps(chunk, Set.of(Heightmap.Type.OCEAN_FLOOR_WG, Heightmap.Type.WORLD_SURFACE_WG));
        geologyVoxels.add(materials.length);
        visitedVoxels.add(sectionCount * 4096L);
        peakGeologyBatchDeviceBytes.accumulateAndGet(geology.deviceBytes(), Math::max);
        assembledChunks.increment();
    }

    private BlockState state(NeptuneWorldRuntime model, Column column, SurfaceColumn surface, int x, int y, int z, BlockState rock) {
        return TerrainBlockPalette.state(model.settings, column.sample(), column.bed(), column.ice(), surface, x, y, z, rock);
    }
    private synchronized java.util.List<net.minecraft.world.gen.feature.util.PlacedFeatureIndexer.IndexedFeatures> vegetationIndices() {
        if (vegetationIndices == null) {
            vegetationIndices = net.minecraft.world.gen.feature.util.PlacedFeatureIndexer.collectIndexedFeatures(
                List.copyOf(biomeSource.getBiomes()), entry -> getGenerationSettings(entry).getFeatures(), true);
        }
        return vegetationIndices;
    }
    public boolean isPlannedVegetation(net.minecraft.world.gen.feature.PlacedFeature feature) {
        var stages = vegetationIndices();
        int stage = net.minecraft.world.gen.GenerationStep.Feature.VEGETAL_DECORATION.ordinal();
        return stage < stages.size() && stages.get(stage).features().contains(feature);
    }
    @Override public void generateFeatures(net.minecraft.world.StructureWorldAccess world, Chunk chunk, StructureAccessor structures) {
        super.generateFeatures(world, chunk, structures);
        if (!(world instanceof ChunkRegion region)) { throw new IllegalArgumentException("Neptune vegetation requires a generation region"); }
        var stages = vegetationIndices();
        int stage = net.minecraft.world.gen.GenerationStep.Feature.VEGETAL_DECORATION.ordinal();
        if (stage >= stages.size()) { return; }
        var indexed = stages.get(stage);
        var biomes = new java.util.HashSet<net.minecraft.registry.entry.RegistryEntry<net.minecraft.world.biome.Biome>>();
        var owner = chunk.getPos();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (var section : region.getChunk(owner.x + dx, owner.z + dz).getSectionArray()) {
                    section.getBiomeContainer().forEachValue(biomes::add);
                }
            }
        }
        biomes.retainAll(biomeSource.getBiomes());
        var selected = new java.util.TreeSet<Integer>();
        for (var biome : biomes) {
            var features = getGenerationSettings(biome).getFeatures();
            if (stage < features.size()) {
                features.get(stage).forEach(entry -> selected.add(indexed.indexMapping().applyAsInt(entry.value())));
            }
        }
        var plan = new VegetationPlanWorld(region, this, chunk);
        var random = new ChunkRandom(new net.minecraft.util.math.random.Xoroshiro128PlusPlusRandom(world.getSeed()));
        var origin = owner.getStartPos().withY(getMinimumY());
        long seed = random.setPopulationSeed(world.getSeed(), origin.getX(), origin.getZ());
        for (int index : selected) {
            random.setDecoratorSeed(seed, index, stage);
            plan.beginFeature(indexed.features().get(index));
            indexed.features().get(index).generate(plan, this, random, origin);
        }
        plan.commit();
    }

    BlockState referenceBlockState(int x, int y, int z) {
        var terrain = referenceTerrainState(x, y, z);
        if (y <= column(x, z).bed() - 4 && y >= getMinimumY()) {
            return undergroundReference.sample(this, x, y, z, terrain);
        }
        return terrain;
    }
    java.util.function.IntFunction<BlockState> referenceTerrainColumn(int x, int z) {
        var model = model(); var column = column(x, z); var surface = surface(x, z);
        var geology = geologyAt(model, column, x, z);
        return y -> state(model, column, surface, x, y, z, ROCKS[geology.at(x, y, z, getSeaLevel(), model.settings.seed()).ordinal()]);
    }
    private BlockState referenceTerrainState(int x, int y, int z) {
        if (y < getMinimumY() || y >= getMinimumY() + getWorldHeight()) { return Blocks.VOID_AIR.getDefaultState(); }
        var model = model(); var column = column(x, z); var surface = surface(x, z);
        BlockState rock = Blocks.STONE.getDefaultState();
        if (y <= column.bed() && (y < column.bed() - 3 || column.ice() != Integer.MIN_VALUE
            || column.bed() > getSeaLevel() + 900 || column.sample().roughness() > 300)) {
            var geology = geologyAt(model, column, x, z);
            rock = ROCKS[geology.at(x, y, z, getSeaLevel(), model.settings.seed()).ordinal()];
        }
        return state(model, column, surface, x, y, z, rock);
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
        if (!model().settings.contains(x, z)) { return getMinimumY() + getWorldHeight(); }
        var column = column(x, z);
        var surface = surface(x, z);
        int top = type == Heightmap.Type.OCEAN_FLOOR || type == Heightmap.Type.OCEAN_FLOOR_WG
            ? surface.highestSolid() : Math.max(surface.highestSolid(), water(column));
        while (top >= getMinimumY() && !type.getBlockPredicate().test(state(model(), column, surface, x, top, z, Blocks.STONE.getDefaultState()))) { top--; }
        return Math.min(world.getTopYInclusive() + 1, top + 1);
    }
    private GeologyReference.Column geologyAt(NeptuneWorldRuntime model, Column column, int x, int z) {
        int[] context = new int[GeoField.COUNT]; model.plan.sample(x, z, context, 0);
        return GeologyReference.prepare(x, z, new int[]{column.bed(), column.sample().waterLevel(), column.sample().accumulation(), column.sample().temperature(),
            column.sample().precipitation(), context[2], context[5], context[6], context[9], context[3], context[10], context[8]}, 0, getSeaLevel(), model.settings.seed());
    }
    @Override public VerticalBlockSample getColumnSample(int x, int z, HeightLimitView world, NoiseConfig noise) {
        var model = model(); var column = column(x, z);
        var surface = surface(x, z);
        var geology = geologyAt(model, column, x, z);
        var states = new BlockState[getWorldHeight()];
        for (int index = 0; index < states.length; index++) {
            int y = getMinimumY() + index;
            states[index] = state(model, column, surface, x, y, z, ROCKS[geology.at(x, y, z, getSeaLevel(), model.settings.seed()).ordinal()]);
        }
        return new VerticalBlockSample(getMinimumY(), states);
    }
    @Override public void appendDebugHudText(List<String> text, NoiseConfig noise, BlockPos pos) {
        var column = column(pos.getX(), pos.getZ());
        text.add("Neptune geography: bed=" + column.bed() + " ice=" + column.ice() + " sea=48 biome=" + column.sample().biome());
    }
}
