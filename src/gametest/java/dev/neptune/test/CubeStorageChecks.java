package dev.neptune.test;

import dev.neptune.NeptuneMod;
import dev.neptune.cubic.CubeFileStore;
import dev.neptune.cubic.CubePosition;
import dev.neptune.cubic.CubeWorldDefinition;
import dev.neptune.world.cubic.NativeCubeSnapshot;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.block.PillarBlock;
import net.minecraft.block.SnowBlock;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.PalettesFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

/** Native palette/storage foundation only: no world blocks, chunk requests, rendering, ticks or height extension. */
public final class CubeStorageChecks {
    private static final int X = 104;
    private static final int Z = -73;
    private static final long DISK_BUDGET = 16L * 1024 * 1024;
    private static final BlockState[] STATES = {
        Blocks.STONE.getDefaultState(), Blocks.WATER.getDefaultState(),
        Blocks.OAK_LOG.getDefaultState().with(PillarBlock.AXIS, Direction.Axis.Z),
        Blocks.OAK_LEAVES.getDefaultState().with(LeavesBlock.PERSISTENT, true),
        Blocks.SNOW.getDefaultState().with(SnowBlock.LAYERS, 3)
    };

    private CubeStorageChecks() { }

    public static void verify(ServerWorld world, Path outputDirectory) {
        long started = System.nanoTime();
        // The existing world supplies only registries. All positions below belong to the independent cube store.
        var palettes = PalettesFactory.fromRegistryManager(world.getRegistryManager());
        var biomeRegistry = world.getRegistryManager().getOrThrow(RegistryKeys.BIOME);
        var plains = biomeRegistry.getOrThrow(BiomeKeys.PLAINS);
        var ocean = biomeRegistry.getOrThrow(BiomeKeys.DEEP_OCEAN);
        var definition = CubeWorldDefinition.proposedPrimary(1313165396L, "native-cube-palette-diagnostic-v1");
        var high = CubePosition.fromBlock(X, 9048, Z);
        var low = CubePosition.fromBlock(X, -10952, Z);
        var highNeighbor = new CubePosition(high.x(), high.y() + 1, high.z());
        var lowNeighbor = new CubePosition(low.x(), low.y() - 1, low.z());
        var airPosition = new CubePosition(high.x(), high.y() + 2, high.z());
        var waterPosition = new CubePosition(low.x(), low.y() - 2, low.z());
        require(!high.equals(low), "Distant independent vertical cubes have distinct identities");
        require(high.minBlockY() <= 9048 && high.minBlockY() + 15 >= 9048, "Positive target maps to its independent cube");
        require(low.minBlockY() <= -10952 && low.minBlockY() + 15 >= -10952, "Negative target uses floor-divided cube coordinates");
        require(CubePosition.fromBlock(X, high.minBlockY() + 16, Z).equals(highNeighbor), "Sixteen-block boundary addresses the next cube");
        for (int y : new int[]{9048, -10952}) {
            int aliased = BlockPos.fromLong(BlockPos.asLong(X, y, Z)).getY();
            require(aliased != y, "Native packed-BlockPos negative control still exposes the twelve-bit Y limit");
            NeptuneMod.LOGGER.info("CUBE STORAGE PACKED-Y NEGATIVE CONTROL: requestedY={}, nativePackedY={}; cube identity uses signed coordinates", y, aliased);
        }
        var expected = new LinkedHashMap<CubePosition, NativeCubeSnapshot>();
        int pattern = 0;
        for (var position : List.of(high, lowNeighbor, low, highNeighbor)) {
            var source = patterned(palettes, plains, ocean, pattern++);
            var snapshot = new NativeCubeSnapshot(position, source);
            BlockState before = snapshot.blockState(0, 0, 0);
            source.setBlockState(0, 0, 0, Blocks.GOLD_BLOCK.getDefaultState());
            require(snapshot.blockState(0, 0, 0).equals(before), "Snapshot defensively copies caller palette");
            var copy = snapshot.copySection();
            copy.setBlockState(0, 0, 0, Blocks.DIAMOND_BLOCK.getDefaultState());
            require(snapshot.blockState(0, 0, 0).equals(before), "Returned native section copy cannot mutate snapshot");
            expected.put(position, snapshot);
        }
        expected.put(airPosition, new NativeCubeSnapshot(airPosition, new ChunkSection(palettes)));
        var water = new ChunkSection(new PalettedContainer<>(Blocks.WATER.getDefaultState(), palettes.blockStatesStrategy()), palettes.getBiomeContainer());
        expected.put(waterPosition, new NativeCubeSnapshot(waterPosition, water));
        try {
            Files.createDirectories(outputDirectory);
            Path directory = Files.createTempDirectory(outputDirectory.toAbsolutePath().normalize(), "native-cube-storage-");
            long encodedBytes = 0;
            try (var store = new CubeFileStore(directory, definition, DISK_BUDGET, NativeCubeSnapshot.MAXIMUM_PAYLOAD_BYTES)) {
                for (var entry : expected.entrySet()) {
                    byte[] payload = entry.getValue().encode(palettes);
                    encodedBytes += payload.length;
                    assertSnapshot(entry.getValue(), NativeCubeSnapshot.decode(payload, palettes));
                    store.write(entry.getKey(), payload);
                }
                require(store.metrics().cubeCount() == expected.size(), "Only the six explicitly requested cubes are stored");
                require(store.metrics().storedBytes() > 0, "Independent cube files occupy a measured nonzero size");
                int airBytes = expected.get(airPosition).encode(palettes).length;
                int waterBytes = expected.get(waterPosition).encode(palettes).length;
                require(airBytes < 1024 && waterBytes < 1024, "Uniform native air/water cubes retain compact singular palettes");
                NeptuneMod.LOGGER.info("NATIVE CUBE STORAGE FIRST SAVE: cubes={}, encodedPayloadBytes={}, storedBytes={}, accountedDiskBytes={}, uniformAirBytes={}, uniformWaterBytes={}, directory={}",
                    store.metrics().cubeCount(), encodedBytes, store.metrics().storedBytes(), store.metrics().accountedDiskBytes(), airBytes, waterBytes, directory);
            }
            try (var store = new CubeFileStore(directory, definition, DISK_BUDGET, NativeCubeSnapshot.MAXIMUM_PAYLOAD_BYTES)) {
                for (var entry : expected.entrySet()) { assertSnapshot(entry.getValue(), read(store, entry.getKey(), palettes)); }
                var highEdit = expected.get(high).copySection();
                highEdit.setBlockState(8, 15, 7, Blocks.GOLD_BLOCK.getDefaultState());
                var nextEdit = expected.get(highNeighbor).copySection();
                nextEdit.setBlockState(8, 0, 7, Blocks.DIAMOND_BLOCK.getDefaultState());
                expected.put(high, new NativeCubeSnapshot(high, highEdit));
                expected.put(highNeighbor, new NativeCubeSnapshot(highNeighbor, nextEdit));
                store.write(high, expected.get(high).encode(palettes));
                assertSnapshot(expected.get(low), read(store, low, palettes));
                store.write(highNeighbor, expected.get(highNeighbor).encode(palettes));
                require(store.metrics().cubeCount() == expected.size(), "Editing neighboring cubes does not allocate intervening column cubes");
            }
            try (var store = new CubeFileStore(directory, definition, DISK_BUDGET, NativeCubeSnapshot.MAXIMUM_PAYLOAD_BYTES)) {
                for (var entry : expected.entrySet()) { assertSnapshot(entry.getValue(), read(store, entry.getKey(), palettes)); }
                require(read(store, high, palettes).blockState(8, 15, 7).isOf(Blocks.GOLD_BLOCK), "Upper face edit survives a second store reopen");
                require(read(store, highNeighbor, palettes).blockState(8, 0, 7).isOf(Blocks.DIAMOND_BLOCK), "Neighbor lower-face edit survives independently");
                require(read(store, airPosition, palettes).copySection().getBlockStateContainer().getElementBits() == 0, "Reloaded uniform air palette uses zero data bits");
                require(read(store, waterPosition, palettes).copySection().getBlockStateContainer().getElementBits() == 0, "Reloaded uniform water palette uses zero data bits");
                NeptuneMod.LOGGER.info("NATIVE CUBE STORAGE SECOND RELOAD: cubes={}, storedBytes={}, accountedDiskBytes={}, exactBlockStatesPerPass={}, exactBiomeEntriesPerPass={}",
                    store.metrics().cubeCount(), store.metrics().storedBytes(), store.metrics().accountedDiskBytes(), expected.size() * 4096, expected.size() * 64);
            }
            verifyMalformedPayloads(expected.get(high).encode(palettes), palettes);
            NeptuneMod.LOGGER.info("NATIVE INDEPENDENT CUBE STORAGE PASS: Y9048/-10952 and sixteen-block neighbors, native block/biome codecs, defensive copies, exact save/edit/reopen, elapsedMilliseconds={}; storage foundation only, no gameplay cube claim",
                (System.nanoTime() - started) / 1e6);
        } catch (IOException failure) {
            throw new AssertionError("Independent native cube storage diagnostic", failure);
        }
    }

    private static ChunkSection patterned(PalettesFactory palettes, RegistryEntry<Biome> plains, RegistryEntry<Biome> ocean, int pattern) {
        var biomes = palettes.getBiomeContainer();
        for (int y = 0; y < 4; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) { biomes.set(x, y, z, (x + y + z + pattern) % 2 == 0 ? plains : ocean); }
            }
        }
        var section = new ChunkSection(palettes.getBlockStateContainer(), biomes);
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int index = CubePosition.localIndex(x, y, z);
                    section.setBlockState(x, y, z, STATES[(index + pattern) % STATES.length]);
                }
            }
        }
        return section;
    }

    private static NativeCubeSnapshot read(CubeFileStore store, CubePosition position, PalettesFactory palettes) throws IOException {
        var decoded = NativeCubeSnapshot.decode(store.read(position).orElseThrow(() -> new AssertionError("Stored cube missing: " + position)), palettes);
        require(decoded.position().equals(position), "Native payload coordinates match requested independent cube");
        return decoded;
    }

    private static void assertSnapshot(NativeCubeSnapshot expected, NativeCubeSnapshot actual) {
        require(expected.position().equals(actual.position()), "Independent native cube coordinates roundtrip exactly");
        var expectedSection = expected.copySection();
        var actualSection = actual.copySection();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    require(expected.blockState(x, y, z).equals(actual.blockState(x, y, z)), "Exact4096-state native palette roundtrip at " + expected.position() + "/" + x + "," + y + "," + z);
                }
            }
        }
        for (int y = 0; y < 4; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) {
                    require(expectedSection.getBiome(x, y, z).equals(actualSection.getBiome(x, y, z)), "Exact64-entry native biome palette roundtrip");
                }
            }
        }
        int[] counts = {0, 0};
        actualSection.getBlockStateContainer().count((state, count) -> { counts[0] += count; if (!state.isAir()) { counts[1] += count; } });
        require(counts[0] == 4096 && actualSection.isEmpty() == (counts[1] == 0), "Native palette counts and section emptiness agree");
        require(expectedSection.hasRandomBlockTicks() == actualSection.hasRandomBlockTicks()
            && expectedSection.hasRandomFluidTicks() == actualSection.hasRandomFluidTicks(), "Native random-tick counts survive palette decode");
    }

    private static void verifyMalformedPayloads(byte[] valid, PalettesFactory palettes) throws IOException {
        rejected(() -> NativeCubeSnapshot.decode(new byte[0], palettes), "empty payload");
        rejected(() -> NativeCubeSnapshot.decode(new byte[NativeCubeSnapshot.MAXIMUM_PAYLOAD_BYTES + 1], palettes), "oversized payload");
        rejected(() -> NativeCubeSnapshot.decode(java.util.Arrays.copyOf(valid, valid.length + 1), palettes), "trailing payload data");
        var compound = NbtIo.readCompound(new DataInputStream(new ByteArrayInputStream(valid)), NbtSizeTracker.of(16L * 1024 * 1024));
        compound.putInt("format", NativeCubeSnapshot.CLIENT_BLOCK_ENTITY_FORMAT + 1);
        byte[] unknownFormat = encodeCompound(compound);
        rejected(() -> NativeCubeSnapshot.decode(unknownFormat, palettes), "unknown native cube format");
        compound.putInt("format", NativeCubeSnapshot.FORMAT);
        compound.putInt("cube_y", Integer.MAX_VALUE);
        byte[] invalidPosition = encodeCompound(compound);
        rejected(() -> NativeCubeSnapshot.decode(invalidPosition, palettes), "overflowing absolute cube coordinates");
        NeptuneMod.LOGGER.info("NATIVE CUBE PAYLOAD REJECTION PASS: empty/oversized/trailing/version/coordinate bounds; no silent fallback palette");
    }

    private static byte[] encodeCompound(net.minecraft.nbt.NbtCompound compound) throws IOException {
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompound(compound, new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    @FunctionalInterface private interface IoAction { void run() throws IOException; }
    private static void rejected(IoAction action, String reason) throws IOException {
        try { action.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Native cube must reject " + reason);
    }
    private static void require(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }
}
