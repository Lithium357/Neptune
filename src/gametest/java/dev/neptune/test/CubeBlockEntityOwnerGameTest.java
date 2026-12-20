package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeBlockEntitySettings;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BarrelBlockEntity;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.PalettesFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Actual world lookup/dirty/save/unload ownership; menus, item transfers and ticking are separate gates. */
public final class CubeBlockEntityOwnerGameTest implements FabricClientGameTest {
    private static final BlockPos HIGH = new BlockPos(34567, 9048, -28765);
    private static final List<BlockPos> POSITIONS = List.of(HIGH, HIGH.add(1, 0, 0), new BlockPos(34567, -10952, -28765), new BlockPos(34567, -12288, -28765), new BlockPos(34567, 12287, -28765));
    private static final CubeResidency.Limits CACHE = new CubeResidency.Limits(64L * 1048576, 2L * 1048576, 64L * 1048576, 32L * 1048576, 2, 16, 64);
    private static final CubeBlockEntitySettings OWNER = new CubeBlockEntitySettings(4, 8, 32L * 1048576, 1, 1, 1200);
    private static final class Base implements CubeWorldAuthority.Source {
        final NativeCubeRepository repository;
        final Map<CubePosition, CompletableFuture<CubeResidency.Lease<NativeCubeSnapshot>>> leases = new HashMap<>();
        boolean closed;
        Base(NativeCubeRepository repository) { this.repository = repository; for (var pos : POSITIONS) { request(cube(pos)); } }
        void request(CubePosition key) { leases.computeIfAbsent(key, repository::acquire); }
        void forget(CubePosition key) { var value = leases.remove(key); require(value.isDone(), "Test support is settled"); value.join().close(); }
        @Override public Set<CubePosition> positions() { return Set.copyOf(leases.keySet()); }
        @Override public Optional<NativeCubeSnapshot> get(CubePosition key) {
            var value = leases.get(key);
            return value == null || !value.isDone() ? Optional.empty() : Optional.of(value.join().value());
        }
        @Override public void close() { for (var lease : leases.values()) { require(lease.isDone(), "Base close never blocks for IO"); lease.join().close(); } leases.clear(); closed = true; }
    }
    private static final class Fixture {
        final ServerWorld world;
        final Path directory;
        final NativeCubeRepository repository;
        final Base base;
        final NativeCubeBlockEntities owner;
        final CubeWorldAuthority authority;
        final Set<BlockPos> comparators = new HashSet<>();
        Fixture(ServerWorld world, Path directory, boolean generate) throws Exception {
            this.world = world; this.directory = directory;
            var palettes = PalettesFactory.fromRegistryManager(world.getRegistryManager());
            var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-block-entity-owner-v1");
            var snapshots = new HashMap<CubePosition, NativeCubeSnapshot>();
            if (generate) {
                for (var position : POSITIONS) {
                    var key = cube(position);
                    var previous = snapshots.get(key);
                    var section = previous == null ? new ChunkSection(new PalettedContainer<>(Blocks.STONE.getDefaultState(), palettes.blockStatesStrategy()), palettes.getBiomeContainer()) : previous.copySection();
                    var components = previous == null ? new TreeMap<Integer, NativeCubeBlockEntityData>() : new TreeMap<>(previous.blockEntities());
                    var entity = BlockEntityType.BARREL.instantiate(position, Blocks.BARREL.getDefaultState()); entity.setStack(0, new ItemStack(Items.DIAMOND, 7));
                    var data = NativeCubeBlockEntityData.capture(entity, world.getRegistryManager()); components.put(data.localIndex(), data);
                    section.setBlockState(Math.floorMod(position.getX(), 16), Math.floorMod(position.getY(), 16), Math.floorMod(position.getZ(), 16), Blocks.BARREL.getDefaultState());
                    snapshots.put(key, new NativeCubeSnapshot(key, section, components));
                }
            }
            repository = new NativeCubeRepository(directory, definition, 32L * 1048576, CACHE, palettes, key -> {
                if (!generate) { throw new AssertionError("Owner cold reopen must never regenerate"); }
                return Objects.requireNonNull(snapshots.get(key));
            }, 128, NativeCubeRepository.PayloadPolicy.BLOCK_ENTITIES_V1);
            base = new Base(repository);
            owner = new NativeCubeBlockEntities(world, repository, base, OWNER, position -> { require(comparators.size() <= 8, "Bounded test notification queue"); comparators.add(position.toImmutable()); });
            authority = new CubeWorldAuthority(world, definition, Set.of(world.getServer().getPlayerManager().getPlayerList().getFirst().getUuid()), owner);
            CubeWorldAuthority.attach(world, authority);
        }
        BarrelBlockEntity barrel(BlockPos pos) { return (BarrelBlockEntity) world.getBlockEntity(pos); }
        CompletableFuture<NativeCubeSnapshot> replaceHigh(String name, int count) throws Exception {
            var entity = BlockEntityType.BARREL.instantiate(HIGH, Blocks.BARREL.getDefaultState());
            var named = new ItemStack(Items.BARREL); named.set(net.minecraft.component.DataComponentTypes.CUSTOM_NAME, net.minecraft.text.Text.literal(name)); entity.readComponents(named);
            entity.setStack(0, new ItemStack(Items.DIAMOND, count));
            var data = NativeCubeBlockEntityData.capture(entity, world.getRegistryManager());
            var lease = base.leases.get(cube(HIGH)).join();
            return repository.replaceBlockEntities(lease, lease.value(), List.of(new NativeCubeRepository.BlockEntityEdit(Math.floorMod(HIGH.getX(),16),Math.floorMod(HIGH.getY(),16),Math.floorMod(HIGH.getZ(),16),Blocks.BARREL.getDefaultState(),data)));
        }
        int durableCount() throws Exception { return ((BarrelBlockEntity) repository.resident(cube(HIGH)).orElseThrow().blockEntities().get(index(HIGH)).instantiate(Blocks.BARREL.getDefaultState(), world.getRegistryManager())).getStack(0).getCount(); }
    }

    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeBlockEntityOwnerSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Native Block Entity Owner"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue().equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            var fixture = new AtomicReference<Fixture>();
            var previousOwner = new AtomicReference<NativeCubeBlockEntities>();
            long[] previous = {0, 0};
            var partialHeld = new java.util.concurrent.atomic.AtomicBoolean();
            var versionInjected = new java.util.concurrent.atomic.AtomicBoolean();
            game.getServer().runOnServer(server -> {
                try {
                    var root = Path.of(System.getProperty("neptune.test.project"), "build", "block-entity-owner"); Files.createDirectories(root);
                    fixture.set(new Fixture(server.getOverworld(), Files.createTempDirectory(root, "owner-"), true));
                    var factor = ExtremeHeightTest.velocityMultiplier(server.getPlayerManager().getPlayerList().getFirst());
                    require(Float.isFinite(factor) && factor > 0, "Pinned mapped movement helper executes in production");
                    NeptuneMod.LOGGER.info("MAPPED NATIVE VELOCITY HELPER PASS: intermediary method_23326 descriptor()F factor={}; full legacy height suite is separate", factor);
                    net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_WORLD_TICK.register(current -> {
                        var f = fixture.get();
                        if (current != f.world) { return; }
                        if (previousOwner.get() != f.owner) { previousOwner.set(f.owner); previous[0] = 0; previous[1] = 0; }
                        var metrics = f.owner.metrics();
                        require(metrics.restores() - previous[0] <= 1 && metrics.captures() - previous[1] <= 1, "Per-native-world-tick restore/capture budgets remain bounded");
                        previous[0] = metrics.restores(); previous[1] = metrics.captures();
                        if (metrics.restores() == 3) {
                            require(f.owner.get(cube(HIGH)).isEmpty(), "Partly restored two-entity cube is unavailable");
                            try { f.world.getBlockEntity(HIGH); throw new AssertionError("Partial cube must not expose an instance or fall back to native columns"); }
                            catch (CubePaletteView.CubeNotResidentException expected) { partialHeld.set(true); }
                            if (!versionInjected.getAndSet(true)) {
                                try { f.replaceHigh("replacement during restore", 7); }
                                catch (Exception failure) { throw new AssertionError("Replace a partially restored component version", failure); }
                            }
                        }
                    });
                } catch (Exception failure) { throw new AssertionError("Create native instance owner", failure); }
            });
            await(context, game, fixture, f -> f.owner.metrics().restores() >= 5 && POSITIONS.stream().allMatch(pos -> f.owner.get(cube(pos)).isPresent())
                && f.barrel(HIGH).getCustomName() != null && f.barrel(HIGH).getCustomName().getString().equals("replacement during restore"));
            require(partialHeld.get(), "Actual world query deferred during partial restoration");
            try { fixture.get().owner.metrics(); throw new AssertionError("Native owner access from the test thread must be rejected"); }
            catch (IllegalStateException expected) { }
            game.getServer().runOnServer(server -> {
                require(fixture.get().owner.metrics().restores() > 5, "A retired partial version was discarded and completely restored");
                NeptuneMod.LOGGER.info("CUBE BLOCK ENTITY RESTORE VERSION PASS: one restoration/capture per native world tick, partial cube unavailable, replacement during restore is rehydrated before publication, test-thread owner access rejected");
            });
            var high = new AtomicReference<BarrelBlockEntity>();
            var ticket = new AtomicReference<NativeCubeRepository.MutationTicket>();
            var ticketTick = new long[1];
            game.getServer().runOnServer(server -> {
                var f = fixture.get(); var before = CubeColumnProbe.snapshot();
                for (int repeat = 0; repeat < 200; repeat++) {
                    for (var position : POSITIONS) {
                        var entity = f.barrel(position);
                        require(entity == f.barrel(position) && entity == f.world.getChunkAsView(Math.floorDiv(position.getX(), 16), Math.floorDiv(position.getZ(), 16)).getBlockEntity(position), "Stable native world and collision-view instance identity");
                        require(entity.getPos().equals(position) && entity.getWorld() == f.world && !entity.isRemoved() && entity.getStack(0).getCount() == 7, "Full signed XYZ and live owner attachment");
                    }
                }
                var after = CubeColumnProbe.snapshot(); require(after.requests() == before.requests() && after.loaders() == before.loaders(), "3000 world/entity-view reads make no native column requests/loaders");
                high.set(f.barrel(HIGH));
                ticket.set(f.repository.reserveMutation(UUID.randomUUID(), HIGH.add(2, 0, 0), Blocks.STONE.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState()));
                ticketTick[0] = f.world.getTime();
                var dirtyBefore = CubeColumnProbe.snapshot();
                f.world.markDirty(HIGH);
                dev.neptune.test.mixin.CubeBlockEntityStaticDirtyAccess.neptune$markDirty(f.world, HIGH, Blocks.BARREL.getDefaultState());
                high.get().setStack(0, new ItemStack(Items.DIAMOND, 8));
                var dirtyAfter = CubeColumnProbe.snapshot(); require(dirtyBefore.requests() == dirtyAfter.requests() && dirtyBefore.loaders() == dirtyAfter.loaders(), "Native instance/static/world markDirty routes never enter column storage/comparators");
                require(f.comparators.equals(Set.of(HIGH)) && f.owner.metrics().dirtyEntities() == 1, "Dirty generation and explicit comparator notification retained");
                NeptuneMod.LOGGER.info("CUBE BLOCK ENTITY WORLD LOOKUP PASS: five native instances/four independent cubes, stable3000 lookups at9048/-10952/-12288/12287, zero column request/loader delta; before={} after={}", before, after);
            });
            game.getServer().runOnServer(server -> fixture.get().owner.flush());
            await(context, game, fixture, f -> f.world.getTime() >= ticketTick[0] + 20);
            game.getServer().runOnServer(server -> {
                var f = fixture.get(); require(f.owner.metrics().captures() == 0 && !f.owner.metrics().writing() && f.owner.metrics().dirtyEntities() == 1, "Inventory ownership defers before native serialization");
                NeptuneMod.LOGGER.info("CUBE BLOCK ENTITY INVENTORY FENCE PASS: dirty8 retained20 server ticks with zero captures/writes while player mutation admission is reserved");
            });
            try (var gate = CubeSkyWriteGate.arm(fixture.get().directory, cube(HIGH), false)) {
                game.getServer().runOnServer(server -> ticket.get().close());
                await(context, game, fixture, f -> gate.entered());
                var tick = new long[1];
                game.getServer().runOnServer(server -> {
                    var f = fixture.get(); high.get().setStack(0, new ItemStack(Items.DIAMOND, 9)); tick[0] = f.world.getTime();
                    try { require(f.durableCount() == 7, "Pending write retains previous immutable record"); } catch (Exception failure) { throw new AssertionError(failure); }
                });
                await(context, game, fixture, f -> f.world.getTime() >= tick[0] + 20);
                game.getServer().runOnServer(server -> {
                    var f = fixture.get(); require(f.owner.metrics().writing() && f.barrel(HIGH) == high.get() && high.get().getStack(0).getCount() == 9, "Owner ticks and newer dirty value survive real paused IO");
                    NeptuneMod.LOGGER.info("CUBE BLOCK ENTITY ASYNC OWNER PASS: physical write paused20 server ticks, native instance7->8->9, previous durable7, one in-flight save and newer dirty generation retained");
                });
            }
            await(context, game, fixture, f -> f.owner.metrics().commits() >= 2 && f.owner.metrics().dirtyEntities() == 0 && !f.owner.metrics().writing());
            game.getServer().runOnServer(server -> {
                var f = fixture.get(); require(f.barrel(HIGH) == high.get(), "Own writes preserve native instance identity");
                f.base.forget(cube(HIGH));
            });
            await(context, game, fixture, f -> high.get().isRemoved());
            game.getServer().runOnServer(server -> {
                var f = fixture.get(); require(high.get().getWorld() == null && f.repository.evict(cube(HIGH)), "Retired native instances detach and release the final repository pin"); f.base.request(cube(HIGH));
            });
            await(context, game, fixture, f -> f.owner.get(cube(HIGH)).isPresent());
            game.getServer().runOnServer(server -> { var f = fixture.get(); require(f.barrel(HIGH) != high.get() && f.barrel(HIGH).getStack(0).getCount() == 9, "Independent reload restores latest dirty generation"); high.set(f.barrel(HIGH)); });
            var replacement = new AtomicReference<CompletableFuture<NativeCubeSnapshot>>();
            game.getServer().runOnServer(server -> { try { replacement.set(fixture.get().replaceHigh("ready source replacement",9)); } catch (Exception failure) { throw new AssertionError(failure); } });
            await(context, game, fixture, f -> replacement.get().isDone() && f.owner.get(cube(HIGH)).isPresent() && f.barrel(HIGH) != high.get());
            game.getServer().runOnServer(server -> {
                var f = fixture.get(); require(high.get().isRemoved() && high.get().getWorld() == null && f.barrel(HIGH).getStack(0).getCount() == 9
                    && f.barrel(HIGH).getCustomName().getString().equals("ready source replacement"), "A changed clean component version retires and restores native instances");
                high.set(f.barrel(HIGH));
                NeptuneMod.LOGGER.info("CUBE BLOCK ENTITY SOURCE REPLACEMENT PASS: clean native instances retired/detached, applied replacement restored without stale identity or resource loss");
            });
            try (var gate = CubeSkyWriteGate.arm(fixture.get().directory, cube(HIGH), true)) {
                game.getServer().runOnServer(server -> { high.get().setStack(0, new ItemStack(Items.DIAMOND, 10)); fixture.get().owner.flush(); });
                await(context, game, fixture, f -> gate.entered());
            }
            await(context, game, fixture, f -> f.owner.failure().isPresent());
            game.getServer().runOnServer(server -> {
                var f = fixture.get();
                require(f.owner.metrics().dirtyEntities() == 1 && high.get().getStack(0).getCount() == 10 && high.get().getWorld() == f.world, "IO failure retains dirty native instance/lease");
                try { require(f.durableCount() == 9, "Failed write preserves previous native record"); } catch (Exception failure) { throw new AssertionError(failure); }
                try { f.authority.close(); throw new AssertionError("Dirty source must refuse detach"); } catch (IllegalStateException expected) { }
                require(CubeWorldAuthority.of(f.world) == f.authority && !f.base.closed && f.repository.residencyMetrics().activeLeases() > 0, "Failed authority close retains world binding and source ownership");
                f.owner.retry();
                NeptuneMod.LOGGER.info("CUBE BLOCK ENTITY FAILED SAVE/CLOSE PASS: previous durable9 retained, dirty10/pins/world authority retained, explicit retry drains the same ownership");
            });
            await(context, game, fixture, f -> f.owner.metrics().drained());
            var directory = fixture.get().directory;
            game.getServer().runOnServer(server -> {
                var f = fixture.get(); f.authority.close(); require(f.base.closed && high.get().isRemoved() && high.get().getWorld() == null && CubeWorldAuthority.of(f.world) == null, "Successful drain detaches all native ownership");
                require(f.repository.residencyMetrics().activeLeases() == 0, "Both private and base leases drain");
                try { f.repository.close(); fixture.set(new Fixture(server.getOverworld(), directory, false)); } catch (Exception failure) { throw new AssertionError(failure); }
            });
            await(context, game, fixture, f -> POSITIONS.stream().allMatch(pos -> f.owner.get(cube(pos)).isPresent()));
            game.getServer().runOnServer(server -> {
                var f = fixture.get(); require(f.barrel(HIGH).getStack(0).getCount() == 10 && f.repository.generatedCubes() == 0 && f.repository.diskLoads() == 4, "Cold native world lookup restores10 from four exact records without regeneration");
                require(f.barrel(HIGH).getCustomName().getString().equals("ready source replacement"), "Owned dirty saves preserve the source's native name");
                for (var position : POSITIONS) { if (!position.equals(HIGH)) { require(f.barrel(position).getStack(0).getCount() == 7, "Unchanged native inventories survive other instance writes"); } }
                NeptuneMod.LOGGER.info("CUBE BLOCK ENTITY COLD REOPEN PASS: diamond10, four disk cubes/zero regeneration, instance lifecycle={}", f.owner.metrics()); f.owner.drain();
            });
            await(context, game, fixture, f -> f.owner.metrics().drained());
            game.getServer().runOnServer(server -> {
                var f = fixture.get(); f.authority.close();
                try { f.repository.close(); } catch (Exception failure) { throw new AssertionError(failure); }
                NeptuneMod.LOGGER.info("CUBE BLOCK ENTITY OWNER PASS: native world/collision lookup, owner-only restoration, generation-preserving async dirty saves, unload/reload, failed close ownership, retry/drain and cold reopen; no menu/player-transfer/ticking/client-render acceptance");
            });
        }
    }
    private static void await(ClientGameTestContext context, TestSingleplayerContext game, AtomicReference<Fixture> fixture, Predicate<Fixture> ready) {
        var done = new boolean[1];
        for (int tick = 0; tick < 600; tick++) {
            game.getServer().runOnServer(server -> done[0] = ready.test(fixture.get()));
            if (done[0]) { return; }
            context.waitTicks(1);
        }
        throw new AssertionError("Native block-entity owner condition timed out");
    }
    private static CubePosition cube(BlockPos pos) { return CubePosition.fromBlock(pos.getX(), pos.getY(), pos.getZ()); }
    private static int index(BlockPos pos) { return CubePosition.localIndex(Math.floorMod(pos.getX(), 16), Math.floorMod(pos.getY(), 16), Math.floorMod(pos.getZ(), 16)); }
    private static void require(boolean valid, String message) { if (!valid) { throw new AssertionError(message); } }
}
