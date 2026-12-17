package dev.neptune;

import dev.neptune.benchmark.ComputeBenchmark;
import dev.neptune.blocks.NeptuneBlocks;
import dev.neptune.config.NeptuneConfig;
import dev.neptune.world.FoundationWorld;
import dev.neptune.world.NeptuneBiomeSource;
import dev.neptune.world.NeptuneChunkGenerator;
import dev.neptune.world.NeptuneWorldRuntime;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.Identifier;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.command.CommandManager;
import net.minecraft.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class NeptuneMod implements ModInitializer {
    public static final String ID = "neptune";
    public static final Logger LOGGER = LoggerFactory.getLogger(ID);
    private NeptuneConfig config;
    private static NeptuneConfig currentConfig;
    public static NeptuneConfig configuration() { return java.util.Objects.requireNonNull(currentConfig, "Neptune configuration is not initialized"); }
    private ThreadPoolExecutor worker;

    @Override
    public void onInitialize() {
        try {
            config = NeptuneConfig.load(FabricLoader.getInstance().getConfigDir().resolve("neptune.properties"));
        } catch (IOException | IllegalArgumentException exception) {
            throw new IllegalStateException("Invalid Neptune configuration", exception);
        }
        NeptuneBlocks.initialize();
        dev.neptune.world.VegetationOwnership.initialize();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.CHUNK_LOAD.register((world, chunk) ->
            dev.neptune.world.VineConnections.schedule(world, chunk.getPos()));
        currentConfig = config;
        dev.neptune.network.cubic.ServerCubeStreams.initialize(config.cubeStreams());
        dev.neptune.world.cubic.ServerCubeInterest.initialize();
        dev.neptune.world.cubic.CubeWorldAuthority.initialize();
        dev.neptune.world.cubic.CubeActorHolds.initialize();
        dev.neptune.world.cubic.CubeWorldSession.initialize();
        dev.neptune.world.cubic.CubeSurvivalEdits.initialize();
        dev.neptune.world.cubic.CubeItemRuntime.initialize();
        dev.neptune.world.cubic.CubeInventoryPersistence.initialize();
        dev.neptune.world.cubic.CubeSavedBootstrap.initialize();
        dev.neptune.world.cubic.ServerCubeBlockActions.initialize();
        dev.neptune.world.cubic.ServerCubeMining.initialize();
        dev.neptune.world.cubic.CubeGeographicRuntime.initialize();
        Registry.register(Registries.BIOME_SOURCE, Identifier.of(ID, "geographic"), NeptuneBiomeSource.CODEC);
        Registry.register(Registries.CHUNK_GENERATOR, Identifier.of(ID, "geographic"), NeptuneChunkGenerator.CODEC);
        Registry.register(Registries.CHUNK_GENERATOR, Identifier.of(ID, "cubic_host"), dev.neptune.world.cubic.CubeHostChunkGenerator.CODEC);
        LOGGER.info("Neptune development initialized on Minecraft 1.21.11; {} blocks registered; geographic terrain integration is in progress", NeptuneBlocks.all().size());
        ServerLifecycleEvents.SERVER_STARTING.register(server -> NeptuneWorldRuntime.start(server, config));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> NeptuneWorldRuntime.stop());
        ServerLifecycleEvents.SERVER_STARTING.register(server -> worker = new ThreadPoolExecutor(1, 1,
            0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1), runnable -> {
                Thread thread = new Thread(runnable, "neptune-compute");
                thread.setDaemon(true);
                return thread;
            }));
        ServerLifecycleEvents.SERVER_STARTED.register(FoundationWorld::initialize);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (worker != null) {
                worker.shutdown();
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(CommandManager.literal("neptune")
                .then(CommandManager.literal("status").executes(context -> {
                    var world = context.getSource().getWorld();
                    context.getSource().sendFeedback(() -> Text.literal("Neptune development; " + world.getRegistryKey().getValue()
                        + "; Y " + world.getBottomY() + ".." + (world.getTopYInclusive())
                        + "; generator=" + world.getChunkManager().getChunkGenerator().getClass().getSimpleName()
                        + "; heap=" + Runtime.getRuntime().maxMemory() / 1048576L + " MiB"
                        + "; compute mode=" + config.compute().mode()), false);
                    return 1;
                }))
                .then(CommandManager.literal("landmarks").executes(context -> {
                    var source = context.getSource();
                    if (!(source.getWorld().getChunkManager().getChunkGenerator() instanceof NeptuneChunkGenerator generator)) {
                        source.sendError(Text.literal("This world does not use Neptune geography")); return 0;
                    }
                    var model = generator.model();
                    int highest = 0, lowest = 0;
                    var elevation = dev.neptune.landscape.LandscapeField.BASE_ELEVATION;
                    for (int cell = 0; cell < model.landscape.width() * model.landscape.height(); cell++) {
                        if (model.landscape.value(elevation, cell) > model.landscape.value(elevation, highest)) { highest = cell; }
                        if (model.landscape.value(elevation, cell) < model.landscape.value(elevation, lowest)) { lowest = cell; }
                    }
                    int px = -model.settings.width() / 2 + highest % model.landscape.width() * model.landscape.spacing();
                    int pz = -model.settings.length() / 2 + highest / model.landscape.width() * model.landscape.spacing();
                    var column = generator.column(px, pz);
                    int py = Math.max(column.bed(), column.ice()) + 16;
                    int ox = -model.settings.width() / 2 + lowest % model.landscape.width() * model.landscape.spacing();
                    int oz = -model.settings.length() / 2 + lowest / model.landscape.width() * model.landscape.spacing();
                    source.sendFeedback(() -> Text.literal("Neptune seed " + model.settings.seed() + ": mountain /tp @s " + px + " " + py + " " + pz
                        + "; deep ocean /tp @s " + ox + " " + (model.settings.seaLevel() + 12) + " " + oz), false);
                    return 1;
                }))
                .then(CommandManager.literal("benchmark").requires(source -> source.getPermissions().hasPermission(
                    new net.minecraft.command.permission.Permission.Level(net.minecraft.command.permission.PermissionLevel.GAMEMASTERS))).executes(context -> {
                    var source = context.getSource();
                    if (worker == null || worker.isShutdown()) {
                        source.sendError(Text.literal("Neptune compute worker is unavailable"));
                        return 0;
                    }
                    try {
                        worker.execute(() -> {
                            try {
                                String result = ComputeBenchmark.run(config.compute(), 65536, LOGGER::info);
                                LOGGER.info(result);
                                source.getServer().execute(() -> source.sendFeedback(() -> Text.literal(result), false));
                            } catch (RuntimeException | LinkageError failure) {
                                LOGGER.error("Neptune compute benchmark failed", failure);
                                source.getServer().execute(() -> source.sendError(Text.literal("Compute benchmark failed; see server log")));
                            }
                        });
                    } catch (RejectedExecutionException busy) {
                        source.sendError(Text.literal("Neptune compute queue is full; try again after the current benchmark"));
                        return 0;
                    }
                    source.sendFeedback(() -> Text.literal("Neptune compute benchmark queued"), false);
                    return 1;
                }))));
    }
}
