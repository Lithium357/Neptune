package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.*;
import dev.neptune.world.cubic.*;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.WrittenBookContentComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.*;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.RawFilteredPair;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/** Native codec and atomic independent record gate, not a container interaction/ticking claim. */
public final class CubeBlockEntityChecks {
    private static final long DISK = 32L * 1048576;
    private static final CubeResidency.Limits LIMITS = new CubeResidency.Limits(64L * 1048576, 2L * 1048576, 64L * 1048576, 32L * 1048576, 2, 16, 64);
    private static final String PAGE = "\u5c9a".repeat(1024);
    private CubeBlockEntityChecks() { }

    public static void verify(ServerWorld world, Path output) {
        long started = System.nanoTime();
        var palettes = PalettesFactory.fromRegistryManager(world.getRegistryManager());
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-block-entity-records-v1");
        try {
            var directory = Files.createTempDirectory(output, "native-block-entities-");
            var positions = List.of(new BlockPos(7, 9048, 11), new BlockPos(7, -10952, 11), new BlockPos(7, -12288, 11), new BlockPos(7, 12287, 11));
            var originals = new HashMap<BlockPos, NativeCubeBlockEntityData>();
            try (var repository = open(directory, definition, DISK, palettes, true)) {
                for (var position : positions) {
                    var cube = cube(position);
                    var barrel = BlockEntityType.BARREL.instantiate(position, Blocks.BARREL.getDefaultState());
                    var namedBarrel = new ItemStack(Items.BARREL);
                    namedBarrel.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Neptune " + position.getY()));
                    barrel.readComponents(namedBarrel);
                    var diamonds = new ItemStack(Items.DIAMOND, 7);
                    diamonds.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Native cube ownership"));
                    barrel.setStack(0, diamonds);
                    var book = new ItemStack(Items.WRITTEN_BOOK);
                    book.set(DataComponentTypes.WRITTEN_BOOK_CONTENT, new WrittenBookContentComponent(RawFilteredPair.of("Neptune container book"), "Neptune test", 0,
                        java.util.stream.IntStream.range(0, 100).mapToObj(index -> RawFilteredPair.<Text>of(Text.literal(PAGE))).toList(), true));
                    barrel.setStack(26, book);
                    var data = NativeCubeBlockEntityData.capture(barrel, world.getRegistryManager());
                    originals.put(position, data);
                    var changed = data.copyNbt(); changed.putInt("y", 0);
                    require(data.position().equals(position) && data.copyNbt().getInt("y", 0) == position.getY(), "Native data is defensive and keeps full signed Y");
                    try (var lease = repository.acquire(cube).get(5, TimeUnit.SECONDS)) {
                        var before = lease.value();
                        var edit = edit(position, Blocks.BARREL.getDefaultState(), data);
                        var saved = repository.replaceBlockEntities(lease, before, List.of(edit)).get(5, TimeUnit.SECONDS);
                        require(before.blockEntities().isEmpty() && before.blockState(7, Math.floorMod(position.getY(), 16), 11).isOf(Blocks.STONE), "Old snapshot remains intact");
                        require(saved.blockEntities().get(data.localIndex()).equals(data), "Atomic palette/component receipt");
                        assertBarrel(world, saved, data);
                        var invalidItem = data.copyNbt();
                        require(!invalidItem.getListOrEmpty("Items").isEmpty(), "Native fixture has serialized inventory");
                        invalidItem.getListOrEmpty("Items").getCompoundOrEmpty(0).putString("id", "neptune:missing_item");
                        var rejected = NativeCubeBlockEntityData.fromNbt(position, Blocks.BARREL.getDefaultState(), invalidItem);
                        try { rejected.instantiate(Blocks.BARREL.getDefaultState(), world.getRegistryManager()); throw new AssertionError("Invalid native item must not silently disappear"); }
                        catch (IOException expected) { }
                        try (var ticket = repository.reserveMutation(UUID.randomUUID(), position.add(1, 0, 0), Blocks.STONE.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())) {
                            try { repository.replaceBlockEntities(lease, saved, List.of(edit)); throw new AssertionError("Reserved inventory edit must fence components"); }
                            catch (CubeResidency.CapacityException expected) { }
                        }
                        try { repository.replaceBlockEntities(lease, before, List.of(edit)).get(5, TimeUnit.SECONDS); throw new AssertionError("Stale component write must fail"); }
                        catch (ExecutionException expected) { require(expected.getCause() instanceof ConcurrentModificationException, "Stale component receipt is explicit"); }
                        try { repository.setBlock(lease, position, Blocks.AIR.getDefaultState()).get(5, TimeUnit.SECONDS); throw new AssertionError("Palette edit must not discard inventory"); }
                        catch (ExecutionException expected) { require(expected.getCause() instanceof UnsupportedOperationException, "Implicit inventory deletion is rejected"); }
                        var neighbor = position.add(1, 0, 0);
                        var ordinary = repository.setBlock(lease, neighbor, Blocks.GOLD_BLOCK.getDefaultState()).get(5, TimeUnit.SECONDS);
                        require(ordinary.format() == 2 && ordinary.blockEntities().get(data.localIndex()).equals(data), "Ordinary edits preserve component format/content");
                        codecControls(palettes, ordinary, data);
                    }
                }
                require(repository.generatedCubes() == 4 && repository.storageMetrics().cubeCount() == 4, "Exactly four requested vertical cubes, no intervening column data");
                NeptuneMod.LOGGER.info("NATIVE BLOCK ENTITY RECORD FIRST PASS: four independent cubes Y9048/-10952/-12288/12287, native named barrels/diamond7/book100x1024 Unicode, atomic palette/component receipts, stale/implicit-delete refusal; residency={}", repository.residencyMetrics());
            }
            try (var repository = open(directory, definition, DISK, palettes, false)) {
                for (var position : positions) {
                    try (var lease = repository.acquire(cube(position)).get(5, TimeUnit.SECONDS)) {
                        assertBarrel(world, lease.value(), originals.get(position));
                    }
                }
                require(repository.generatedCubes() == 0 && repository.diskLoads() == 4, "Exact component cold restore without generation");
                // Explicit replacement removes the component and its state in one record.
                var position = positions.getFirst();
                try (var lease = repository.acquire(cube(position)).get(5, TimeUnit.SECONDS)) {
                    var saved = repository.replaceBlockEntities(lease, lease.value(), List.of(edit(position, Blocks.AIR.getDefaultState(), null))).get(5, TimeUnit.SECONDS);
                    require(saved.blockEntities().isEmpty() && saved.format() == 2 && saved.blockState(7, 8, 11).isAir(), "Explicit removal is atomic and does not downgrade format");
                }
            }
            try (var repository = open(directory, definition, DISK, palettes, false);
                 var lease = repository.acquire(cube(positions.getFirst())).get(5, TimeUnit.SECONDS)) {
                require(lease.value().blockEntities().isEmpty() && lease.value().blockState(7, 8, 11).isAir(), "Removed block/component stay removed on third open");
            }
            try {
                var unexpected = new NativeCubeRepository(directory, definition, DISK, LIMITS, palettes, key -> { throw new AssertionError("No conversion"); });
                unexpected.close(); throw new AssertionError("Legacy policy must refuse component dataset before any missing-cube generation");
            } catch (IOException expected) { }
            diskFailure(world, output, definition, palettes, positions.getFirst());
            partialBorder(world, output, definition, palettes);
            NeptuneMod.LOGGER.info("NATIVE BLOCK ENTITY RECORD PASS: exact native restoration at four heights, cold reopen/no regeneration, atomic explicit removal/third reopen, malformed/duplicate/type/position/size refusal, legacy byte stability/policy refusal and disk-failure rollback; elapsedMs={}; gameplay container clicks/ticking remain unimplemented", (System.nanoTime() - started) / 1e6);
        } catch (Exception failure) { throw new AssertionError("Native block-entity record gate failed", failure); }
    }

    private static void assertBarrel(ServerWorld world, NativeCubeSnapshot snapshot, NativeCubeBlockEntityData original) throws Exception {
        var data = snapshot.blockEntities().get(original.localIndex());
        require(original.equals(data), "Exact frozen component after save");
        var restored = (net.minecraft.block.entity.BarrelBlockEntity) data.instantiate(Blocks.BARREL.getDefaultState(), world.getRegistryManager());
        require(restored.getWorld() == null && restored.getPos().equals(original.position()), "Owner-restored native entity has exact full XYZ and no column attachment");
        require(restored.getCustomName() != null && restored.getCustomName().getString().equals("Neptune " + original.position().getY()), "Native container custom name preserved");
        require(restored.getStack(0).isOf(Items.DIAMOND) && restored.getStack(0).getCount() == 7 && restored.getStack(0).getName().getString().equals("Native cube ownership"), "Native named stack preserved");
        var book = restored.getStack(26).get(DataComponentTypes.WRITTEN_BOOK_CONTENT);
        require(book != null && book.getPages(false).size() == 100 && book.getPages(false).stream().allMatch(page -> page.getString().equals(PAGE)), "All Unicode book pages preserved");
        require(NativeCubeBlockEntityData.capture(restored, world.getRegistryManager()).copyNbt().equals(original.copyNbt()), "Native capture/restore preserves complete structured data");
    }

    private static void codecControls(PalettesFactory palettes, NativeCubeSnapshot snapshot, NativeCubeBlockEntityData data) throws Exception {
        byte[] encoded = snapshot.encode(palettes);
        require(Arrays.equals(encoded, NativeCubeSnapshot.decode(encoded, palettes).encode(palettes)), "Component encoding is canonical on round trip");
        var root = read(encoded);
        var duplicate = root.copy(); duplicate.getListOrEmpty("block_entities").add(data.copyNbt()); reject(duplicate, palettes);
        var missing = root.copy(); missing.remove("block_entities"); reject(missing, palettes);
        var noEntity = root.copy(); noEntity.put("block_entities", new NbtList()); reject(noEntity, palettes);
        var wrongPosition = root.copy(); wrongPosition.getListOrEmpty("block_entities").getCompoundOrEmpty(0).putInt("y", data.position().getY() + 4096); reject(wrongPosition, palettes);
        var wrongType = root.copy(); wrongType.getListOrEmpty("block_entities").getCompoundOrEmpty(0).putString("id", "minecraft:chest"); reject(wrongType, palettes);
        var unknownType = root.copy(); unknownType.getListOrEmpty("block_entities").getCompoundOrEmpty(0).putString("id", "neptune:missing_block_entity"); reject(unknownType, palettes);
        var wrongVersion = root.copy(); wrongVersion.putInt("format", NativeCubeSnapshot.CLIENT_BLOCK_ENTITY_FORMAT + 1); reject(wrongVersion, palettes);
        var hiddenComponents = root.copy(); hiddenComponents.putInt("format", 1); reject(hiddenComponents, palettes);
        var badCoordinateType = root.copy(); badCoordinateType.getListOrEmpty("block_entities").getCompoundOrEmpty(0).putLong("y", data.position().getY()); reject(badCoordinateType, palettes);
        var tooLarge = data.copyNbt(); tooLarge.putByteArray("oversize", new byte[NativeCubeBlockEntityData.MAXIMUM_ENTRY_BYTES]);
        try { NativeCubeBlockEntityData.fromNbt(data.position(), Blocks.BARREL.getDefaultState(), tooLarge); throw new AssertionError("Oversized entry must fail"); }
        catch (IOException expected) { }
        var total = new TreeMap<Integer, NativeCubeBlockEntityData>();
        var section = solid(palettes);
        for (int i = 0; i < 3; i++) {
            var pos = new BlockPos(snapshot.position().minBlockX() + i, snapshot.position().minBlockY(), snapshot.position().minBlockZ());
            var nbt = new NbtCompound(); nbt.putString("id", "minecraft:barrel"); nbt.putInt("x", pos.getX()); nbt.putInt("y", pos.getY()); nbt.putInt("z", pos.getZ());
            nbt.putByteArray("padding", new byte[400 * 1024]);
            var component = NativeCubeBlockEntityData.fromNbt(pos, Blocks.BARREL.getDefaultState(), nbt);
            total.put(component.localIndex(), component); section.setBlockState(i, 0, 0, Blocks.BARREL.getDefaultState());
        }
        try { new NativeCubeSnapshot(snapshot.position(), section, total); throw new AssertionError("Aggregate cube component budget must fail"); }
        catch (IllegalArgumentException expected) { }
        var legacy = new NativeCubeSnapshot(snapshot.position(), solid(palettes));
        byte[] old = legacy.encode(palettes);
        require(legacy.format() == 1 && Arrays.equals(old, NativeCubeSnapshot.decode(old, palettes).encode(palettes)), "Legacy palette bytes remain exact and unconverted");
    }

    private static void diskFailure(ServerWorld world, Path output, CubeWorldDefinition definition, PalettesFactory palettes, BlockPos position) throws Exception {
        var directory = Files.createTempDirectory(output, "native-block-entity-budget-");
        long exact;
        try (var repository = open(directory, definition, DISK, palettes, true); var lease = repository.acquire(cube(position)).get(5, TimeUnit.SECONDS)) {
            exact = repository.storageMetrics().accountedDiskBytes();
        }
        var entity = BlockEntityType.BARREL.instantiate(position, Blocks.BARREL.getDefaultState()); entity.setStack(0, new ItemStack(Items.DIAMOND, 7));
        var data = NativeCubeBlockEntityData.capture(entity, world.getRegistryManager());
        try (var repository = open(directory, definition, exact, palettes, false); var lease = repository.acquire(cube(position)).get(5, TimeUnit.SECONDS)) {
            var old = lease.value(); long charge = repository.residencyMetrics().residentBytes();
            try { repository.replaceBlockEntities(lease, old, List.of(edit(position, Blocks.BARREL.getDefaultState(), data))).get(5, TimeUnit.SECONDS); throw new AssertionError("Disk reservation must fail"); }
            catch (ExecutionException expected) { require(expected.getCause() instanceof IOException, "Disk failure is explicit"); }
            require(lease.value() == old && lease.value().blockEntities().isEmpty() && repository.residencyMetrics().residentBytes() == charge
                && repository.residencyMetrics().pendingWrites() == 0 && repository.residencyMetrics().reservedResidentBytes() == 0, "Failed atomic replacement retains old palette/components and releases reservations");
        }
        try (var repository = open(directory, definition, DISK, palettes, false); var lease = repository.acquire(cube(position)).get(5, TimeUnit.SECONDS)) {
            require(lease.value().blockEntities().isEmpty() && lease.value().blockState(7, 8, 11).isOf(Blocks.STONE), "Disk still contains prior complete record");
            repository.replaceBlockEntities(lease, lease.value(), List.of(edit(position, Blocks.BARREL.getDefaultState(), data))).get(5, TimeUnit.SECONDS);
        }
        NeptuneMod.LOGGER.info("NATIVE BLOCK ENTITY DISK FAILURE PASS: peak reservation refused, old palette/components/cache charge preserved, cold restored and successful retry");
    }

    private static NativeCubeRepository open(Path directory, CubeWorldDefinition definition, long disk, PalettesFactory palettes, boolean generate) throws IOException {
        return new NativeCubeRepository(directory, definition, disk, LIMITS, palettes, key -> {
            if (!generate) { throw new AssertionError("Saved component cube must not regenerate"); }
            return new NativeCubeSnapshot(key, solid(palettes), Map.of());
        }, 128, NativeCubeRepository.PayloadPolicy.BLOCK_ENTITIES_V1);
    }
    private static void partialBorder(ServerWorld world, Path output, CubeWorldDefinition definition, PalettesFactory palettes) throws Exception {
        var outside = new BlockPos(-definition.width() / 2 - 1, 9048, 11);
        var key = cube(outside);
        require(definition.contains(key) && !definition.containsBlock(outside.getX(), outside.getY(), outside.getZ()), "Fixture uses a partial finite border cube");
        var entity = BlockEntityType.BARREL.instantiate(outside, Blocks.BARREL.getDefaultState());
        var data = NativeCubeBlockEntityData.capture(entity, world.getRegistryManager());
        var section = solid(palettes);
        section.setBlockState(Math.floorMod(outside.getX(), 16), Math.floorMod(outside.getY(), 16), Math.floorMod(outside.getZ(), 16), Blocks.BARREL.getDefaultState());
        var invalid = new NativeCubeSnapshot(key, section, Map.of(data.localIndex(), data));
        var directory = Files.createTempDirectory(output, "native-block-entity-border-");
        try (var repository = new NativeCubeRepository(directory, definition, DISK, LIMITS, palettes, position -> invalid, 128, NativeCubeRepository.PayloadPolicy.BLOCK_ENTITIES_V1)) {
            try { repository.acquire(key).get(5, TimeUnit.SECONDS); throw new AssertionError("Outside-world component must fail before persistence"); }
            catch (ExecutionException expected) { require(expected.getCause() instanceof IOException, "Partial-border component refusal is explicit"); }
            require(repository.storageMetrics().cubeCount() == 0 && repository.generatedCubes() == 0, "Rejected border component never reaches disk");
        }
        NeptuneMod.LOGGER.info("NATIVE BLOCK ENTITY FINITE BORDER PASS: an in-world partial cube cannot retain a component beyond its world boundary");
    }
    private static ChunkSection solid(PalettesFactory palettes) {
        return new ChunkSection(new PalettedContainer<>(Blocks.STONE.getDefaultState(), palettes.blockStatesStrategy()), palettes.getBiomeContainer());
    }
    private static CubePosition cube(BlockPos pos) { return CubePosition.fromBlock(pos.getX(), pos.getY(), pos.getZ()); }
    private static NativeCubeRepository.BlockEntityEdit edit(BlockPos pos, net.minecraft.block.BlockState state, NativeCubeBlockEntityData data) {
        return new NativeCubeRepository.BlockEntityEdit(Math.floorMod(pos.getX(), 16), Math.floorMod(pos.getY(), 16), Math.floorMod(pos.getZ(), 16), state, data);
    }
    private static NbtCompound read(byte[] bytes) throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) { return NbtIo.readCompound(input, NbtSizeTracker.of(16L * 1048576)); }
    }
    private static void reject(NbtCompound nbt, PalettesFactory palettes) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) { NbtIo.writeCompound(nbt, output); }
        try { NativeCubeSnapshot.decode(bytes.toByteArray(), palettes); throw new AssertionError("Malformed component record must fail"); }
        catch (IOException expected) { }
    }
    private static void require(boolean valid, String message) { if (!valid) { throw new AssertionError(message); } }
}
