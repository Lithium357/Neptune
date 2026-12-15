package dev.neptune.client.cubic;

import dev.neptune.NeptuneMod;
import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeActorTransition;
import dev.neptune.cubic.CubeBootstrapSelection;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeRoleBudgets;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.network.cubic.ServerCubeStreams;
import dev.neptune.test.CubeBootstrapReadGate;
import dev.neptune.test.CubeSpawnTicketProbe;
import dev.neptune.world.cubic.CubeActorHolds;
import dev.neptune.world.cubic.CubeSavedBootstrap;
import dev.neptune.world.cubic.CubeWorldAuthority;
import dev.neptune.world.cubic.CubeWorldSession;
import dev.neptune.world.cubic.NativeCubeRepository;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Actual native player save/reopen, with first-tick gates and an unavailable disk cube. */
public final class CubeBootstrapGameTest implements FabricClientGameTest {
    private static final long SEED = 1313165396L;
    private static final int HIGH = 9048, LOW = -10952;
    private static final Vec3d SAVED_MOTION = new Vec3d(0.015, -0.03, 0.02);
    private static CubeWorldSession.Target target(int y) { return new CubeWorldSession.Target(8.5, y, 8.5, 37, -14); }
    private static CubeBootstrapSelection selection() {
        var profile = new CubeInterestSettings(2, 2, 256, 2, 4, 256, 8, 16);
        return new CubeBootstrapSelection(1, CubeBootstrapSelection.EXISTING_PALETTES,
            CubeWorldDefinition.proposedPrimary(SEED, "native-saved-bootstrap-disk-v1"), profile, profile,
            new CubeRoleBudgets(256, 16L * 1048576, 256, 16L * 1048576),
            new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256), 32L * 1048576, 30L * 1000000000);
    }
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeBootstrapSmoke")) { return; }
        verifyConfigurationCodec();
        verifySavedMetadata();
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        var root = new AtomicReference<Path>(); var store = new AtomicReference<NativeCubeRepository>();
        var scene = new AtomicReference<CubeWorldSession>(); var result = new AtomicReference<CompletableFuture<CubeWorldSession.Target>>();
        var preparation = new AtomicReference<dev.neptune.world.cubic.CubeSpawnPreparation>();
        var hiddenEntities = new AtomicReference<dev.neptune.world.cubic.CubeEntityStoragePins.Lease>();
        var savedEntity = new AtomicReference<java.util.UUID>();
        TestWorldSave save;
        var settings = selection();
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Native Saved Cubic Bootstrap Diagnostic"); creator.setSeed(Long.toString(SEED)); creator.setGameMode(WorldCreator.Mode.SURVIVAL);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue()
                .equals(Identifier.of("neptune", "technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            save = game.getWorldSave();
            waitReady(context, game);
            require(CubeSpawnTicketProbe.initialCount() > 0, "Unselected new world retains native spawn terrain tickets");
            game.getServer().runOnServer(server -> {
                root.set(server.getSavePath(WorldSavePath.ROOT));
                var entity = new net.minecraft.entity.decoration.ArmorStandEntity(server.getOverworld(), 8.5, 52, 8.5);
                entity.setNoGravity(true); entity.setCustomName(net.minecraft.text.Text.literal("Neptune saved entity restoration probe"));
                require(server.getOverworld().spawnEntity(entity), "Native entity restoration probe spawns before original save");
                savedEntity.set(entity.getUuid());
                try {
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                    var biome = server.getRegistryManager().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS);
                    var repository = new NativeCubeRepository(CubeBootstrapSelection.directory(root.get()), settings.definition(), settings.diskBytes(), settings.residency(), palettes,
                        position -> CubePhysicsGameTest.fixture(position, CubePosition.fromBlock(0, position.y() > 0 ? HIGH : LOW, 0), palettes, biome));
                    store.set(repository);
                    preparation.set(new dev.neptune.world.cubic.CubeSpawnPreparation(server.getOverworld(), repository, settings,
                        new Vec3d(8.5, LOW, 8.5), Math.addExact(System.nanoTime(), settings.timeoutNanos())));
                    hiddenEntities.set(dev.neptune.world.cubic.CubeEntityStoragePins.acquire(server.getOverworld(), new net.minecraft.util.math.ChunkPos(10000, 10000), 0));
                    net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(stopping -> {
                        if (stopping == server) { preparation.get().close(); hiddenEntities.get().close(); }
                    });
                } catch (IOException failure) { throw new AssertionError(failure); }
            });
            var prepared = new AtomicBoolean();
            for (int tick = 0; tick < 1200 && !prepared.get(); tick++) {
                game.getServer().runOnServer(server -> {
                    preparation.get().poll();
                    hiddenEntities.get().poll();
                    var future = preparation.get().readiness();
                    if (future.isDone()) { future.join(); prepared.set(hiddenEntities.get().ready()); }
                });
                if (!prepared.get()) { context.waitTicks(1); }
            }
            require(prepared.get(), "Independent palette preparation and native entity IO complete within their deadline");
            game.getServer().runOnServer(server -> {
                var world = server.getOverworld();
                var manager = ((dev.neptune.mixin.CubeWorldEntityManagerAccess) world).neptune$entityManager();
                var center = new net.minecraft.util.math.ChunkPos(0, 0);
                var overlap = dev.neptune.world.cubic.CubeEntityStoragePins.acquire(world, center, 0);
                preparation.get().requireReady();
                var metrics = preparation.get().metrics();
                require(metrics.requestedCubes() == 125 && metrics.preparedCubes() == 125 && metrics.entityColumns() == 49
                    && metrics.loadedEntityColumns() == 49, "Preparation owns exactly125 palettes and49 loaded native entity columns");
                preparation.get().close();
                require(overlap.ready() && dev.neptune.world.cubic.CubeEntityStoragePins.pinned(manager, center.toLong()),
                    "Overlapping entity lease survives preparation release");
                overlap.close(); overlap.close();
                require(!dev.neptune.world.cubic.CubeEntityStoragePins.pinned(manager, center.toLong())
                    && store.get().residencyMetrics().activeLeases() == 0, "Final release drains all helper pins and palette leases");
                var hiddenPosition = new net.minecraft.util.math.ChunkPos(10000, 10000);
                var entityAccess = (dev.neptune.mixin.CubeEntityManagerAccess) manager;
                require(entityAccess.neptune$trackingStatuses().get(hiddenPosition.toLong()) == net.minecraft.world.entity.EntityTrackingStatus.HIDDEN,
                    "Fresh native entity IO remains HIDDEN without admitting terrain or changing tracking status");
                var hiddenOverlap = dev.neptune.world.cubic.CubeEntityStoragePins.acquire(world, hiddenPosition, 0);
                hiddenEntities.get().close();
                require(hiddenOverlap.ready() && dev.neptune.world.cubic.CubeEntityStoragePins.pinned(manager, hiddenPosition.toLong()),
                    "Overlapping hidden ownership survives first release");
                hiddenOverlap.close();
                require(entityAccess.neptune$pendingUnloads().contains(hiddenPosition.toLong()), "Final hidden release rejoins native unload processing");
                manager.tick();
                require(!manager.isLoaded(hiddenPosition.toLong()) && !dev.neptune.world.cubic.CubeEntityStoragePins.pinned(manager, hiddenPosition.toLong()),
                    "Native hidden entity data unloads after the final lease closes");
                NeptuneMod.LOGGER.info("CUBE SPAWN PREPARATION COMPONENT PASS: {}, overlap refcount, hidden native unload and idempotent close; configuration hooks are checked separately during reopen", metrics);
                var session = new CubeWorldSession(server, server.getPlayerManager().getPlayerList().getFirst(), store.get(),
                    PalettesFactory.fromRegistryManager(server.getRegistryManager()), settings.visual(), settings.physics(), settings.roles(), settings.timeoutNanos());
                scene.set(session); result.set(session.teleport(target(LOW)));
            });
            await(context, result.get());
            awaitSettled(context, game, scene.get());
            game.getServer().runOnServer(server -> result.set(scene.get().teleport(target(HIGH))));
            await(context, result.get());
            awaitSettled(context, game, scene.get());
            freezeForSave(context, game, HIGH);
        } finally {
            if (store.get() != null) { try { store.get().close(); } catch (IOException failure) { throw new AssertionError(failure); } }
        }
        context.waitTicks(10);
        try { settings.writeNew(root.get()); } catch (IOException failure) { throw new AssertionError(failure); }

        var expected = new AtomicInteger(HIGH); var passed = new AtomicBoolean();
        var configurationPassed = new AtomicBoolean(); var configurationTicks = new AtomicInteger();
        var clientHeldTicks = new AtomicInteger(); var clientAge = new AtomicInteger(-1);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!CubeBootstrapReadGate.runtimeHeld() || client.player == null || !CubeActorHolds.held(client.player)) { return; }
            clientAge.compareAndSet(-1, client.player.age);
            require(clientAge.get() == 0 && client.player.age == clientAge.get(), "Configured local player never executes its first actor tick before readiness");
            require(!client.player.noClip && !client.player.getAbilities().invulnerable, "No bootstrap survival-ability substitution");
            clientHeldTicks.incrementAndGet();
        });
        CubeBootstrapReadGate.configurationObserver(server -> {
            if (CubeBootstrapReadGate.entered()) {
                var metrics = CubeSavedBootstrap.spawnPreparation(server).orElseThrow();
                require(CubeSavedBootstrap.configurationMetrics(server).equals(new CubeSavedBootstrap.ConfigurationMetrics(1, 1, 1, 1)),
                    "Only the exact configuration connection/task owns pre-actor support");
                require(server.getPlayerManager().getPlayerList().isEmpty() && CubeSavedBootstrap.admission(server).isEmpty(),
                    "Configuration disk wait precedes native actor construction/admission");
                require(metrics.requestedCubes() == 125 && metrics.preparedCubes() < 125 && !metrics.ready() && !metrics.closed()
                    && metrics.initialTicketBypasses() == 1 && CubeSpawnTicketProbe.initialCount() == 0 && CubeSpawnTicketProbe.refreshCount() == 0,
                    "Selected configuration waits on independent cubes without native spawn terrain tickets");
                if (configurationTicks.incrementAndGet() >= 20 && metrics.loadedEntityColumns() == 49) {
                    require(((dev.neptune.mixin.CubeWorldEntityManagerAccess) server.getOverworld()).neptune$entityManager().has(savedEntity.get()),
                        "Actual saved native entity is restored before player construction without terrain spawn tickets");
                    configurationPassed.set(true);
                    NeptuneMod.LOGGER.info("CUBE PRE-ACTOR CONFIGURATION PASS: Y={}, ownerNetworkPumps={}, preparation={}, actualNativeSpawnTickets={}/{}",
                        expected.get(), configurationTicks.get(), metrics, CubeSpawnTicketProbe.initialCount(), CubeSpawnTicketProbe.refreshCount());
                    CubeBootstrapReadGate.release();
                }
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!CubeBootstrapReadGate.runtimeHeld()) { return; }
            var admission = CubeSavedBootstrap.admission(server).orElse(null);
            if (admission == null) { return; }
            var player = server.getPlayerManager().getPlayer(admission.actor());
            require(CubeSavedBootstrap.configurationMetrics(server).equals(new CubeSavedBootstrap.ConfigurationMetrics(0, 0, 0, 1))
                && !CubeSavedBootstrap.spawnPreparation(server).orElseThrow().closed(),
                "Native connection consumes identity maps while configuration support stays pinned through runtime handoff");
            require(player != null && CubeActorHolds.held(player) && player.age == admission.age(), "Pre-world server admission prevents every actor tick");
            require(Math.abs(admission.target().y() - expected.get()) < 0.000001 && player.getY() == admission.target().y(), "Actual saved extreme position survives native join");
            require(admission.velocity().squaredDistanceTo(SAVED_MOTION) < 1e-15 && player.getVelocity().squaredDistanceTo(SAVED_MOTION) < 1e-15
                && admission.fallDistance() == 2.25 && player.fallDistance == 2.25, "Saved motion/fall state survives admission and native initial teleport");
            var metrics = admission.hold().metrics();
            if (metrics.worldTicks() >= 20 && metrics.playerTicks() >= 20 && clientHeldTicks.get() >= 20) {
                passed.set(true);
                NeptuneMod.LOGGER.info("CUBE SAVED PRE-FIRST-TICK HOLD PASS: Y={}, originalAge={}, actorAge={}, clientAge={}, clientHeldTicks={}, serverHold={}",
                    expected.get(), admission.age(), player.age, clientAge.get(), clientHeldTicks.get(), metrics);
                CubeBootstrapReadGate.releaseRuntime();
            }
        });
        for (int elevation : new int[] {HIGH, LOW}) {
            expected.set(elevation); passed.set(false); configurationPassed.set(false); configurationTicks.set(0); clientHeldTicks.set(0); clientAge.set(-1);
            CubeSpawnTicketProbe.reset();
            CubeBootstrapReadGate.arm(CubeBootstrapSelection.directory(root.get()), CubePosition.fromBlock(0, elevation, 0));
            var reopenedStore = new AtomicReference<NativeCubeRepository>();
            try (var reopened = save.open()) {
                var live = new AtomicBoolean();
                for (int tick = 0; tick < 2400 && !live.get(); tick++) {
                    reopened.getServer().runOnServer(server -> live.set(CubeSavedBootstrap.session(server).map(session -> session.phase() == CubeActorTransition.Phase.LIVE).orElse(false)));
                    if (!live.get()) { context.waitTicks(1); }
                }
                require(live.get() && passed.get() && configurationPassed.get(), "Saved extreme actor completes every pre-actor configuration/physics/native teleport/release fence");
                context.waitFor(client -> client.player.isOnGround() && Math.abs(client.player.getY() - elevation) < 0.01, 1200);
                context.runOnClient(client -> require(CubeWorldAuthority.of(client.world) != null && !CubeActorHolds.held(client.player)
                    && client.player.isAlive(), "Reopened client resumes actual survival on received cube support"));
                var entityTracked = new AtomicBoolean();
                for (int tick = 0; tick < 1200 && !entityTracked.get(); tick++) {
                    int waitedTicks = tick;
                    reopened.getServer().runOnServer(server -> {
                        var entity = server.getOverworld().getEntity(savedEntity.get());
                        if (entity != null) {
                            require(entity instanceof net.minecraft.entity.decoration.ArmorStandEntity && entity.getY() == 52
                                && entity.hasCustomName() && entity.getCustomName().getString().equals("Neptune saved entity restoration probe"),
                                "Published native entity retains exact saved type/name/position");
                            entityTracked.set(true);
                            NeptuneMod.LOGGER.info("CUBE NATIVE ENTITY TRACKING PASS: Y={}, publicationWaitTicks={}, UUID/name/position exact", elevation, waitedTicks);
                        } else if (waitedTicks == 0 || waitedTicks == 1199) {
                            var manager = ((dev.neptune.mixin.CubeWorldEntityManagerAccess) server.getOverworld()).neptune$entityManager();
                            var access = (dev.neptune.mixin.CubeEntityManagerAccess) manager;
                            NeptuneMod.LOGGER.info("CUBE NATIVE ENTITY TRACKING WAIT: Y={}, ticks={}, managerHasUUID={}, columnLoaded={}, tracking={}, pendingUnload={}",
                                elevation, waitedTicks, manager.has(savedEntity.get()), manager.isLoaded(0), access.neptune$trackingStatuses().get(0), access.neptune$pendingUnloads().contains(0));
                        }
                    });
                    if (!entityTracked.get()) { context.waitTicks(1); }
                }
                require(entityTracked.get(), "Native restored entity becomes tracked within the bounded publication wait");
                reopened.getServer().runOnServer(server -> {
                    var repository = CubeSavedBootstrap.repository(server).orElseThrow(); reopenedStore.set(repository);
                    var player = server.getPlayerManager().getPlayerList().getFirst();
                    var restoredEntity = server.getOverworld().getEntity(savedEntity.get());
                    require(restoredEntity instanceof net.minecraft.entity.decoration.ArmorStandEntity && restoredEntity.getY() == 52
                        && restoredEntity.hasCustomName() && restoredEntity.getCustomName().getString().equals("Neptune saved entity restoration probe"),
                        "Native tracked entity retains UUID/name/position after configuration ownership transfer");
                    require(repository.diskLoads() >= 1 && repository.generatedCubes() == 0 && player.isAlive(), "Bootstrap uses actual saved palette records without fixture regeneration");
                    var preparationMetrics = CubeSavedBootstrap.spawnPreparation(server).orElseThrow();
                    require(CubeSavedBootstrap.configurationMetrics(server).equals(new CubeSavedBootstrap.ConfigurationMetrics(0, 0, 0, 0)),
                        "Finished admission retains no connection/task mappings or configuration leases");
                    boolean staleTaskRejected = false;
                    try { CubeSavedBootstrap.selectedSpawn(CubeBootstrapReadGate.task(), server.getOverworld(), new Vec3d(8.5, elevation, 8.5)); }
                    catch (IllegalStateException canceled) { staleTaskRejected = true; }
                    require(staleTaskRejected && ((dev.neptune.world.cubic.CubeSavedSpawnTask) CubeBootstrapReadGate.task()).neptune$independentSpawn(),
                        "Selected task identity survives map cleanup and can never fall back to native terrain tickets");
                    require(preparationMetrics.ready() && preparationMetrics.closed() && preparationMetrics.initialTicketBypasses() == 1
                        && preparationMetrics.preservedEntityWaits() == 1 && CubeSpawnTicketProbe.initialCount() == 0 && CubeSpawnTicketProbe.refreshCount() == 0,
                        "Native entity wait is preserved, spawn terrain tickets are absent, and configuration ownership closes after runtime readiness");
                    NeptuneMod.LOGGER.info("CUBE CONFIGURATION HANDOFF PASS: Y={}, preparation={}, actualNativeSpawnTickets={}/{}", elevation,
                        preparationMetrics, CubeSpawnTicketProbe.initialCount(), CubeSpawnTicketProbe.refreshCount());
                    require(server.getOverworld().getBlockState(new net.minecraft.util.math.BlockPos(8, elevation - 1, 8)).isSolidBlock(server.getOverworld(), new net.minecraft.util.math.BlockPos(8, elevation - 1, 8)), "Native reopened World reads persisted floor");
                    NeptuneMod.LOGGER.info("CUBE SAVED NATIVE REOPEN PASS: Y={}, diskLoads={}, regenerated={}, residency={}", elevation, repository.diskLoads(), repository.generatedCubes(), repository.residencyMetrics());
                    if (elevation == HIGH) { result.set(CubeSavedBootstrap.session(server).orElseThrow().teleport(target(LOW))); }
                });
                if (elevation == HIGH) {
                    await(context, result.get());
                    var current = new AtomicReference<CubeWorldSession>();
                    reopened.getServer().runOnServer(server -> current.set(CubeSavedBootstrap.session(server).orElseThrow()));
                    awaitSettled(context, reopened, current.get()); freezeForSave(context, reopened, LOW);
                }
                else {
                    var current = new AtomicReference<CubeWorldSession>();
                    reopened.getServer().runOnServer(server -> current.set(CubeSavedBootstrap.session(server).orElseThrow()));
                    awaitSettled(context, reopened, current.get());
                }
            } finally { CubeBootstrapReadGate.release(); CubeBootstrapReadGate.releaseRuntime(); CubeBootstrapReadGate.task(null); }
            var metrics = reopenedStore.get().residencyMetrics();
            require(metrics.pendingLoads() == 0 && metrics.pendingRequests() == 0 && metrics.activeLeases() == 0 && metrics.reservedResidentBytes() == 0,
                "Saved bootstrap repository shuts down with every physical claim drained");
            context.waitTicks(10);
        }
        NeptuneMod.LOGGER.info("CUBE SAVED BOOTSTRAP PASS: actual high/low pre-actor independent cube preparation, retained entity wait, zero native spawn terrain tickets, paired first-tick holds and completed runtime handoff; other native columns remain");
    }
    private static void freezeForSave(ClientGameTestContext context, TestSingleplayerContext game, int y) {
        game.getServer().runOnServer(server -> {
            var player = server.getPlayerManager().getPlayerList().getFirst();
            player.networkHandler.requestTeleport(8.5, y, 8.5, 37, -14); player.setVelocity(SAVED_MOTION); player.fallDistance = 2.25;
            CubeActorHolds.begin(player, Long.MAX_VALUE, Long.MAX_VALUE);
        });
        context.runOnClient(client -> CubeActorHolds.begin(client.player, Long.MAX_VALUE, Long.MAX_VALUE));
        var drained = new AtomicBoolean();
        for (int tick = 0; tick < 1200 && !drained.get(); tick++) {
            game.getServer().runOnServer(server -> drained.set(ServerCubeStreams.metrics().outstandingMessages() == 0
                && ((dev.neptune.mixin.CubeTeleportStateAccess) server.getPlayerManager().getPlayerList().getFirst().networkHandler).neptune$pendingTeleport() == null));
            if (!drained.get()) { context.waitTicks(1); }
        }
        require(drained.get(), "Native teleport confirmation and terrain delivery drain before deliberate save snapshot hold");
        context.waitTicks(2);
    }
    private static void waitReady(ClientGameTestContext context, TestSingleplayerContext game) {
        var ready = new AtomicBoolean();
        for (int tick = 0; tick < 1200 && !ready.get(); tick++) {
            game.getServer().runOnServer(server -> ready.set(ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst())));
            if (!ready.get()) { context.waitTicks(1); }
        }
        require(ready.get(), "Initial runtime transport ready");
    }
    private static void await(ClientGameTestContext context, CompletableFuture<?> future) { context.waitFor(client -> future.isDone(), 2400); future.join(); }
    private static net.minecraft.nbt.NbtCompound savedMetadata(int y) {
        var tag = new net.minecraft.nbt.NbtCompound(); tag.putString("Dimension", "minecraft:overworld");
        var position = new net.minecraft.nbt.NbtList();
        for (double value : new double[] {8.5, y, 8.5}) { position.add(net.minecraft.nbt.NbtDouble.of(value)); }
        tag.put("Pos", position); return tag;
    }
    private static void verifySavedMetadata() {
        var definition = selection().definition();
        require(dev.neptune.world.cubic.CubeSavedSpawnMetadata.position(new net.minecraft.nbt.NbtCompound(), definition).isEmpty(), "New player preserves native spawn search");
        for (String dimension : new String[] {"minecraft:the_nether", "minecraft:the_end"}) {
            var tag = savedMetadata(HIGH); tag.putString("Dimension", dimension); tag.putString("Pos", "native validation remains responsible");
            require(dev.neptune.world.cubic.CubeSavedSpawnMetadata.position(tag, definition).isEmpty(), "Other dimensions preserve native preparation");
        }
        for (int y : new int[] {HIGH, LOW}) {
            var tag = savedMetadata(y); tag.put("ender_pearls", new net.minecraft.nbt.NbtList()); tag.putShort("SleepTimer", (short) 3);
            var original = tag.copy();
            require(dev.neptune.world.cubic.CubeSavedSpawnMetadata.position(tag, definition).orElseThrow().equals(new Vec3d(8.5, y, 8.5))
                && tag.equals(original) && !tag.contains("Rotation"), "Finite extreme position accepts absent rotation and waking bookkeeping without mutation");
        }
        var absentPosition = savedMetadata(HIGH); absentPosition.remove("Pos");
        require(dev.neptune.world.cubic.CubeSavedSpawnMetadata.position(absentPosition, definition).isEmpty(), "Absent saved position preserves native spawn search");
        for (String component : new String[] {"RootVehicle", "sleeping_pos", "ender_pearls", "Pos", "Rotation"}) {
            var tag = savedMetadata(HIGH); tag.put(component, new net.minecraft.nbt.NbtCompound()); rejectMetadata(tag);
        }
        var oversized = savedMetadata(HIGH); oversized.getListOrEmpty("Pos").add(net.minecraft.nbt.NbtDouble.of(4)); rejectMetadata(oversized);
        var nonfinite = savedMetadata(HIGH); nonfinite.getListOrEmpty("Pos").set(1, net.minecraft.nbt.NbtDouble.of(Double.NaN)); rejectMetadata(nonfinite);
        rejectMetadata(savedMetadata(24576));
        var nonemptyPearls = savedMetadata(HIGH); var pearls = new net.minecraft.nbt.NbtList(); pearls.add(new net.minecraft.nbt.NbtCompound()); nonemptyPearls.put("ender_pearls", pearls); rejectMetadata(nonemptyPearls);
        var invalidRotation = savedMetadata(HIGH); var angles = new net.minecraft.nbt.NbtList(); angles.add(net.minecraft.nbt.NbtFloat.of(Float.NaN)); angles.add(net.minecraft.nbt.NbtFloat.of(0)); invalidRotation.put("Rotation", angles); rejectMetadata(invalidRotation);
        NeptuneMod.LOGGER.info("CUBE SAVED METADATA PASS: native other-dimension/new-player paths, finite high/low saved coordinates, absent rotation, bounded malformed/nonfinite/out-of-range rejection and unsupported saved dependencies; NBT unchanged");
    }
    private static void rejectMetadata(net.minecraft.nbt.NbtCompound tag) {
        var original = tag.copy(); boolean rejected = false;
        try { dev.neptune.world.cubic.CubeSavedSpawnMetadata.position(tag, selection().definition()); }
        catch (IllegalStateException expected) { rejected = true; }
        require(rejected && tag.equals(original), "Unsupported saved metadata is rejected without mutation");
    }
    private static void verifyConfigurationCodec() {
        var value = new dev.neptune.network.cubic.CubeBootstrapPayload(19, java.util.UUID.fromString("442aa988-75da-4056-a702-94e2d449f7d0"), selection().definition());
        var buffer = new net.minecraft.network.PacketByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            dev.neptune.network.cubic.CubeBootstrapPayload.CODEC.encode(buffer, value);
            require(value.equals(dev.neptune.network.cubic.CubeBootstrapPayload.CODEC.decode(buffer)) && !buffer.isReadable(), "Exact registry-independent configuration identity/definition codec");
            buffer.clear(); buffer.writeLong(0);
            boolean invalidReceipt = false;
            try { dev.neptune.network.cubic.CubeBootstrapPayload.Receipt.CODEC.decode(buffer); } catch (IllegalArgumentException expected) { invalidReceipt = true; }
            require(invalidReceipt, "Invalid configuration receipt rejected");
            buffer.clear(); dev.neptune.network.cubic.CubeBootstrapPayload.CODEC.encode(buffer, value); buffer.writerIndex(buffer.writerIndex() - 1);
            boolean truncated = false;
            try { dev.neptune.network.cubic.CubeBootstrapPayload.CODEC.decode(buffer); } catch (IndexOutOfBoundsException | io.netty.handler.codec.DecoderException expected) { truncated = true; }
            require(truncated, "Truncated configuration rejected");
        } finally { buffer.release(); }
        NeptuneMod.LOGGER.info("CUBE BOOTSTRAP CONFIGURATION CODEC PASS: exact UUID/token/definition and invalid/truncated receipt/data checks");
    }
    private static void awaitSettled(ClientGameTestContext context, TestSingleplayerContext game, CubeWorldSession session) {
        var settled = new AtomicBoolean();
        for (int tick = 0; tick < 2400 && !settled.get(); tick++) {
            game.getServer().runOnServer(server -> settled.set(session.interest().metrics().visibleDesiredCubes() == 125
                && session.interest().physicsMetrics().visibleDesiredCubes() == 125));
            if (!settled.get()) { context.waitTicks(1); }
        }
        require(settled.get(), "Both complete125-cube windows are actually persisted before publishing the existing-dataset selection");
    }
    private static void require(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}
