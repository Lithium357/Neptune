package dev.neptune.world.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/** Read-only native queries over independently resident palettes; never loads or generates a cube. */
public final class CubePaletteView implements BlockView {
    public static final class CubeNotResidentException extends IllegalStateException {
        private final CubePosition position;

        public CubeNotResidentException(CubePosition position) {
            super("Independent cube is not resident: " + position);
            this.position = position;
        }

        public CubePosition position() { return position; }
    }

    private final CubeWorldDefinition definition;
    private final Function<CubePosition, Optional<NativeCubeSnapshot>> residentLookup;

    /** Lookup must be nonblocking and resident-only: no world/chunk access, disk IO or implicit generation. */
    public CubePaletteView(CubeWorldDefinition definition, Function<CubePosition, Optional<NativeCubeSnapshot>> residentLookup) {
        this.definition = Objects.requireNonNull(definition, "Independent cube world definition");
        this.residentLookup = Objects.requireNonNull(residentLookup, "Nonblocking resident cube lookup");
    }

    @Override public int getBottomY() { return definition.minimumY(); }
    @Override public int getHeight() { return definition.height(); }

    @Override public BlockState getBlockState(BlockPos position) {
        if (!containsBlock(position)) { return Blocks.VOID_AIR.getDefaultState(); }
        var cubePosition = CubePosition.fromBlock(position.getX(), position.getY(), position.getZ());
        var resident = Objects.requireNonNull(residentLookup.apply(cubePosition), "Resident cube lookup returned null Optional");
        var snapshot = resident.orElseThrow(() -> new CubeNotResidentException(cubePosition));
        if (!snapshot.position().equals(cubePosition)) {
            throw new IllegalStateException("Resident cube lookup returned " + snapshot.position() + " for requested " + cubePosition);
        }
        return snapshot.blockState(Math.floorMod(position.getX(), CubePosition.SIZE), Math.floorMod(position.getY(), CubePosition.SIZE),
            Math.floorMod(position.getZ(), CubePosition.SIZE));
    }

    @Override public FluidState getFluidState(BlockPos position) { return getBlockState(position).getFluidState(); }

    @Override public BlockEntity getBlockEntity(BlockPos position) {
        if (getBlockState(position).hasBlockEntity()) {
            throw new UnsupportedOperationException("Independent cube palette format does not contain block-entity contents at " + position);
        }
        return null;
    }

    private boolean containsBlock(BlockPos position) {
        long minimumX = -(long) definition.width() / 2;
        long minimumZ = -(long) definition.length() / 2;
        return position.getX() >= minimumX && position.getX() < minimumX + definition.width()
            && position.getZ() >= minimumZ && position.getZ() < minimumZ + definition.length()
            && position.getY() >= definition.minimumY() && (long) position.getY() < (long) definition.minimumY() + definition.height();
    }
}
