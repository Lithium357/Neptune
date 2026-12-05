package dev.neptune.world;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.neptune.landscape.LandscapeBiome;
import net.minecraft.registry.RegistryCodecs;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.biome.source.util.MultiNoiseUtil;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

public final class NeptuneBiomeSource extends BiomeSource {
    public static final MapCodec<NeptuneBiomeSource> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        RegistryCodecs.entryList(RegistryKeys.BIOME).fieldOf("biomes").forGetter(source -> source.entries)).apply(instance, NeptuneBiomeSource::new));
    private final RegistryEntryList<Biome> entries;
    private volatile CompletableFuture<NeptuneWorldRuntime> runtime;
    private final LinkedHashMap<Long, RegistryEntry<Biome>> cache = new LinkedHashMap<>(4096, 0.75f, true);

    public NeptuneBiomeSource(RegistryEntryList<Biome> entries) {
        if (entries.size() != LandscapeBiome.values().length) { throw new IllegalArgumentException("Neptune biome palette must match geographic classification"); }
        this.entries = entries;
    }
    void bind(CompletableFuture<NeptuneWorldRuntime> runtime) { this.runtime = runtime; }
    @Override protected MapCodec<? extends BiomeSource> getCodec() { return CODEC; }
    @Override protected Stream<RegistryEntry<Biome>> biomeStream() { return entries.stream(); }
    @Override public synchronized RegistryEntry<Biome> getBiome(int x, int y, int z, MultiNoiseUtil.MultiNoiseSampler noise) {
        long key = (long) x << 32 ^ (z & 0xffffffffL);
        var cached = cache.get(key);
        if (cached != null) { return cached; }
        if (runtime == null) { throw new IllegalStateException("Neptune biome source used before the world seed was bound"); }
        try {
            var model = runtime.join();
            var sample = model.sample(x * 4, z * 4);
            var entry = entries.get(sample.biome().ordinal());
            cache.put(key, entry);
            if (cache.size() > 4096) { cache.remove(cache.keySet().iterator().next()); }
            return entry;
        } catch (IOException failure) { throw new IllegalStateException("Geographic biome sampling failed", failure); }
    }
}
