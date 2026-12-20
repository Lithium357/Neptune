package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.client.cubic.ClientCubeStreams;
import dev.neptune.config.*;
import dev.neptune.cubic.*;
import dev.neptune.network.cubic.*;
import dev.neptune.world.cubic.*;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.*;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.*;
import net.minecraft.registry.*;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Native public-data contracts and real shared-role transport; no private inventory in client snapshots. */
public final class CubeClientProjectionGameTest implements FabricClientGameTest {
    private static final String SECRET = "NEPTUNE_PRIVATE_BOOK_CANARY_709811";
    private static final List<CubePosition> KEYS = java.util.stream.IntStream.of(9048,-10952,-12288,12287)
        .mapToObj(y -> CubePosition.fromBlock(34567,y,-28765)).toList();
    private static final CubeResidency.Limits CACHE = new CubeResidency.Limits(64L * 1048576,2L * 1048576,64L * 1048576,32L * 1048576,2,16,64);
    private static final class Fixture {
        final CubeWorldDefinition definition = CubeWorldDefinition.proposedPrimary(1313165396L,"native-public-projection-v1");
        final Map<CubePosition,NativeCubeSnapshot> raw = new HashMap<>();
        NativeCubeRepository repository;
        ServerCubeInterest interest;
        Fixture(ServerWorld world, Path directory) throws Exception {
            var palettes = PalettesFactory.fromRegistryManager(world.getRegistryManager());
            for (var key : KEYS) { raw.put(key, fixture(world,key,palettes)); }
            repository = new NativeCubeRepository(directory,definition,32L * 1048576,CACHE,palettes,
                key -> Objects.requireNonNull(raw.get(key)),128,NativeCubeRepository.PayloadPolicy.BLOCK_ENTITIES_V1);
        }
    }
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("neptune.test.cubeClientProjectionSmoke")) { return; }
        context.runOnClient(client -> { client.options.getViewDistance().setValue(2); client.options.getSimulationDistance().setValue(5); });
        try (var game = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Neptune Public Cube Components"); creator.setSeed("1313165396"); creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setWorldType(creator.getNormalWorldTypes().stream().filter(type -> type.preset().getKey().orElseThrow().getValue().equals(Identifier.of("neptune","technical_foundation"))).findFirst().orElseThrow());
        }).create()) {
            await(context,game,server -> ServerCubeStreams.ready(server.getPlayerManager().getPlayerList().getFirst()));
            var f = new AtomicReference<Fixture>(); var guard = new AtomicReference<CompletableFuture<Void>>();
            game.getServer().runOnServer(server -> {
                try {
                    var root = Path.of(System.getProperty("neptune.test.project"),"build","client-projection"); Files.createDirectories(root);
                    var value = new Fixture(server.getOverworld(),Files.createTempDirectory(root,"public-")); f.set(value);
                    var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager()); var sample = value.raw.get(KEYS.getFirst());
                    require(text(sample.encode(palettes)).contains(SECRET),"Positive control: private record contains its real native item canary");
                    try { CubeTransferCodec.encode(1,1,sample,palettes); throw new AssertionError("Private codec encode must be rejected"); } catch (IOException expected) { }
                    byte[] raw = sample.encode(palettes);
                    try { CubeTransferCodec.decode(new CubeStreamPayload.Data(1,1,sample.position(),raw.length,CubeTransferCompression.pack(raw)),palettes); throw new AssertionError("Private network decode must be rejected"); } catch (IOException expected) { }
                    var opened = ServerCubeStreams.open(server,server.getPlayerManager().getPlayerList().getFirst(),World.OVERWORLD.getValue(),value.definition);
                    int pending = ServerCubeStreams.metrics().outstandingMessages();
                    try { opened.send(sample,palettes); throw new AssertionError("Private session admission must be rejected"); } catch (IllegalArgumentException expected) { }
                    require(pending == ServerCubeStreams.metrics().outstandingMessages(),"Rejected private data consumes no pending message");
                    guard.set(CompletableFuture.allOf(opened.opened(),opened.end()));
                    controls(server.getOverworld(),value,palettes,root);
                    NeptuneMod.LOGGER.info("CUBE PUBLIC DATA GUARD PASS: private item canary present in server record, private encode/decode/session admission refused before message ownership; protocol{}",CubeStreamPayload.PROTOCOL);
                } catch (Exception failure) { throw new AssertionError("Prepare public component projection",failure); }
            });
            await(context,game,server -> guard.get().isDone()); guard.get().join();
            game.getServer().runOnServer(server -> {
                var value = f.get(); var palettes = PalettesFactory.fromRegistryManager(server.getRegistryManager());
                var settings = new CubeInterestSettings(0,0,8,2,2,16,4,8);
                value.interest = new ServerCubeInterest(server,server.getPlayerManager().getPlayerList().getFirst(),value.repository,palettes,settings,settings,
                    new CubeRoleBudgets(8,16L * 1048576,8,16L * 1048576),null,new CubeProjectionSettings(2,8L * 1048576,1));
                value.interest.requestPhysics(KEYS); value.interest.requestVisual(KEYS);
                long[] previous = {0};
                net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(current -> {
                    if (current != server || value.interest.closed().isDone()) { return; }
                    var metrics = value.interest.projectionMetrics().orElseThrow();
                    require(metrics.projectedEntries() - previous[0] <= 1,"Shared visual/physics native projection budget is global per server tick"); previous[0] = metrics.projectedEntries();
                    require(metrics.jobs() <= 2 && metrics.retainedBytes() <= 8L * 1048576,"Shared queue stays within explicit slots/memory");
                });
            });
            await(context,game,server -> f.get().interest.metrics().visibleDesiredCubes() == 4 && f.get().interest.physicsMetrics().visibleDesiredCubes() == 4);
            context.runOnClient(client -> {
                for (var key : KEYS) {
                    for (var role : CubeRole.values()) {
                        var value = ClientCubeStreams.state().get(role,key).orElseThrow();
                        require(value.format() == NativeCubeSnapshot.CLIENT_BLOCK_ENTITY_FORMAT && value.blockEntities().size() == 3,"Only explicit public component records arrive for both roles");
                        var palettes = PalettesFactory.fromRegistryManager(client.world.getRegistryManager());
                        try {
                            require(!text(value.encode(palettes)).contains(SECRET),"No private item canary in actual decoded client snapshot");
                            for (var data : value.blockEntities().values()) {
                                var pos = data.position(); require(data.cube().equals(key),"Public data retain full signed XYZ");
                                var nbt = data.copyNbt(); require(!nbt.contains("Items") && !nbt.contains("LootTable") && !nbt.contains("LootTableSeed"),"No private container/loot metadata reaches clients");
                                var state = value.blockState(Math.floorMod(pos.getX(),16),Math.floorMod(pos.getY(),16),Math.floorMod(pos.getZ(),16));
                                if (state.isOf(Blocks.OAK_SIGN)) {
                                    var sign = (SignBlockEntity)data.instantiate(state,client.world.getRegistryManager());
                                    require(sign.getFrontText().getMessage(0,false).getString().equals("Visible Neptune "+key.y()) && sign.getBackText().getMessage(0,false).getString().equals("Back face"),"Vanilla public front/back sign text survives actual transport");
                                    require(sign.getFrontText().isGlowing() && sign.getFrontText().getColor() == DyeColor.CYAN,"Public visual style is preserved");
                                }
                            }
                        } catch (Exception failure) { throw new AssertionError("Client public data inspection",failure); }
                    }
                }
                NeptuneMod.LOGGER.info("CUBE PUBLIC DATA CLIENT PASS: four extreme-Y cubes/two roles, no inventory/book/loot metadata, native public sign front/back/color/glow and exact signed positions retained; no client render acceptance");
            });
            game.getServer().runOnServer(server -> {
                var value = f.get();
                require(value.repository.generatedCubes() == 4,"Only four independent records generated");
                for (var key : KEYS) { require(value.repository.resident(key).orElseThrow().format() == 2,"Server records remain private format2"); }
                NeptuneMod.LOGGER.info("CUBE PUBLIC DATA INTEREST PASS: automatic projection across shared roles, one entry/tick, queue={}",value.interest.projectionMetrics().orElseThrow());
                value.interest.closeGracefully();
            });
            await(context,game,server -> f.get().interest.closed().isDone()); f.get().interest.closed().join();
            context.runOnClient(client -> require(!ClientCubeStreams.state().active() && ClientCubeStreams.state().metrics().residentCubes() == 0,"End drains public client residency"));
            game.getServer().runOnServer(server -> {
                var value = f.get(); var metrics = value.interest.projectionMetrics().orElseThrow();
                require(metrics.jobs() == 0 && metrics.retainedBytes() == 0 && value.repository.residencyMetrics().activeLeases() == 0,"Projection/private source claims drain before repository closure");
                try { value.repository.close(); } catch (Exception failure) { throw new AssertionError(failure); }
                NeptuneMod.LOGGER.info("CUBE PUBLIC DATA TRANSPORT PASS: protocol7/native public format3, private format2 refused, native public data retained, bounded owner projection/role admission and drained lifecycle; settings/simulation/menu/render activation remain separate");
            });
        }
    }
    private static void controls(ServerWorld world,Fixture f,PalettesFactory palettes,Path root) throws Exception {
        var high = f.raw.get(KEYS.getFirst()); var low = f.raw.get(KEYS.get(1));
        try (var queue = new NativeCubeClientProjections(world,new CubeProjectionSettings(1,4L * 1048576,1))) {
            require(queue.request(high).isEmpty() && queue.request(low).isEmpty() && queue.metrics().jobs() == 1 && queue.metrics().deferrals() == 1,"Queue pressure is explicit and bounded");
            require(queue.request(low,CubeRole.PHYSICS).isEmpty() && queue.metrics().retired() == 1,"Physics demand can retire pending visual projection");
            var section = low.copySection(); section.setBlockState(0,0,0,Blocks.GOLD_BLOCK.getDefaultState()); var changed = low.withSection(section);
            require(queue.request(changed,CubeRole.PHYSICS).isEmpty() && queue.metrics().retired() == 2,"Changed immutable source retires its prior job");
            for (int i=0;i<3;i++) { long before = queue.metrics().projectedEntries(); queue.tick(Set.of(low.position())); require(queue.metrics().projectedEntries()-before <= 1,"Per-pump native serialization bound"); }
            var result = queue.request(changed).orElseThrow(); require(result.format() == 3 && result.blockState(0,0,0).isOf(Blocks.GOLD_BLOCK),"Projection matches its requested source version");
            queue.consumed(changed); queue.tick(Set.of()); require(queue.metrics().jobs() == 0 && queue.metrics().retainedBytes() == 0,"Retired work releases all claims");
            var forbidden = Files.createTempDirectory(root,"public-store-refusal-");
            try (var repo = new NativeCubeRepository(forbidden,f.definition,8L * 1048576,CACHE,palettes,key -> result,128,NativeCubeRepository.PayloadPolicy.BLOCK_ENTITIES_V1)) {
                try { repo.acquire(result.position()).get(5,TimeUnit.SECONDS); throw new AssertionError("Public projection must not become a private saved record"); }
                catch (ExecutionException expected) { require(expected.getCause() instanceof IOException,"Private store rejects projected format"); }
                require(repo.storageMetrics().cubeCount() == 0,"No projected record persists in private dataset");
            }
        }
        var closedJob = new NativeCubeClientProjection(world,high); closedJob.close();
        try { closedJob.step(1); throw new AssertionError("Retired projection cannot resume"); } catch (IllegalStateException expected) { }
        NeptuneMod.LOGGER.info("CUBE PUBLIC DATA QUEUE PASS: slot/memory pressure, physics priority, replaced version retirement, bounded native work, private-store refusal and closed-job fence");
    }
    private static NativeCubeSnapshot fixture(ServerWorld world,CubePosition key,PalettesFactory palettes) throws Exception {
        var section = new ChunkSection(new PalettedContainer<>(Blocks.STONE.getDefaultState(),palettes.blockStatesStrategy()),palettes.getBiomeContainer());
        var data = new TreeMap<Integer,NativeCubeBlockEntityData>();
        var barrelPos = new BlockPos(key.minBlockX()+2,key.minBlockY()+8,key.minBlockZ()+2);
        // Boundary fixtures use a valid local Y at both ends of the engine.
        if (key.y() == -768) { barrelPos = new BlockPos(barrelPos.getX(),-12288,barrelPos.getZ()); }
        if (key.y() == 767) { barrelPos = new BlockPos(barrelPos.getX(),12287,barrelPos.getZ()); }
        var barrel = BlockEntityType.BARREL.instantiate(barrelPos,Blocks.BARREL.getDefaultState());
        var book = new ItemStack(Items.WRITTEN_BOOK);
        book.set(DataComponentTypes.CUSTOM_NAME,Text.literal(SECRET));
        book.set(DataComponentTypes.WRITTEN_BOOK_CONTENT,new net.minecraft.component.type.WrittenBookContentComponent(
            net.minecraft.text.RawFilteredPair.of("Private book"),"Neptune test",0,List.of(net.minecraft.text.RawFilteredPair.<Text>of(Text.literal(SECRET))),true));
        barrel.setStack(0,book);
        add(section,data,NativeCubeBlockEntityData.capture(barrel,world.getRegistryManager()),Blocks.BARREL.getDefaultState());
        var signPos = barrelPos.add(1,0,0); var sign = BlockEntityType.SIGN.instantiate(signPos,Blocks.OAK_SIGN.getDefaultState());
        var signNbt = NativeCubeBlockEntityData.capture(sign,world.getRegistryManager()).copyNbt();
        var ops = RegistryOps.of(net.minecraft.nbt.NbtOps.INSTANCE,world.getRegistryManager());
        signNbt.put("front_text",SignText.CODEC.encodeStart(ops,new SignText().withMessage(0,Text.literal("Visible Neptune "+key.y())).withColor(DyeColor.CYAN).withGlowing(true)).getOrThrow());
        signNbt.put("back_text",SignText.CODEC.encodeStart(ops,new SignText().withMessage(0,Text.literal("Back face"))).getOrThrow());
        add(section,data,NativeCubeBlockEntityData.fromNbt(signPos,Blocks.OAK_SIGN.getDefaultState(),signNbt),Blocks.OAK_SIGN.getDefaultState());
        var chestPos = barrelPos.add(2,0,0); var chest = BlockEntityType.CHEST.instantiate(chestPos,Blocks.CHEST.getDefaultState());
        chest.setLootTable(RegistryKey.of(RegistryKeys.LOOT_TABLE,Identifier.ofVanilla("chests/simple_dungeon"))); chest.setLootTableSeed(709811L);
        add(section,data,NativeCubeBlockEntityData.capture(chest,world.getRegistryManager()),Blocks.CHEST.getDefaultState());
        return new NativeCubeSnapshot(key,section,data);
    }
    private static void add(ChunkSection section,Map<Integer,NativeCubeBlockEntityData> data,NativeCubeBlockEntityData value,net.minecraft.block.BlockState state) {
        var p=value.position(); section.setBlockState(Math.floorMod(p.getX(),16),Math.floorMod(p.getY(),16),Math.floorMod(p.getZ(),16),state); data.put(value.localIndex(),value);
    }
    private static String text(byte[] bytes) { return new String(bytes,StandardCharsets.ISO_8859_1); }
    private static void await(ClientGameTestContext context,TestSingleplayerContext game,java.util.function.Predicate<net.minecraft.server.MinecraftServer> ready) {
        var value=new boolean[1]; for(int i=0;i<1200;i++) { game.getServer().runOnServer(server -> value[0]=ready.test(server)); if(value[0]) {return;} context.waitTicks(1); } throw new AssertionError("Public projection condition timed out");
    }
    private static void require(boolean value,String message) { if(!value) {throw new AssertionError(message);} }
}
