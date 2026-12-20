package dev.neptune.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.util.Identifier;

import java.nio.file.Path;

/** Exercises cube files using native registries; the context world remains the diagnostic column preset. */
public final class CubeStorageGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeSmoke")) { return; }
        context.runOnClient(client -> {
            client.options.getViewDistance().setValue(2);
            client.options.getSimulationDistance().setValue(5);
        });
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Cube Palette Storage Diagnostic");
            creator.setSeed("1313165396");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow()
                .getValue().equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            game.getServer().runOnServer(server -> {
                var output = Path.of(System.getProperty("neptune.test.project"), "build", "cube-storage-diagnostics");
                var palettes = net.minecraft.world.chunk.PalettesFactory.fromRegistryManager(server.getOverworld().getRegistryManager());
                CubeStorageChecks.verify(server.getOverworld(), output);
                CubeViewChecks.verify(palettes);
                CubeRepositoryChecks.verify(palettes, output);
                CubeEditChecks.verify(palettes, output);
                CubeBlockEntityChecks.verify(server.getOverworld(), output);
            });
        }
    }
}
