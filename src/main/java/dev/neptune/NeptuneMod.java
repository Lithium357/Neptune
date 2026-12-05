package dev.neptune;

import dev.neptune.benchmark.ComputeBenchmark;
import dev.neptune.blocks.NeptuneBlocks;
import dev.neptune.config.NeptuneConfig;
import dev.neptune.world.FoundationWorld;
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
    private ThreadPoolExecutor worker;

    @Override
    public void onInitialize() {
        try {
            config = NeptuneConfig.load(FabricLoader.getInstance().getConfigDir().resolve("neptune.properties"));
        } catch (IOException | IllegalArgumentException exception) {
            throw new IllegalStateException("Invalid Neptune configuration", exception);
        }
        NeptuneBlocks.initialize();
        LOGGER.info("Neptune development initialized on Minecraft 1.21.10; {} blocks registered; geographic terrain integration is in progress", NeptuneBlocks.all().size());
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
                    context.getSource().sendFeedback(() -> Text.literal("Neptune M0; " + world.getRegistryKey().getValue()
                        + "; Y " + world.getBottomY() + ".." + (world.getTopYInclusive())
                        + "; compute mode=" + config.compute().mode()), false);
                    return 1;
                }))
                .then(CommandManager.literal("benchmark").requires(source -> source.hasPermissionLevel(2)).executes(context -> {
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
