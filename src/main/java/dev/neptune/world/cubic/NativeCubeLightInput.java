package dev.neptune.world.cubic;

import dev.neptune.lighting.CubeLightEngine;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.chunk.light.ChunkLightProvider;

import java.util.Objects;

/** Owner-thread capture of exact native optics. Returned numeric data can be solved without world access. */
public final class NativeCubeLightInput {
    private static final CubeLightEngine.Face[] FACES = CubeLightEngine.Face.values();
    private NativeCubeLightInput() { }
    public static CubeLightEngine.Input capture(BlockView blocks, CubeLightEngine.Bounds bounds,
        CubeLightEngine.Boundary boundary, long sourceVersion, long maximumWorkingBytes) {
        Objects.requireNonNull(blocks); Objects.requireNonNull(bounds); Objects.requireNonNull(boundary);
        if (CubeLightEngine.workingBytes(bounds) > maximumWorkingBytes) { throw new IllegalArgumentException("Native light capture exceeds working budget"); }
        Math.subtractExact(bounds.x(), 1); Math.subtractExact(bounds.y(), 1); Math.subtractExact(bounds.z(), 1);
        Math.addExact(bounds.x(), bounds.width()); Math.addExact(bounds.y(), bounds.height()); Math.addExact(bounds.z(), bounds.depth());
        var opacity = new byte[bounds.cells()]; var emission = new byte[bounds.cells()]; var blocked = new byte[bounds.cells()];
        var position = new BlockPos.Mutable(); var adjacent = new BlockPos.Mutable();
        for (int y = 0; y < bounds.height(); y++) {
            for (int z = 0; z < bounds.depth(); z++) {
                for (int x = 0; x < bounds.width(); x++) {
                    position.set(bounds.x() + x, bounds.y() + y, bounds.z() + z);
                    var state = blocks.getBlockState(position); int at = bounds.index(x, y, z);
                    opacity[at] = (byte) state.getOpacity(); emission[at] = (byte) state.getLuminance();
                    for (var face : FACES) {
                        var direction = switch (face) { case DOWN -> Direction.DOWN; case UP -> Direction.UP; case NORTH -> Direction.NORTH;
                            case SOUTH -> Direction.SOUTH; case WEST -> Direction.WEST; case EAST -> Direction.EAST; };
                        adjacent.set(position.getX() + face.dx, position.getY() + face.dy, position.getZ() + face.dz);
                        var neighbor = blocks.getBlockState(adjacent);
                        if (VoxelShapes.unionCoversFullCube(ChunkLightProvider.getOpaqueShape(state, direction),
                            ChunkLightProvider.getOpaqueShape(neighbor, direction.getOpposite()))) { blocked[at] |= (byte) (1 << face.ordinal()); }
                    }
                }
            }
        }
        return new CubeLightEngine.Input(bounds, opacity, emission, blocked, boundary, sourceVersion);
    }
}
