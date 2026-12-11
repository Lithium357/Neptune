package dev.neptune.world;

import dev.neptune.vegetation.WriteOwnership;
import dev.neptune.mixin.RegionContextAccess;
import net.minecraft.block.BlockState;
import net.minecraft.block.Block;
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
    private Map<Long, Integer> skyCeilings = new HashMap<>();
    private java.util.function.Function<BlockPos, BlockState> projectedState;
    private Map<Long, Integer> projectedTops;
    private final Random random;
    private static final boolean TRACE_VINES = Boolean.getBoolean("neptune.test.traceVines");
    private String featureName;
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
    void beginFeature(net.minecraft.world.gen.feature.PlacedFeature feature) {
        if (TRACE_VINES) { featureName = String.valueOf(source.getRegistryManager().getOrThrow(net.minecraft.registry.RegistryKeys.PLACED_FEATURE).getId(feature)); }
    }
    @Override public BlockState getBlockState(BlockPos pos) {
        if (protectedStructure(pos)) { return Blocks.STRUCTURE_VOID.getDefaultState(); }
        if (projectedState != null) { return projectedState.apply(pos); }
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
        if (state.isOf(Blocks.VINE) || state.isAir()) {
            var priorState = getBlockState(pos);
            if (state.isOf(Blocks.VINE)) {
                if (priorState.isOf(Blocks.VINE)) { state = VineConnections.merge(priorState, state); }
                state = VineConnections.attach(state, this, pos);
            } else if (priorState.isOf(Blocks.VINE)) {
                var attached = VineConnections.attach(priorState, this, pos);
                if (attached.canPlaceAt(this, pos)) { state = attached; }
            }
        }
        if (TRACE_VINES) {
            var prior = getBlockState(pos);
            if (state.isOf(Blocks.VINE) && !state.canPlaceAt(this, pos)
                || state.isAir() && (prior.isOf(Blocks.VINE) || prior.isIn(BlockTags.LEAVES) || prior.isIn(BlockTags.LOGS))) {
                dev.neptune.NeptuneMod.LOGGER.info("NATIVE VINE TRACE: owner={} feature={} pos={} prior={} proposed={} above={} north={} east={} south={} west={}",
                    getCenterPos(), featureName, pos, prior, state, getBlockState(pos.up()), getBlockState(pos.north()),
                    getBlockState(pos.east()), getBlockState(pos.south()), getBlockState(pos.west()));
            }
        }
        var key = pos.toImmutable();
        var previous = writes.put(key, new Write(state, flags, depth));
        if (previous == null || previous.state().getBlock() != state.getBlock()) { blockEntities.remove(key); }
        long column = (long) pos.getX() << 32 ^ (pos.getZ() & 0xffffffffL);
        highestWrite.merge(column, pos.getY(), Math::max);
        skyCeilings.remove(column);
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
        y = Math.min(getTopYInclusive(), Math.max(y, (projectedTops == null ? highestWrite : projectedTops).getOrDefault(key, getBottomY())));
        var pos = new BlockPos.Mutable(x, y, z);
        while (y >= getBottomY() && !type.getBlockPredicate().test(getBlockState(pos.setY(y)))) { y--; }
        return y + 1;
    }
    @Override public int getLightLevel(LightType type, BlockPos pos) {
        if (type != LightType.SKY) { return 0; }
        return dev.neptune.lighting.ReferenceSkyLight.sample(pos.getX(), pos.getY(), pos.getZ(), getBottomY(), getTopYInclusive() + 1,
            (x, y, z) -> getBlockState(new BlockPos(x, y, z)).getOpacity(), this::skyCeiling);
    }
    private int skyCeiling(int x, int z) {
        long key = (long) x << 32 ^ (z & 0xffffffffL);
        return skyCeilings.computeIfAbsent(key, ignored -> {
            int y = getTopY(Heightmap.Type.WORLD_SURFACE, x, z) - 1;
            var position = new BlockPos.Mutable(x, y, z);
            while (y >= getBottomY() && getBlockState(position.setY(y)).getOpacity() == 0) { y--; }
            return y + 1;
        });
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
                var priorOwnership = chunk.getAttachedOrCreate(VegetationOwnership.TYPE, WriteOwnership::new);
                var catalog = chunk.getAttachedOrCreate(VegetationOwnership.CANDIDATES,
                    () -> new NativeVegetationCandidates(generator.model().maximumVegetationWrites));
                int dx = getCenterPos().x - chunk.getPos().x, dz = getCenterPos().z - chunk.getPos().z;
                if (Math.abs(dx) > 1 || Math.abs(dz) > 1) { throw new IllegalStateException("Vegetation write escaped its native neighborhood"); }
                int owner = (dz + 1) * 3 + dx + 1;
                var additions = new java.util.ArrayList<dev.neptune.vegetation.AtomicVegetationCandidates.Candidate<NativeVegetationCandidates.NativeWrite>>();
                group.forEach((pos, write) -> additions.add(new dev.neptune.vegetation.AtomicVegetationCandidates.Candidate<>(
                    localPosition(pos), rank(write.state()), owner, new NativeVegetationCandidates.NativeWrite(write.state(), write.flags(), write.depth()))));
                catalog.addAll(additions);
                var planningSkyCeilings = skyCeilings;
                // Only the most recent immutable projection is cached; a resolver retry replaces it.
                var validationCache = new Object() {
                    Map<Integer, dev.neptune.vegetation.AtomicVegetationCandidates.Candidate<NativeVegetationCandidates.NativeWrite>> projected;
                    Map<Long, Integer> tops;
                    final Map<Long, Integer> ceilings = new HashMap<>();
                };
                var resolved = catalog.resolve((pair, projected) -> {
                    if (validationCache.projected != projected) {
                        validationCache.projected = projected;
                        validationCache.tops = new HashMap<>();
                        validationCache.ceilings.clear();
                        projected.forEach((position, candidate) -> {
                            var pos = globalPosition(chunk, position);
                            long column = (long) pos.getX() << 32 ^ (pos.getZ() & 0xffffffffL);
                            validationCache.tops.merge(column, pos.getY(), Math::max);
                        });
                    }
                    projectedTops = validationCache.tops;
                    skyCeilings = validationCache.ceilings;
                    projectedState = pos -> {
                        if (pos.getX() >> 4 == chunk.getPos().x && pos.getZ() >> 4 == chunk.getPos().z
                            && pos.getY() >= getBottomY() && pos.getY() <= getTopYInclusive()) {
                            var candidate = projected.get(localPosition(pos));
                            if (candidate != null) { return candidate.state().state(); }
                        }
                        return generator.referenceBlockState(pos.getX(), pos.getY(), pos.getZ());
                    };
                    try {
                        return pair.stream().allMatch(member -> member.state().state().canPlaceAt(this, globalPosition(chunk, member.position())));
                    } finally {
                        projectedState = null; projectedTops = null; skyCeilings = planningSkyCeilings;
                    }
                });
                var mergedVines = new HashMap<Integer, BlockState>();
                for (var candidate : catalog.snapshot()) {
                    if (candidate.state().state().isOf(Blocks.VINE)) {
                        mergedVines.merge(candidate.position(), candidate.state().state(), VineConnections::merge);
                    }
                }
                var ownership = new WriteOwnership();
                for (int position : catalog.positions()) {
                    var pos = globalPosition(chunk, position);
                    var winner = resolved.get(position);
                    var state = winner == null ? generator.referenceBlockState(pos.getX(), pos.getY(), pos.getZ()) : winner.state().state();
                    if (state.isOf(Blocks.VINE)) { state = mergedVines.get(position); }
                    int flags = winner == null ? Block.NOTIFY_LISTENERS | Block.FORCE_STATE : winner.state().flags();
                    int depth = winner == null ? 512 : winner.state().depth();
                    if (winner != null) { ownership.accept(position, winner.rank(), winner.owner()); }
                    var current = chunk.getBlockState(pos);
                    // Bee nests are rank4 singletons: add-only catalogs cannot revive a hidden nest owner.
                    var blockEntity = winner != null && winner.owner() == owner
                        && (priorOwnership.priorityAt(position) != winner.priority() || !current.equals(state)) ? blockEntities.get(pos) : null;
                    if (!current.equals(state)) { source.setBlockState(pos, state, flags, depth); }
                    if (blockEntity != null) { chunk.setBlockEntity(blockEntity); }
                    if (!current.equals(state) || blockEntity != null) { changed.add(pos); }
                }
                chunk.setAttached(VegetationOwnership.TYPE, ownership);
                chunk.markNeedsSaving();
            }
            LoadedChunkUpdates.publish(source.toServerWorld(), chunk, changed);
        }
        VineConnections.generated(source);
    }
    private int localPosition(BlockPos pos) {
        return (pos.getY() - getBottomY()) * 256 + (pos.getZ() & 15) * 16 + (pos.getX() & 15);
    }
    private BlockPos globalPosition(Chunk chunk, int position) {
        return new BlockPos(chunk.getPos().getStartX() + (position & 15), getBottomY() + position / 256,
            chunk.getPos().getStartZ() + ((position / 16) & 15));
    }
    private static int rank(BlockState state) {
        if (state.isAir()) { return 0; }
        if (state.isIn(BlockTags.LOGS) || state.isOf(Blocks.BEE_NEST) || state.isOf(Blocks.MANGROVE_ROOTS) || state.isOf(Blocks.MUDDY_MANGROVE_ROOTS)) { return 4; }
        if (state.isIn(BlockTags.LEAVES)) { return 3; }
        return state.isOf(Blocks.VINE) ? 2 : 1;
    }
}
