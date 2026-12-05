package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.blocks.NeptuneBlocks;
import dev.neptune.world.NeptuneChunkGenerator;
import net.minecraft.block.Blocks;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

import java.util.LinkedHashMap;
import java.util.Map;

/** Checks naturally sampled features against actual stored Minecraft blocks. */
final class NaturalSurfaceChecks {
    private NaturalSurfaceChecks() { }

    static Map<String, BlockPos> verify(ServerWorld world, NeptuneChunkGenerator generator) {
        require(generator.model().settings.seed() == 1313165396L, "Natural surface fixtures require their recorded seed");
        // Discovered by the retained bounded regional search; never placed by the test.
        var found = new LinkedHashMap<String, BlockPos>();
        found.put("regular", new BlockPos(3160, 1888, 86360));
        found.put("open", new BlockPos(3228, 1785, 86132));
        found.put("bridge", new BlockPos(3240, 1835, 86224));
        found.put("deep", new BlockPos(4528, 865, -81640));
        found.put("moraine", new BlockPos(8984, 491, -73196));
        found.forEach((kind, position) -> {
            world.getChunk(position.getX() >> 4, position.getZ() >> 4);
            var column = generator.column(position.getX(), position.getZ());
            var surface = generator.surface(position.getX(), position.getZ());
            var state = world.getBlockState(position);
            switch (kind) {
                case "open" -> {
                    require(world.getBlockState(position.up()).isAir(), "Open fracture contains air above floor");
                    require(state.isOf(Blocks.BLUE_ICE) || state.isOf(Blocks.PACKED_ICE), "Crevasse floor is glacier ice");
                    require(column.ice() - position.getY() >= 6, "Open fracture has meaningful depth");
                }
                case "bridge" -> {
                    require(state.isOf(Blocks.POWDER_SNOW), "Natural bridge uses vanilla powder snow");
                    require(world.getBlockState(position.down()).isAir(), "Powder bridge spans a real void");
                }
                case "deep" -> require(state.isOf(NeptuneBlocks.DEEP_SNOW), "Sheltered deposit uses deep snow");
                case "moraine" -> require(world.getBlockState(position.withY(surface.surface())).isOf(Blocks.GRAVEL), "Natural moraine uses gravel");
                case "regular" -> require(state.isOf(Blocks.SNOW) || state.isOf(Blocks.SNOW_BLOCK), "Regular snow remains vanilla");
                default -> throw new AssertionError(kind);
            }
            int predicted = generator.getHeight(position.getX(), position.getZ(), Heightmap.Type.WORLD_SURFACE, world, world.getChunkManager().getNoiseConfig());
            require(world.getTopY(Heightmap.Type.WORLD_SURFACE, position.getX(), position.getZ()) == predicted, "Stored and sampled heightmaps agree for " + kind);
            NeptuneMod.LOGGER.info("NATURAL SURFACE PASS: {} at {}, state={}, surface={}", kind, position, state, surface);
        });
        return Map.copyOf(found);
    }

    static void verifyReload(ServerWorld world, Map<String, BlockPos> positions) {
        positions.forEach((kind, position) -> {
            var state = world.getBlockState(position);
            if (kind.equals("bridge")) { require(state.isOf(Blocks.POWDER_SNOW), "Bridge survives reload"); }
            if (kind.equals("deep")) { require(state.isOf(NeptuneBlocks.DEEP_SNOW), "Deep snow survives reload"); }
            if (kind.equals("open")) { require(world.getBlockState(position.up()).isAir(), "Open crevasse survives reload"); }
        });
        NeptuneMod.LOGGER.info("NATURAL SURFACE RELOAD PASS: {}", positions);
    }

    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
