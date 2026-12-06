package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.world.NeptuneChunkGenerator;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.util.Identifier;

public final class MemoryRecoveryTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.memorySmoke")) { return; }
        require(Runtime.getRuntime().maxMemory() <= 2200 * 1048576L, "Memory reproduction must actually run with a 2 GiB heap");
        String crashCopy = System.getProperty("neptune.test.crashSave");
        context.runOnClient(client -> {
            client.options.getViewDistance().setValue(32);
            client.options.getSimulationDistance().setValue(12);
        });
        net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
        try (TestSingleplayerContext game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune User Memory Recovery");
            creator.setSeed("-8707637396444917108");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.ofVanilla("normal"))).findFirst().orElseThrow());
        }).create()) {
            save = game.getWorldSave();
            verify(context);
            game.getServer().runOnServer(server -> {
                require(server.getOverworld().getChunkManager().getChunkGenerator() instanceof NeptuneChunkGenerator, "Actual Neptune world");
                require(server.getOverworld().getHeight() == 4064 && server.getOverworld().getSeaLevel() == 48, "Full world profile preserved");
                NeptuneMod.LOGGER.info("MEMORY RECOVERY initial: server view={}, maxHeapMiB={}", server.getPlayerManager().getViewDistance(), Runtime.getRuntime().maxMemory() / 1048576L);
            });
            game.getServer().runCommand("neptune landmarks");
            context.waitTicks(100);
            game.getServer().runCommand("gamemode spectator @a");
            game.getServer().runCommand("tp @a 3256 1953 86444 0 35");
            context.waitFor(client -> client.player != null && client.player.getY() > 1900, 1200);
            for (int sample = 0; sample < (crashCopy == null ? 4 : 0); sample++) {
                context.waitTicks(600);
                verify(context);
                NeptuneMod.LOGGER.info("MEMORY RECOVERY sample {}: usedMiB={}, committedMiB={}, maxMiB={}", sample,
                    (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576L,
                    Runtime.getRuntime().totalMemory() / 1048576L, Runtime.getRuntime().maxMemory() / 1048576L);
            }
            game.getServer().runOnServer(server -> NeptuneMod.LOGGER.info("MEMORY ASSEMBLY METRICS: {}",
                ((NeptuneChunkGenerator) server.getOverworld().getChunkManager().getChunkGenerator()).assemblyMetrics()));
            game.getClientWorld().waitForChunksRender(2400);
            context.takeScreenshot("neptune-memory-recovery");
            game.getServer().runOnServer(server -> server.getOverworld().save(null, true, false));
        }
        context.runOnClient(client -> {
            require(client.options.getViewDistance().getValue() == 32, "Original render preference restored");
            require(client.options.getSimulationDistance().getValue() == 12, "Original simulation preference restored");
        });
        if (crashCopy != null) {
            copyWorkspaceSnapshot(java.nio.file.Path.of(crashCopy), save.getSaveDirectory());
            try (TestSingleplayerContext recovered = save.open()) {
                verify(context);
                recovered.getServer().runOnServer(server -> {
                    var generator = (NeptuneChunkGenerator) server.getOverworld().getChunkManager().getChunkGenerator();
                    require(generator.model().settings.seed() == -8707637396444917108L, "Copied user save seed retained");
                    require(NeptuneChunkGenerator.DATA_VERSION == 1, "Existing terrain generation version retained");
                });
                context.waitTicks(600);
                verify(context);
                recovered.getServer().runOnServer(server -> server.getOverworld().save(null, true, false));
                NeptuneMod.LOGGER.info("MEMORY CRASH SAVE COPY PASS: existing user-world snapshot reopened and saved under 2 GiB budget; original snapshot untouched");
            }
        }
        context.runOnClient(client -> {
            require(client.options.getViewDistance().getValue() == 32 && client.options.getSimulationDistance().getValue() == 12,
                "Preferences restored after the final recovery session");
        });
        NeptuneMod.LOGGER.info(crashCopy == null
            ? "MEMORY RECOVERY PASS: user seed, 2 GiB heap, requested 32/12, announced bounded distances, distant teleport, 120-second hold, save and preference restoration"
            : "MEMORY COPY RECOVERY PASS: copied existing world, 2 GiB heap, original generation version, save and preference restoration");
    }

    static void copyWorkspaceSnapshot(java.nio.file.Path source, java.nio.file.Path destination) {
        try {
            var project = java.nio.file.Path.of(System.getProperty("neptune.test.project")).toRealPath();
            var allowedSource = project.getParent().getParent().resolve("work").toRealPath();
            var allowedTarget = project.resolve("build/run/clientGameTest/saves").toRealPath();
            var from = source.toRealPath(); var to = destination.toRealPath();
            require(from.startsWith(allowedSource), "Crash reproduction source must be a workspace copy");
            require(to.startsWith(allowedTarget) && !to.equals(allowedTarget)
                && (to.getFileName().toString().startsWith("Neptune User Memory Recovery")
                    || to.getFileName().toString().startsWith("Neptune Saving Hang Reproduction")), "Only the generated test world may be replaced");
            try (var paths = java.nio.file.Files.walk(to)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    if (!path.equals(to)) { java.nio.file.Files.delete(path); }
                }
            }
            try (var paths = java.nio.file.Files.walk(from)) {
                for (var path : paths.toList()) {
                    require(!java.nio.file.Files.isSymbolicLink(path), "Do not follow links in the source snapshot");
                    var target = to.resolve(from.relativize(path));
                    if (java.nio.file.Files.isDirectory(path)) { java.nio.file.Files.createDirectories(target); }
                    else if (!path.getFileName().toString().equals("session.lock")) { java.nio.file.Files.copy(path, target); }
                }
            }
        } catch (java.io.IOException failure) { throw new AssertionError("Unable to prepare the isolated crash-save copy", failure); }
    }

    private static void verify(ClientGameTestContext context) {
        context.runOnClient(client -> {
            require(client.options.getViewDistance().getValue() <= 6, "Render distance remains inside 2 GiB budget");
            require(client.options.getSimulationDistance().getValue() <= 5, "Simulation remains inside 2 GiB budget");
            require(client.player != null && client.world != null, "Client remains connected");
            NeptuneMod.LOGGER.info("MEMORY RECOVERY client distances={}/{}", client.options.getViewDistance().getValue(), client.options.getSimulationDistance().getValue());
        });
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
