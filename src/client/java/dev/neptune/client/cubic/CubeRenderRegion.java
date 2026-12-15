package dev.neptune.client.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.world.cubic.CubePaletteView;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockRenderView;
import net.minecraft.world.LightType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.ColorResolver;
import net.minecraft.world.chunk.light.LightingProvider;

import java.util.HashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/** Immutable18³ native model neighborhood; no Minecraft chunk or packed-coordinate fallback. */
public final class CubeRenderRegion implements BlockRenderView {
    public record Light(int sky, int block, boolean visibleSky) {
        public Light {
            if (sky < 0 || sky > 15 || block < 0 || block > 15) { throw new IllegalArgumentException("Invalid independent light sample"); }
        }
    }
    @FunctionalInterface public interface LightSource { Light sample(BlockPos position); }
    public static LightSource lightField(dev.neptune.lighting.CubeLightEngine.Field field) {
        Objects.requireNonNull(field);
        return position -> new Light(field.sky(position.getX(), position.getY(), position.getZ()),
            field.block(position.getX(), position.getY(), position.getZ()), field.visibleSky(position.getX(), position.getY(), position.getZ()));
    }
    public static final int SIDE = 18, SAMPLES = SIDE * SIDE * SIDE;
    private final CubeWorldDefinition definition;
    private final CubePosition center;
    private final int minimumX, minimumY, minimumZ;
    private final BlockState[] blocks;
    private final Biome[] biomes;
    private final Light[] lights;
    private final float[] brightness;
    private final long resourceEpoch;

    private CubeRenderRegion(CubeWorldDefinition definition, CubePosition center, BlockState[] blocks,
                              Biome[] biomes, Light[] lights, float[] brightness) {
        this.definition = definition; this.center = center;
        minimumX = Math.subtractExact(center.minBlockX(), 1); minimumY = Math.subtractExact(center.minBlockY(), 1);
        minimumZ = Math.subtractExact(center.minBlockZ(), 1);
        this.blocks = blocks; this.biomes = biomes; this.lights = lights; this.brightness = brightness;
        resourceEpoch = CubeSceneRenderer.resourceEpoch();
    }

    /** Capture on the scene's owning thread; caller supplies explicit independently addressed light data. */
    public static CubeRenderRegion capture(CubeWorldDefinition definition, CubePosition center,
        Function<CubePosition, Optional<NativeCubeSnapshot>> snapshots, LightSource lightSource, float[] directionalBrightness) {
        Objects.requireNonNull(definition); Objects.requireNonNull(center); Objects.requireNonNull(snapshots); Objects.requireNonNull(lightSource);
        if (!definition.contains(center) || directionalBrightness.length != Direction.values().length) { throw new IllegalArgumentException("Invalid native render region"); }
        float[] brightness = directionalBrightness.clone();
        for (float value : brightness) { if (!Float.isFinite(value) || value < 0 || value > 1) { throw new IllegalArgumentException("Invalid directional shade"); } }
        int minimumX = Math.subtractExact(center.minBlockX(), 1), minimumY = Math.subtractExact(center.minBlockY(), 1), minimumZ = Math.subtractExact(center.minBlockZ(), 1);
        Math.addExact(minimumX, SIDE - 1); Math.addExact(minimumY, SIDE - 1); Math.addExact(minimumZ, SIDE - 1);
        var blocks = new BlockState[SAMPLES]; var biomes = new Biome[SAMPLES]; var lights = new Light[SAMPLES];
        var captured = new HashMap<CubePosition, NativeCubeSnapshot>();
        for (int y = 0; y < SIDE; y++) {
            for (int z = 0; z < SIDE; z++) {
                for (int x = 0; x < SIDE; x++) {
                    int index = index(x, y, z);
                    var position = new BlockPos(minimumX + x, minimumY + y, minimumZ + z);
                    if (!definition.containsBlock(position.getX(), position.getY(), position.getZ())) {
                        blocks[index] = Blocks.VOID_AIR.getDefaultState(); lights[index] = new Light(0, 0, false); continue;
                    }
                    var key = CubePosition.fromBlock(position.getX(), position.getY(), position.getZ());
                    var cube = captured.computeIfAbsent(key, required -> snapshots.apply(required)
                        .orElseThrow(() -> new CubePaletteView.CubeNotResidentException(required)));
                    if (!cube.position().equals(key)) { throw new IllegalArgumentException("Render snapshot identity mismatch"); }
                    int localX = Math.floorMod(position.getX(), 16), localY = Math.floorMod(position.getY(), 16), localZ = Math.floorMod(position.getZ(), 16);
                    blocks[index] = cube.blockState(localX, localY, localZ);
                    biomes[index] = cube.biome(localX / 4, localY / 4, localZ / 4).value();
                    lights[index] = Objects.requireNonNull(lightSource.sample(position), "Missing independent light sample");
                }
            }
        }
        return new CubeRenderRegion(definition, center, blocks, biomes, lights, brightness);
    }
    public CubePosition center() { return center; }
    public long resourceEpoch() { return resourceEpoch; }
    private static int index(int x, int y, int z) { return (y * SIDE + z) * SIDE + x; }
    private int offset(BlockPos position) {
        long x = (long) position.getX() - minimumX, y = (long) position.getY() - minimumY, z = (long) position.getZ() - minimumZ;
        if (x < 0 || x >= SIDE || y < 0 || y >= SIDE || z < 0 || z >= SIDE) {
            throw new IllegalArgumentException("Native model queried outside captured one-block halo: " + position);
        }
        return index((int) x, (int) y, (int) z);
    }
    @Override public BlockState getBlockState(BlockPos position) {
        if (!definition.containsBlock(position.getX(), position.getY(), position.getZ())) { return Blocks.VOID_AIR.getDefaultState(); }
        return blocks[offset(position)];
    }
    @Override public net.minecraft.fluid.FluidState getFluidState(BlockPos position) { return getBlockState(position).getFluidState(); }
    @Override public BlockEntity getBlockEntity(BlockPos position) {
        if (getBlockState(position).hasBlockEntity()) { throw new UnsupportedOperationException("Cube render palette has no block-entity contents"); }
        return null;
    }
    @Override public int getBottomY() { return definition.minimumY(); }
    @Override public int getHeight() { return definition.height(); }
    @Override public float getBrightness(Direction direction, boolean shaded) { return shaded ? brightness[direction.ordinal()] : 1; }
    @Override public LightingProvider getLightingProvider() { throw new UnsupportedOperationException("Cube light samples do not expose the native column lighting provider"); }
    @Override public int getLightLevel(LightType type, BlockPos position) {
        if (!definition.containsBlock(position.getX(), position.getY(), position.getZ())) { return 0; }
        var sample = lights[offset(position)]; return type == LightType.SKY ? sample.sky() : sample.block();
    }
    @Override public int getBaseLightLevel(BlockPos position, int darkness) {
        return Math.max(getLightLevel(LightType.BLOCK, position), Math.max(0, getLightLevel(LightType.SKY, position) - darkness));
    }
    @Override public boolean isSkyVisible(BlockPos position) {
        return definition.containsBlock(position.getX(), position.getY(), position.getZ()) && lights[offset(position)].visibleSky();
    }
    @Override public int getColor(BlockPos position, ColorResolver resolver) {
        var biome = biomes[offset(position)];
        if (biome == null) { throw new IllegalArgumentException("Biome tint requested outside finite world"); }
        return resolver.getColor(biome, position.getX(), position.getZ());
    }
}
