package dev.neptune.world.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.geography.GeographicTerrain;
import dev.neptune.geography.GridRequest;
import dev.neptune.geology.GeologyReference;
import dev.neptune.glaciation.*;
import dev.neptune.landscape.LandscapeBiome;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.RegionalTerrainStore;
import dev.neptune.world.TerrainBlockPalette;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** Independent base-terrain assembly. No World, chunks, recursive cube loads, entities or feature placement. */
public final class NativeGeographicCubeGenerator implements NativeCubeRepository.Generator {
    public static final int VERSION = 1;
    private static final List<String> BIOMES = List.of("ocean", "deep_ocean", "frozen_ocean", "beach", "snowy_plains", "taiga", "meadow",
        "plains", "forest", "birch_forest", "desert", "savanna", "jungle", "swamp", "stony_peaks", "frozen_peaks", "river", "frozen_river");
    private final GeographicTerrain terrain;
    private final PalettesFactory palettes;
    private final List<RegistryEntry.Reference<Biome>> biomes;
    private final CubeWorldDefinition definition;
    private final LongAdder generated = new LongAdder(), voxels = new LongAdder();
    private final AtomicLong maximumDeviceBytes = new AtomicLong(), maximumGenerateNanos = new AtomicLong();
    public record Metrics(long generatedCubes, long geologyVoxels, long maximumDeviceBytes, long maximumGenerateNanos,
                          GeographicTerrain.Metrics terrainCache) { }
    /** Capture initialized registry entries on their owner before publishing this generator to workers. */
    public NativeGeographicCubeGenerator(GeographicTerrain terrain, PalettesFactory palettes, RegistryWrapper.WrapperLookup registries) {
        this.terrain = Objects.requireNonNull(terrain); this.palettes = Objects.requireNonNull(palettes);
        if (!terrain.settings().cubic()) { throw new IllegalArgumentException("Independent geographic cubes require the explicit cubic profile"); }
        if (BIOMES.size() != LandscapeBiome.values().length) { throw new IllegalStateException("Geographic biome palette differs from classification"); }
        var registry = registries.getOrThrow(RegistryKeys.BIOME);
        biomes = BIOMES.stream().map(name -> registry.getOrThrow(net.minecraft.registry.RegistryKey.of(RegistryKeys.BIOME, Identifier.ofVanilla(name)))).toList();
        var s = terrain.settings();
        definition = new CubeWorldDefinition(s.seed(), s.width(), s.length(), s.minY(), s.height(), s.seaLevel(),
            fingerprint(terrain.landscape().plan().fingerprint(), terrain.landscape().spacing(), terrain.regionalSettings(), terrain.surfaceSettings()));
        TerrainBlockPalette.rock(0);
    }
    public CubeWorldDefinition definition() { return definition; }
    /** Version-bound upper bound for every base-terrain material, including water, moraine, ice and snow. */
    public int[] highestPotentialBlocks(int cubeX, int cubeZ) throws java.io.IOException {
        int x = Math.multiplyExact(cubeX, 16), z = Math.multiplyExact(cubeZ, 16); var result = new int[256];
        for (int cell = 0; cell < 256; cell++) {
            int wx = Math.addExact(x, cell % 16), wz = Math.addExact(z, cell / 16);
            if (!terrain.settings().contains(wx, wz)) { result[cell] = definition.minimumY() - 1; continue; }
            var column = terrain.column(wx, wz); var surface = terrain.surface(wx, wz);
            int water = Math.max(column.sample().potentialWaterLevel(), column.bed() < definition.seaLevel() ? definition.seaLevel() : Integer.MIN_VALUE);
            result[cell] = Math.min(definition.maxYInclusive(), Math.max(definition.minimumY(), Math.max(water,
                Math.max(column.bed(), Math.max(column.ice(), Math.max(surface.surface(), surface.highestSolid()))))));
        }
        return result;
    }
    public static CubeWorldDefinition definition(dev.neptune.cubic.CubeGeographicSettings settings) {
        var s = settings.generation();
        return new CubeWorldDefinition(s.seed(), s.width(), s.length(), s.minY(), s.height(), s.seaLevel(),
            fingerprint(dev.neptune.geography.GeographicPlan.create(s).fingerprint(), settings.landscapeSpacing(), settings.regional(), settings.surface()));
    }
    private static String fingerprint(String plan, int spacing, dev.neptune.landscape.RegionalSettings regional, SurfaceSettings surface) {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var data = new DataOutputStream(bytes)) {
                data.writeUTF("neptune-geographic-base-cubes"); data.writeInt(VERSION); data.writeInt(TerrainBlockPalette.VERSION);
                data.writeInt(GeographicTerrain.VERSION); data.writeInt(LandscapeDataset.VERSION); data.writeInt(RegionalTerrainStore.VERSION);
                data.writeInt(GlacialDataset.VERSION); data.writeInt(IceFlowNetwork.VERSION); data.writeInt(GlacialReference.VERSION);
                data.writeInt(SurfaceReference.VERSION); data.writeInt(GeologyReference.VERSION);
                data.writeUTF(plan); data.writeInt(spacing);
                data.writeUTF(regional.toString()); data.writeUTF(surface.toString());
                for (String biome : BIOMES) { data.writeUTF(biome); }
            }
            return "geographic-base-v1:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException error) { throw new IllegalStateException("Cannot identify native cubic terrain", error); }
    }
    @Override public NativeCubeSnapshot generate(CubePosition position) throws Exception {
        if (!definition.contains(position)) { throw new IllegalArgumentException("Geographic cube outside finite dataset"); }
        long started = System.nanoTime(); int x = position.minBlockX(), y = position.minBlockY(), z = position.minBlockZ();
        var region = terrain.region(new GridRequest(x, z, 1, 16, 16));
        var geology = terrain.geology(region, y); int[] materials = geology.values();
        if (materials.length != 4096) { throw new IllegalStateException("Geological backend returned a non-cube volume"); }
        var surface = new SurfaceColumn[256];
        for (int cell = 0; cell < 256; cell++) { surface[cell] = terrain.surface(x + cell % 16, z + cell / 16); }
        var nativeBiomes = palettes.getBiomeContainer();
        for (int by = 0; by < 4; by++) { for (int bz = 0; bz < 4; bz++) { for (int bx = 0; bx < 4; bx++) {
            var column = region.column((bz * 4 + 2) * 16 + bx * 4 + 2);
            nativeBiomes.set(bx, by, bz, biomes.get(column.sample().biome().ordinal()));
        } } }
        var section = new ChunkSection(palettes.getBlockStateContainer(), nativeBiomes);
        for (int ly = 0; ly < 16; ly++) { for (int cell = 0; cell < 256; cell++) {
            var column = region.column(cell);
            var state = TerrainBlockPalette.state(terrain.settings(), column.sample(), column.bed(), column.ice(), surface[cell],
                x + cell % 16, y + ly, z + cell / 16, TerrainBlockPalette.rock(materials[ly * 256 + cell]));
            if (!state.isAir()) { section.setBlockState(cell % 16, ly, cell / 16, state, false); }
        } }
        var result = new NativeCubeSnapshot(position, section); generated.increment(); voxels.add(materials.length);
        maximumDeviceBytes.accumulateAndGet(geology.deviceBytes(), Math::max); maximumGenerateNanos.accumulateAndGet(System.nanoTime() - started, Math::max);
        return result;
    }
    public Metrics metrics() { return new Metrics(generated.sum(), voxels.sum(), maximumDeviceBytes.get(), maximumGenerateNanos.get(), terrain.metrics()); }
}
