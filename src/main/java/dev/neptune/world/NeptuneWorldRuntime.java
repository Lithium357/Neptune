package dev.neptune.world;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.neptune.NeptuneMod;
import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.NeptuneConfig;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.glaciation.GlacialDataset;
import dev.neptune.glaciation.GlacialStore;
import dev.neptune.glaciation.SurfaceSettings;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.LandscapeField;
import dev.neptune.landscape.LandscapeStore;
import dev.neptune.landscape.RegionalSettings;
import dev.neptune.landscape.RegionalTerrainStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One persisted geographic runtime per loaded server's Overworld. */
public final class NeptuneWorldRuntime implements AutoCloseable {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static Session session;
    public final GenerationSettings settings;
    public final GeographicPlan plan;
    public final LandscapeDataset landscape;
    public final GlacialDataset glaciers;
    public final RegionalTerrainStore regional;
    public final dev.neptune.geography.GeographicTerrain terrain;
    public final ComputeBackend backend;
    public final ThreadPoolExecutor workers;
    public final BlockPos spawn;
    public final SurfaceSettings surfaceSettings;
    public final int maximumVegetationWrites;
    public final long referenceCacheBytes;

    private record SavedSettings(int format, String minecraft, int chunkVersion, GenerationSettings generation, RegionalSettings regional, SurfaceSettings surface) { }
    private static final class Session {
        final Path directory;
        final NeptuneConfig config;
        final ThreadPoolExecutor initializer;
        CompletableFuture<NeptuneWorldRuntime> future;
        Long seed;
        Session(MinecraftServer server, NeptuneConfig config) {
            directory = server.getSavePath(WorldSavePath.ROOT).resolve("neptune");
            this.config = config;
            initializer = executor(1, 1, "neptune-geography-init");
        }
    }

    public static synchronized void start(MinecraftServer server, NeptuneConfig config) {
        if (session != null) { throw new IllegalStateException("Previous Neptune world runtime was not closed"); }
        session = new Session(server, config);
    }

    public static synchronized CompletableFuture<NeptuneWorldRuntime> bind(long seed) {
        if (session == null) { throw new IllegalStateException("Neptune world seed requested outside server lifecycle"); }
        if (session.seed != null && session.seed != seed) { throw new IllegalStateException("Conflicting Overworld seeds"); }
        if (session.future == null) {
            var current = session;
            current.seed = seed;
            current.future = CompletableFuture.supplyAsync(() -> {
                try { return new NeptuneWorldRuntime(current.directory, current.config, seed); }
                catch (IOException failure) { throw new CompletionException("Neptune geographic initialization failed", failure); }
            }, current.initializer);
        }
        return session.future;
    }

    public static synchronized void stop() {
        if (session == null) { return; }
        var current = session;
        session = null;
        current.initializer.shutdown();
        if (current.future != null) { current.future.thenAccept(NeptuneWorldRuntime::close); }
    }

    private NeptuneWorldRuntime(Path directory, NeptuneConfig config, long seed) throws IOException {
        if (config.generation().cubic()) { throw new IOException("Cubic geography requires an independent cube controller; the column generator cannot activate it"); }
        long start = System.nanoTime();
        maximumVegetationWrites = config.maximumVegetationWrites();
        referenceCacheBytes = config.referenceCacheMiB() * 1048576L;
        Files.createDirectories(directory);
        Path manifest = directory.resolve("world-settings.json");
        SavedSettings saved;
        if (Files.exists(manifest)) {
            try (var reader = Files.newBufferedReader(manifest)) { saved = JSON.fromJson(reader, SavedSettings.class); }
            if (saved == null || saved.format() != 2 || !"1.21.11".equals(saved.minecraft()) || saved.chunkVersion() != NeptuneChunkGenerator.DATA_VERSION
                || saved.generation() == null || saved.regional() == null || saved.surface() == null || saved.generation().seed() != seed) {
                throw new IOException("Invalid or incompatible Neptune world settings");
            }
        } else {
            saved = new SavedSettings(2, "1.21.11", NeptuneChunkGenerator.DATA_VERSION, config.generation().withSeed(seed), config.regional(), config.surface());
            Path temporary = manifest.resolveSibling("world-settings.pending");
            try {
                try (var writer = Files.newBufferedWriter(temporary)) { JSON.toJson(saved, writer); }
                Files.move(temporary, manifest, StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(temporary); }
        }
        if (saved.generation().cubic()) { throw new IOException("A cubic geographic dataset cannot be opened by the column generator"); }
        settings = saved.generation();
        surfaceSettings = saved.surface();
        plan = GeographicPlan.create(settings);
        backend = new dev.neptune.compute.ThreadBoundBackend(ComputeSelection.open(config.compute(), NeptuneMod.LOGGER::info),
            () -> Thread.currentThread().getName().startsWith("neptune-"));
        RegionalTerrainStore opened = null;
        try {
            landscape = LandscapeStore.open(directory.resolve("landscape.npl.gz"), plan, 256, backend);
            glaciers = GlacialStore.open(directory.resolve("glaciers.npi.gz"), landscape);
            opened = new RegionalTerrainStore(directory.resolve("regional"), landscape, saved.regional(), backend);
            regional = opened;
            terrain = new dev.neptune.geography.GeographicTerrain(landscape, glaciers, regional, backend, surfaceSettings,
                dev.neptune.geography.GeographicTerrain.Limits.forBudget(settings.cacheMiB() * 1048576L));
            spawn = findSpawn();
            workers = executor(Math.min(4, settings.workers()), 512, "neptune-chunk");
        } catch (IOException | RuntimeException | Error failure) {
            if (opened != null) { opened.close(); }
            backend.close();
            throw failure;
        }
        NeptuneMod.LOGGER.info("Neptune geographic Overworld initialized: seed {}, sea {}, Y {}..{}, backend {}, spawn {}, initialization {} ms",
            seed, settings.seaLevel(), settings.minY(), settings.maximumY(), backend.name(), spawn, (System.nanoTime() - start) / 1e6);
    }

    private BlockPos findSpawn() throws IOException {
        var rejected = new java.util.HashSet<Integer>();
        for (int attempt = 0; attempt < 64; attempt++) {
            int best = -1; long bestDistance = Long.MAX_VALUE;
            for (int cell = 0; cell < landscape.width() * landscape.height(); cell++) {
                int elevation = landscape.value(LandscapeField.BASE_ELEVATION, cell);
                int temperature = landscape.value(LandscapeField.TEMPERATURE, cell);
                if (rejected.contains(cell) || elevation < settings.seaLevel() + 16 || elevation > settings.seaLevel() + 300
                    || temperature < 70 || temperature > 220 || landscape.value(LandscapeField.ROUGHNESS, cell) > 90
                    || landscape.value(LandscapeField.PRECIPITATION, cell) < 400) { continue; }
                int x = -settings.width() / 2 + cell % landscape.width() * 256;
                int z = -settings.length() / 2 + cell / landscape.width() * 256;
                if (!settings.contains(x, z)) { continue; }
                long distance = (long) x * x + (long) z * z;
                if (distance < bestDistance) { bestDistance = distance; best = cell; }
            }
            if (best < 0) { break; }
            rejected.add(best);
            int x = -settings.width() / 2 + best % landscape.width() * 256;
            int z = -settings.length() / 2 + best / landscape.width() * 256;
            var surface = sample(x, z);
            if (surface.waterLevel() == Integer.MIN_VALUE && Math.abs(sample(x + 8, z).elevation() - surface.elevation()) <= 5
                && Math.abs(sample(x, z + 8).elevation() - surface.elevation()) <= 5) {
                return new BlockPos(x, surface.elevation() + 1, z);
            }
        }
        throw new IOException("No safe temperate land spawn found; refusing an ocean survival spawn");
    }

    public LandscapeDataset.Sample sample(int x, int z) throws IOException {
        int cx = Math.max(-settings.width() / 2, Math.min(-settings.width() / 2 + settings.width() - 1, x));
        int cz = Math.max(-settings.length() / 2, Math.min(-settings.length() / 2 + settings.length() - 1, z));
        return regional.refine(cx, cz, landscape.sample(cx, cz));
    }

    private static ThreadPoolExecutor executor(int threads, int queue, String name) {
        return new ThreadPoolExecutor(threads, threads, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queue), runnable -> {
            var thread = new Thread(runnable, name); thread.setDaemon(true); return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Override public void close() {
        workers.shutdown();
        try {
            if (!workers.awaitTermination(30, TimeUnit.SECONDS)) { workers.shutdownNow(); }
            regional.close();
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException("Interrupted while closing geographic runtime", interrupted); }
        catch (IOException failure) { throw new IllegalStateException("Unable to close geographic storage", failure); }
        finally { backend.close(); }
    }
}
