package dev.neptune.world.cubic;

import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeReadinessWindow;
import dev.neptune.cubic.CubeWorldDefinition;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** Explicit bounded authority domain for independently pinned cube data; no native column allocation. */
public final class CubeWorldAuthority implements AutoCloseable {
    public interface Source extends AutoCloseable {
        Optional<NativeCubeSnapshot> get(CubePosition position);
        default void tick() { }
        default void updated(NativeCubeSnapshot snapshot) { }
        default BlockEntity blockEntity(BlockPos position) { throw new UnsupportedOperationException("Source has no native block-entity instance owner"); }
        default boolean blockEntityDirty(BlockEntity entity) { return false; }
        default Set<CubePosition> positions() { throw new UnsupportedOperationException("Source does not advertise dynamic cube ownership"); }
        @Override void close();
    }
    public record Metrics(long blockReads, long fluidReads, long collisionViews, long readinessChecks, long blockedMoves, long networkHolds, long voidQueries) { }
    private static final List<WeakReference<World>> attached = new ArrayList<>();
    private final CubeWorldDefinition definition;
    private final World owner;
    private final Thread ownerThread = Thread.currentThread();
    private final CubePosition minimum, maximum;
    private final Set<UUID> actors;
    private final Source source;
    private final CubePaletteView palette;
    private final BlockView collision;
    private final Box domain;
    private final boolean followsSource;
    private volatile dev.neptune.cubic.CubeAuthorityDomain owned;
    private final AtomicLong blockReads = new AtomicLong(), fluidReads = new AtomicLong(), collisionViews = new AtomicLong(),
        readinessChecks = new AtomicLong(), blockedMoves = new AtomicLong(), networkHolds = new AtomicLong(), voidQueries = new AtomicLong();
    private volatile boolean closed;

    public static void initialize() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> { for (var world : server.getWorlds()) { detach(world); } });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_WORLD_TICK.register(world -> {
            tick(world);
        });
    }
    public CubeWorldAuthority(World world, CubeWorldDefinition definition, CubePosition minimum, CubePosition maximum, Set<UUID> actors, Source source) {
        this(world, definition, minimum, maximum, actors, source, false);
    }
    public CubeWorldAuthority(World world, CubeWorldDefinition definition, Set<UUID> actors, Source source) {
        this(world, definition, CubePosition.fromBlock(-definition.width() / 2, definition.minimumY(), -definition.length() / 2),
            CubePosition.fromBlock(-definition.width() / 2 + definition.width() - 1, definition.maxYInclusive(), -definition.length() / 2 + definition.length() - 1), actors, source, true);
    }
    private CubeWorldAuthority(World world, CubeWorldDefinition definition, CubePosition minimum, CubePosition maximum, Set<UUID> actors, Source source, boolean followsSource) {
        if (!world.getRegistryKey().equals(World.OVERWORLD) || !definition.contains(minimum) || !definition.contains(maximum)
            || minimum.x() > maximum.x() || minimum.y() > maximum.y() || minimum.z() > maximum.z() || actors.isEmpty()) {
            throw new IllegalArgumentException("Invalid explicit Overworld cube authority domain");
        }
        this.owner = world; this.definition = definition; this.minimum = minimum; this.maximum = maximum; this.actors = Set.copyOf(actors);
        this.source = java.util.Objects.requireNonNull(source); palette = new CubePaletteView(definition, source::get);
        this.followsSource = followsSource;
        refreshDomain();
        domain = new Box(minimum.minBlockX(), minimum.minBlockY(), minimum.minBlockZ(), (double) maximum.minBlockX() + 16, (double) maximum.minBlockY() + 16, (double) maximum.minBlockZ() + 16);
        collision = new BlockView() {
            @Override public BlockState getBlockState(BlockPos position) { return contains(position) ? palette.getBlockState(position) : world.getBlockState(position); }
            @Override public FluidState getFluidState(BlockPos position) { return contains(position) ? palette.getFluidState(position) : world.getFluidState(position); }
            @Override public BlockEntity getBlockEntity(BlockPos position) { return contains(position) ? blockEntity(position) : world.getBlockEntity(position); }
            @Override public int getBottomY() { return definition.minimumY(); }
            @Override public int getHeight() { return definition.height(); }
        };
    }
    private void refreshDomain() {
        if (!followsSource) { return; }
        var next = new dev.neptune.cubic.CubeAuthorityDomain(source.positions(), 65536);
        if (next.positions().stream().anyMatch(position -> !definition.contains(position))) { throw new IllegalArgumentException("Authority ownership escaped its dataset bounds"); }
        owned = next;
    }
    public static void tick(World world) {
        var authority = of(world);
        if (authority != null) { authority.checkOwner(); authority.source.tick(); authority.refreshDomain(); }
    }
    public static void refresh(World world) {
        var authority = of(world);
        if (authority != null) { authority.checkOwner(); authority.refreshDomain(); }
    }
    public static CubeWorldAuthority of(World world) { return ((CubeAuthorityAccess) world).neptune$cubeAuthority(); }
    public static void attach(World world, CubeWorldAuthority authority) {
        authority.checkOwner();
        if (world != authority.owner || !world.getRegistryKey().equals(World.OVERWORLD) || authority.closed) { throw new IllegalArgumentException("Authority only attaches to its active Overworld"); }
        if (of(world) != null) { throw new IllegalStateException("World already has cube authority"); }
        ((CubeAuthorityAccess) world).neptune$cubeAuthority(authority);
        synchronized (attached) { attached.removeIf(reference -> reference.get() == null); attached.add(new WeakReference<>(world)); }
    }
    public static void detach(World world) {
        var authority = of(world);
        if (authority != null) { authority.close(); }
        synchronized (attached) { attached.removeIf(reference -> reference.get() == null || reference.get() == world); }
    }
    public static void detachClientWorldsExcept(World current) {
        List<World> previous = new ArrayList<>();
        synchronized (attached) {
            attached.removeIf(reference -> reference.get() == null);
            for (var reference : attached) { var world = reference.get(); if (world != null && world.isClient() && world != current) { previous.add(world); } }
        }
        for (var world : previous) { detach(world); }
    }
    public CubeWorldDefinition definition() { return definition; }
    public boolean contains(BlockPos position) { return contains(CubePosition.fromBlock(position.getX(), position.getY(), position.getZ())); }
    private boolean contains(CubePosition key) {
        if (followsSource) { return owned.contains(key); }
        return key.x() >= minimum.x() && key.x() <= maximum.x() && key.y() >= minimum.y() && key.y() <= maximum.y() && key.z() >= minimum.z() && key.z() <= maximum.z();
    }
    public boolean intersectsColumn(int x, int z) { return followsSource ? owned.intersectsColumn(x, z) : x >= minimum.x() && x <= maximum.x() && z >= minimum.z() && z <= maximum.z(); }
    public boolean participates(Entity entity) { return !closed && (actors.contains(entity.getUuid()) || entity instanceof net.minecraft.entity.ItemEntity && entity.getEntityWorld() == owner); }
    public boolean touches(Box box, Vec3d movement) {
        return followsSource ? owned.touches(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, movement.x, movement.y, movement.z)
            : box.stretch(movement).intersects(domain);
    }
    public BlockState block(BlockPos position) { blockReads.incrementAndGet(); return palette.getBlockState(position); }
    public FluidState fluid(BlockPos position) { fluidReads.incrementAndGet(); return palette.getFluidState(position); }
    public BlockEntity blockEntity(BlockPos position) {
        if (!palette.getBlockState(position).hasBlockEntity()) { return null; }
        checkOwner();
        return source.blockEntity(position);
    }
    public boolean blockEntityDirty(BlockEntity entity) {
        if (!contains(entity.getPos())) { return false; }
        checkOwner();
        return source.blockEntityDirty(entity);
    }
    public boolean blockEntityDirty(BlockPos position) {
        if (!contains(position)) { return false; }
        checkOwner();
        var entity = blockEntity(position);
        return entity != null && source.blockEntityDirty(entity);
    }
    public BlockView collisionView() { collisionViews.incrementAndGet(); return collision; }
    public boolean ready(Box box, Vec3d movement, double stepHeight) {
        readinessChecks.incrementAndGet();
        var required = CubeReadinessWindow.required(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, movement.x, movement.y, movement.z, stepHeight, 512);
        if (required.isEmpty()) { return false; }
        for (var key : required.get()) {
            if (definition.contains(key) && (!contains(key) || source.get(key).isEmpty())) { return false; }
        }
        return true;
    }
    public void blockedMove() { blockedMoves.incrementAndGet(); }
    public void networkHold() { networkHolds.incrementAndGet(); }
    public int voidBottom() { voidQueries.incrementAndGet(); return definition.minimumY(); }
    public void updated(NativeCubeSnapshot snapshot, CubeWorldDefinition dataset) {
        if (definition.equals(dataset) && contains(snapshot.position())) { source.updated(snapshot); }
    }
    public Metrics metrics() { return new Metrics(blockReads.get(), fluidReads.get(), collisionViews.get(), readinessChecks.get(), blockedMoves.get(), networkHolds.get(), voidQueries.get()); }
    private void checkOwner() {
        if (Thread.currentThread() != ownerThread) { throw new IllegalStateException("Cube authority lifecycle belongs to its world owner thread"); }
    }
    @Override public void close() {
        checkOwner();
        if (!closed) {
            source.close();
            closed = true;
            if (of(owner) == this) {
                ((CubeAuthorityAccess) owner).neptune$cubeAuthority(null);
                synchronized (attached) { attached.removeIf(reference -> reference.get() == null || reference.get() == owner); }
            }
        }
    }
}
