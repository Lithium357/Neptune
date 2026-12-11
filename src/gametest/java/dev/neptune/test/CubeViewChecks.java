package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.world.cubic.CubePaletteView;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.minecraft.block.Blocks;
import net.minecraft.block.ShapeContext;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettesFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual native BlockView/shape/raycast/fluid queries; not player physics or gameplay-world integration. */
public final class CubeViewChecks {
    private CubeViewChecks() { }

    public static void verify(PalettesFactory palettes) {
        long started = System.nanoTime();
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-cube-view-diagnostic-v1");
        var sections = new HashMap<CubePosition, ChunkSection>();
        var high = new BlockPos(-17, 9048, -1);
        var low = new BlockPos(-17, -10952, -1);
        var negativeBoundary = new BlockPos(-16, 9048, -1);
        var chest = new BlockPos(-18, 9048, -1);
        int baseY = CubePosition.fromBlock(3, 9048, 4).minBlockY();
        var waterPosition = new BlockPos(3, baseY + 15, 4);
        var aboveWater = waterPosition.up();
        set(sections, palettes, high, Blocks.STONE.getDefaultState());
        set(sections, palettes, low, Blocks.OAK_SLAB.getDefaultState());
        set(sections, palettes, negativeBoundary, Blocks.DIRT.getDefaultState());
        set(sections, palettes, chest, Blocks.CHEST.getDefaultState());
        set(sections, palettes, waterPosition, Blocks.WATER.getDefaultState());
        set(sections, palettes, aboveWater, Blocks.WATER.getDefaultState());
        var resident = new HashMap<CubePosition, NativeCubeSnapshot>();
        sections.forEach((position, section) -> resident.put(position, new NativeCubeSnapshot(position, section)));
        int initialCubeCount = resident.size();
        var lookups = new AtomicInteger();
        var view = new CubePaletteView(definition, position -> {
            lookups.incrementAndGet();
            return Optional.ofNullable(resident.get(position));
        });
        require(view.getBottomY() == -12288 && view.getHeight() == 24576, "View exposes its independent definition bounds");
        int before = lookups.get();
        require(view.getBlockState(high).isOf(Blocks.STONE) && lookups.get() == before + 1, "One resident lookup reads full-int positive target");
        before = lookups.get();
        require(view.getBlockState(low).isOf(Blocks.OAK_SLAB) && lookups.get() == before + 1, "One resident lookup reads distinct negative target");
        require(CubePosition.fromBlock(-17, 9048, -1).x() == -2 && Math.floorMod(-17, 16) == 15
            && Math.floorMod(-1, 16) == 15, "Negative local coordinates use floor division/modulo");
        require(view.getBlockState(negativeBoundary).isOf(Blocks.DIRT), "Negative X sixteen-block boundary addresses the adjacent cube");
        require(!CubePosition.fromBlock(high.getX(), high.getY(), high.getZ()).equals(CubePosition.fromBlock(low.getX(), low.getY(), low.getZ())),
            "High and low native queries retain independent Y identities");
        checkShapeAndRaycast(view, high, 1.0);
        checkShapeAndRaycast(view, low, 0.5);

        before = lookups.get();
        var water = view.getFluidState(waterPosition);
        require(lookups.get() == before + 1, "FluidState lookup reads exactly one resident cube");
        before = lookups.get();
        require(close(water.getHeight(view, waterPosition), 1.0) && lookups.get() == before + 1,
            "Actual native water height reads the independently resident upper cube across its16-block boundary");
        var upperKey = CubePosition.fromBlock(aboveWater.getX(), aboveWater.getY(), aboveWater.getZ());
        var removed = resident.remove(upperKey);
        before = lookups.get();
        missing(() -> water.getHeight(view, waterPosition), upperKey, "Native fluid query exposes missing upper cube");
        require(lookups.get() == before + 1 && resident.size() == initialCubeCount - 1, "Missing native neighbor never implicitly loads or inserts a cube");
        var airAbove = removed.copySection();
        airAbove.setBlockState(Math.floorMod(aboveWater.getX(), 16), Math.floorMod(aboveWater.getY(), 16), Math.floorMod(aboveWater.getZ(), 16), Blocks.AIR.getDefaultState());
        resident.put(upperKey, new NativeCubeSnapshot(upperKey, airAbove));
        float ownHeight = water.getHeight();
        require(ownHeight < 1.0f && close(water.getHeight(view, waterPosition), ownHeight),
            "Native water falls back to its own height when independently replaced upper palette contains air");

        require(view.getBlockEntity(high) == null, "Non-block-entity state has no fabricated entity contents");
        try {
            view.getBlockEntity(chest);
            throw new AssertionError("Palette-only block entity query must reject missing contents");
        } catch (UnsupportedOperationException expected) { }
        var absent = new BlockPos(80, 9048, 80);
        before = lookups.get();
        missing(() -> view.getBlockState(absent), CubePosition.fromBlock(80, 9048, 80), "In-bounds absent cube is not air");
        require(lookups.get() == before + 1, "Missing block query performs one resident-only lookup");
        missing(() -> view.getBlockEntity(absent), CubePosition.fromBlock(80, 9048, 80), "Missing block-entity lookup is not silently null");

        before = lookups.get();
        for (var outside : new BlockPos[]{new BlockPos(0, -12289, 0), new BlockPos(0, 12288, 0),
            new BlockPos(-125001, 9048, 0), new BlockPos(125000, 9048, 0), new BlockPos(0, 9048, -125001), new BlockPos(0, 9048, 125000)}) {
            require(view.getBlockState(outside).isOf(Blocks.VOID_AIR), "Outside the explicit definition is VOID_AIR at " + outside);
        }
        require(lookups.get() == before, "Outside-definition queries do not call resident lookup");
        for (var inside : new BlockPos[]{new BlockPos(0, -12288, 0), new BlockPos(0, 12287, 0),
            new BlockPos(-125000, 9048, 0), new BlockPos(124999, 9048, 0)}) {
            missing(() -> view.getBlockState(inside), CubePosition.fromBlock(inside.getX(), inside.getY(), inside.getZ()), "Inside boundary still requires residency");
        }
        var highKey = CubePosition.fromBlock(high.getX(), high.getY(), high.getZ());
        var wrongView = new CubePaletteView(definition, ignored -> Optional.of(resident.get(highKey)));
        try {
            wrongView.getBlockState(low);
            throw new AssertionError("Resident lookup must not substitute a snapshot with a different cube key");
        } catch (IllegalStateException expected) { }
        require(resident.size() == initialCubeCount, "Native query slice never inserts hidden column/cube data");
        NeptuneMod.LOGGER.info("NATIVE CUBE VIEW PASS: residentCubes={}, callbackQueries={}, shape/raycastY9048/-10952, negative/boundary coordinates, native water fullHeight=1/ownHeight={}, explicit missing-residency and block-entity rejection, elapsedMilliseconds={}; nativeAPIquery slice only, no player/world physics claim",
            resident.size(), lookups.get(), ownHeight, (System.nanoTime() - started) / 1e6);
    }

    private static void checkShapeAndRaycast(CubePaletteView view, BlockPos position, double height) {
        var shape = view.getBlockState(position).getCollisionShape(view, position, ShapeContext.absent());
        require(!shape.isEmpty() && close(shape.getBoundingBox().getLengthY(), height), "Actual native collision shape height at " + position);
        var start = new Vec3d(position.getX() + 0.5, position.getY() + 2.5, position.getZ() + 0.5);
        var end = new Vec3d(position.getX() + 0.5, position.getY() - 0.5, position.getZ() + 0.5);
        var hit = view.raycast(new RaycastContext(start, end, RaycastContext.ShapeType.COLLIDER,
            RaycastContext.FluidHandling.NONE, ShapeContext.absent()));
        require(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(position) && hit.getSide() == Direction.UP,
            "Actual native BlockView raycast hits the correct independent high/low cube position");
        require(close(hit.getPos().getY(), position.getY() + height), "Native raycast uses the actual block collision surface");
    }

    private static void set(Map<CubePosition, ChunkSection> sections, PalettesFactory palettes, BlockPos position, net.minecraft.block.BlockState state) {
        var key = CubePosition.fromBlock(position.getX(), position.getY(), position.getZ());
        sections.computeIfAbsent(key, ignored -> new ChunkSection(palettes)).setBlockState(Math.floorMod(position.getX(), 16),
            Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16), state);
    }
    private static void missing(Runnable action, CubePosition expected, String message) {
        try { action.run(); }
        catch (CubePaletteView.CubeNotResidentException missing) {
            require(missing.position().equals(expected), "Missing-residency exception identifies the precise cube");
            return;
        }
        throw new AssertionError(message);
    }
    private static boolean close(double first, double second) { return Math.abs(first - second) < 0.000001; }
    private static void require(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }
}
