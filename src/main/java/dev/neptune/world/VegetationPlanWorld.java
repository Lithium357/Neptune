package dev.neptune.world;

import dev.neptune.vegetation.WriteOwnership;
import dev.neptune.mixin.RegionContextAccess;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockEntityProvider;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.fluid.FluidState;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.Heightmap;
import net.minecraft.world.LightType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/** A native vegetation pass reads terrain plus its own writes, never another owner's decoration. */
final class VegetationPlanWorld extends ChunkRegion {
    private record Write(BlockState state, int flags, int depth) { }
    private final ChunkRegion source;
    private final NeptuneChunkGenerator generator;
    private final Map<BlockPos, Write> writes = new HashMap<>();
    private final Map<BlockPos, BlockEntity> blockEntities = new HashMap<>();
    private final Map<Long, Integer> highestWrite = new HashMap<>();
    private final Random random;
    private final java.util.Set<net.minecraft.util.math.BlockBox> structures = new java.util.HashSet<>();

    VegetationPlanWorld(ChunkRegion source, NeptuneChunkGenerator generator, Chunk center) {
        super(source.toServerWorld(), ((RegionContextAccess) source).neptune$getChunks(),
            ((RegionContextAccess) source).neptune$getGenerationStep(), center);
        this.source = source; this.generator = generator;
        random = Random.create(source.getSeed() ^ center.getPos().toLong());
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                var target = source.getChunk(center.getPos().x + dx, center.getPos().z + dz);
                target.getStructureReferences().forEach((structure, references) -> {
                    for (long reference : references) {
                        var origin = new ChunkPos(reference);
                        var context = (RegionContextAccess) source;
                        var dependencies = context.neptune$getGenerationStep().directDependencies();
                        int distance = center.getPos().getChebyshevDistance(origin.x, origin.z);
                        Chunk startChunk = null;
                        if (context.neptune$getChunks().isWithinBounds(origin.x, origin.z)
                            && distance < dependencies.size()
                            && ChunkStatus.STRUCTURE_STARTS.isAtMost(dependencies.get(distance))) {
                            startChunk = context.neptune$getChunks().get(origin.x, origin.z).getUncheckedOrNull(ChunkStatus.STRUCTURE_STARTS);
                        }
                        if (startChunk != null) {
                            var start = startChunk.getStructureStart(structure);
                            if (start != null && start.hasChildren()) { structures.add(NeptuneChunkGenerator.structureProtectionBounds(start, source.toServerWorld())); }
                        } else {
                            structures.add(generator.structureBounds(source.toServerWorld(), structure, origin));
                        }
                    }
                });
            }
        }
    }
    @Override public Chunk getChunk(int x, int z) { return source.getChunk(x, z); }
    @Override public Chunk getChunk(int x, int z, ChunkStatus status, boolean create) { return source.getChunk(x, z, status, create); }
    @Override public boolean isChunkLoaded(int x, int z) { return source.isChunkLoaded(x, z); }
    @Override public boolean isValidForSetBlock(BlockPos pos) { return source.isValidForSetBlock(pos); }
    @Override public Random getRandom() { return random; }
    @Override public BlockState getBlockState(BlockPos pos) {
        if (protectedStructure(pos)) { return Blocks.STRUCTURE_VOID.getDefaultState(); }
        var write = writes.get(pos);
        return write == null ? generator.referenceBlockState(pos.getX(), pos.getY(), pos.getZ()) : write.state();
    }
    @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
    @Override public boolean testBlockState(BlockPos pos, Predicate<BlockState> predicate) { return predicate.test(getBlockState(pos)); }
    @Override public boolean testFluidState(BlockPos pos, Predicate<FluidState> predicate) { return predicate.test(getFluidState(pos)); }
    @Override public boolean setBlockState(BlockPos pos, BlockState state, int flags, int depth) {
        if (protectedStructure(pos)) { return false; }
        if (!isValidForSetBlock(pos) || pos.getY() < getBottomY() || pos.getY() > getTopYInclusive()) { return false; }
        if (writes.size() >= generator.model().maximumVegetationWrites && !writes.containsKey(pos)) { throw new IllegalStateException("Native vegetation pass exceeded configured planned-write budget " + generator.model().maximumVegetationWrites); }
        var key = pos.toImmutable();
        var previous = writes.put(key, new Write(state, flags, depth));
        if (previous == null || previous.state().getBlock() != state.getBlock()) { blockEntities.remove(key); }
        long column = (long) pos.getX() << 32 ^ (pos.getZ() & 0xffffffffL);
        highestWrite.merge(column, pos.getY(), Math::max);
        return true;
    }
    @Override public boolean removeBlock(BlockPos pos, boolean move) { return setBlockState(pos, Blocks.AIR.getDefaultState(), 3, 512); }
    @Override public boolean breakBlock(BlockPos pos, boolean drop, Entity entity, int depth) { return setBlockState(pos, Blocks.AIR.getDefaultState(), 3, depth); }
    @Override public BlockEntity getBlockEntity(BlockPos pos) {
        var state = getBlockState(pos);
        if (!(state.getBlock() instanceof BlockEntityProvider provider)) { return null; }
        return blockEntities.computeIfAbsent(pos.toImmutable(), key -> provider.createBlockEntity(key, state));
    }
    @Override public boolean spawnEntity(Entity entity) {
        throw new IllegalStateException("Native vegetation attempted direct entity spawning: " + entity.getType());
    }
    @Override public int getTopY(Heightmap.Type type, int x, int z) {
        int y = generator.getHeight(x, z, type, this, source.toServerWorld().getChunkManager().getNoiseConfig()) - 1;
        long key = (long) x << 32 ^ (z & 0xffffffffL);
        y = Math.min(getTopYInclusive(), Math.max(y, highestWrite.getOrDefault(key, getBottomY())));
        var pos = new BlockPos.Mutable(x, y, z);
        while (y >= getBottomY() && !type.getBlockPredicate().test(getBlockState(pos.setY(y)))) { y--; }
        return y + 1;
    }
    @Override public int getLightLevel(LightType type, BlockPos pos) {
        return type == LightType.SKY && pos.getY() >= getTopY(Heightmap.Type.WORLD_SURFACE, pos.getX(), pos.getZ()) ? 15 : 0;
    }
    @Override public int getBaseLightLevel(BlockPos pos, int ambientDarkness) { return Math.max(0, getLightLevel(LightType.SKY, pos) - ambientDarkness); }

    private boolean protectedStructure(BlockPos pos) {
        for (var box : structures) { if (box.contains(pos)) { return true; } }
        return false;
    }
    void commit() {
        var groups = new java.util.TreeMap<Long, Map<BlockPos, Write>>();
        writes.forEach((pos, write) -> groups.computeIfAbsent(ChunkPos.toLong(pos.getX() >> 4, pos.getZ() >> 4), ignored -> new HashMap<>()).put(pos, write));
        for (var group : groups.values()) {
            var first = group.keySet().iterator().next();
            var chunk = source.getChunk(first.getX() >> 4, first.getZ() >> 4);
            var changed = new java.util.ArrayList<BlockPos>();
            synchronized (chunk) {
                var ownership = chunk.getAttachedOrCreate(VegetationOwnership.TYPE, WriteOwnership::new);
                int dx = getCenterPos().x - chunk.getPos().x, dz = getCenterPos().z - chunk.getPos().z;
                if (Math.abs(dx) > 1 || Math.abs(dz) > 1) { throw new IllegalStateException("Vegetation write escaped its native neighborhood"); }
                int owner = (dz + 1) * 3 + dx + 1;
                for (var entry : group.entrySet()) {
                    var pos = entry.getKey(); var write = entry.getValue();
                    int position = (pos.getY() - getBottomY()) * 256 + (pos.getZ() & 15) * 16 + (pos.getX() & 15);
                    boolean accepted = ownership.accept(position, rank(write.state()), owner);
                    var current = chunk.getBlockState(pos);
                    boolean combineVines = current.isOf(Blocks.VINE) && write.state().isOf(Blocks.VINE);
                    if (accepted || combineVines) {
                        var state = write.state();
                        if (combineVines) {
                            for (var property : current.getProperties()) {
                                if (property instanceof net.minecraft.state.property.BooleanProperty face) {
                                    state = state.with(face, current.get(face) || state.get(face));
                                }
                            }
                        }
                        source.setBlockState(pos, state, write.flags(), write.depth());
                        var blockEntity = blockEntities.get(pos);
                        if (blockEntity != null) { chunk.setBlockEntity(blockEntity); }
                        if (!current.equals(state) || blockEntity != null) { changed.add(pos); }
                    }
                }
                chunk.markNeedsSaving();
            }
            LoadedChunkUpdates.publish(source.toServerWorld(), chunk, changed);
        }
    }
    private static int rank(BlockState state) {
        if (state.isAir()) { return 0; }
        if (state.isIn(BlockTags.LOGS) || state.isOf(Blocks.BEE_NEST) || state.isOf(Blocks.MANGROVE_ROOTS) || state.isOf(Blocks.MUDDY_MANGROVE_ROOTS)) { return 4; }
        if (state.isIn(BlockTags.LEAVES)) { return 3; }
        return state.isOf(Blocks.VINE) ? 2 : 1;
    }
}
