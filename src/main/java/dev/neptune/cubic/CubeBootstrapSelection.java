package dev.neptune.cubic;

import com.google.gson.Gson;
import dev.neptune.config.CubeInterestSettings;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Optional;

/** Explicit opt-in for reopening an existing palette dataset, separate from Normal-world generation. */
public record CubeBootstrapSelection(int format, String source, CubeWorldDefinition definition,
    CubeInterestSettings visual, CubeInterestSettings physics, CubeRoleBudgets roles,
    CubeResidency.Limits residency, long diskBytes, long timeoutNanos, CubeGeographicSettings geography, dev.neptune.config.CubePlayerEditSettings playerEdits,
    dev.neptune.config.CubeItemSettings items) {
    private static final Gson JSON = new Gson();
    public static final String EXISTING_PALETTES = "existing-palettes-v1";
    public static final String GEOGRAPHIC = "geographic-base-v1";
    public static final String SURVIVAL_GEOGRAPHIC = "geographic-player-edits-v1";
    public static final String ITEM_GEOGRAPHIC = "geographic-cube-items-v2";
    public static final String MINING_GEOGRAPHIC = "geographic-cube-mining-v1";
    public static final String NATIVE_RESOURCE_GEOGRAPHIC = "geographic-native-resources-v1";
    public static final String TREE_GEOGRAPHIC = "geographic-native-trees-v1";
    public CubeBootstrapSelection(int format, String source, CubeWorldDefinition definition, CubeInterestSettings visual,
        CubeInterestSettings physics, CubeRoleBudgets roles, CubeResidency.Limits residency, long diskBytes, long timeoutNanos,
        CubeGeographicSettings geography, dev.neptune.config.CubePlayerEditSettings playerEdits) {
        this(format, source, definition, visual, physics, roles, residency, diskBytes, timeoutNanos, geography, playerEdits, null);
    }
    public CubeBootstrapSelection(int format, String source, CubeWorldDefinition definition, CubeInterestSettings visual,
        CubeInterestSettings physics, CubeRoleBudgets roles, CubeResidency.Limits residency, long diskBytes, long timeoutNanos, CubeGeographicSettings geography) {
        this(format, source, definition, visual, physics, roles, residency, diskBytes, timeoutNanos, geography, null);
    }
    public CubeBootstrapSelection(int format, String source, CubeWorldDefinition definition, CubeInterestSettings visual,
        CubeInterestSettings physics, CubeRoleBudgets roles, CubeResidency.Limits residency, long diskBytes, long timeoutNanos) {
        this(format, source, definition, visual, physics, roles, residency, diskBytes, timeoutNanos, null);
    }
    public CubeBootstrapSelection {
        Objects.requireNonNull(definition); Objects.requireNonNull(visual); Objects.requireNonNull(physics);
        Objects.requireNonNull(roles); Objects.requireNonNull(residency);
        boolean savedPalettes = format == 1 && EXISTING_PALETTES.equals(source) && geography == null && playerEdits == null && items == null;
        boolean geographic = (format == 2 && GEOGRAPHIC.equals(source) && playerEdits == null && items == null
            || format == 3 && SURVIVAL_GEOGRAPHIC.equals(source) && playerEdits != null && items == null
            || format == 4 && ITEM_GEOGRAPHIC.equals(source) && playerEdits != null && items != null
            || format == 5 && MINING_GEOGRAPHIC.equals(source) && playerEdits != null && items != null
            || format == 6 && NATIVE_RESOURCE_GEOGRAPHIC.equals(source) && playerEdits != null && items != null
            || format == 7 && TREE_GEOGRAPHIC.equals(source) && playerEdits != null && items != null) && geography != null;
        if ((!savedPalettes && !geographic) || diskBytes < 8192 || timeoutNanos < 1000000000L
            || timeoutNanos > 120000000000L || residency.maximumCubeBytes() < 1048576 || residency.workingPerLoad() < 32L * 1048576
            || visual.maximumTrackedCubes() > roles.visualCubes() || physics.maximumTrackedCubes() > roles.physicsCubes()) {
            throw new IllegalArgumentException("Unsupported or under-budget cube bootstrap selection");
        }
        if (geographic) {
            if ((format == 7) != (geography.trees() != null)) { throw new IllegalArgumentException("Native tree source capability/settings differ"); }
            if ((format == 5 || format == 6 || format == 7) && items.diskBytes() < 2L * items.batchBytes() + CubeItemTransferJournal.diskBytes(items.payloadBytes(), true) + 1048576) {
                throw new IllegalArgumentException("Mining replay exceeds saved component disk reservation");
            }
            if (diskBytes - (playerEdits == null ? 0 : playerEdits.diskBytes()) - (items == null ? 0 : items.diskBytes()) < 8192) { throw new IllegalArgumentException("Components exceed world disk budget"); }
            if (items != null && (2L * physics.horizontalDistance() + 1) * (2L * physics.horizontalDistance() + 1) * (2L * physics.verticalDistance() + 1) > items.maximumCubes() / 2) {
                throw new IllegalArgumentException("Item residency must cover simulation and retiring cube windows");
            }
            geography.requireDefinition(definition);
            if ((2L * visual.horizontalDistance() + 1) * (2L * visual.horizontalDistance() + 1) > geography.maximumSkyColumns()
                || roles.visualBytes() <= geography.maximumSkyColumns() * CubeSkyColumn.RESIDENT_BYTES) {
                throw new IllegalArgumentException("Geographic view exceeds sky or client byte reservation");
            }
        }
    }
    public static Path directory(Path worldRoot) { return worldRoot.resolve("neptune").resolve("cubes"); }
    public static Path playerEditsDirectory(Path worldRoot) { return worldRoot.resolve("neptune").resolve("player-edits-v1"); }
    private static Path marker(Path worldRoot) { return worldRoot.resolve("neptune").resolve("cubic-bootstrap.json"); }
    private static boolean itemDataExists(Path worldRoot) {
        return Files.exists(worldRoot.resolve("neptune/cube-items-v1/records/world.json")) || Files.exists(worldRoot.resolve("neptune/cube-items-v2/records/world.json"))
            || Files.exists(worldRoot.resolve("neptune/item-transfers-v1/world.json"));
    }
    private static void checkPaths(Path root) throws IOException {
        if (Files.isSymbolicLink(root.resolve("neptune")) || Files.isSymbolicLink(directory(root)) || Files.isSymbolicLink(marker(root))
            || Files.isSymbolicLink(playerEditsDirectory(root)) || Files.isSymbolicLink(playerEditsDirectory(root).resolve("pending.bin"))) {
            throw new IOException("Cubic bootstrap paths cannot be symbolic links");
        }
    }
    public static Optional<CubeBootstrapSelection> read(Path worldRoot) throws IOException {
        checkPaths(worldRoot);
        var path = marker(worldRoot);
        if (!Files.exists(path)) {
            if (itemDataExists(worldRoot)) { throw new IOException("Independent item components have no source descriptor; refusing to recreate one"); }
            if (Files.exists(playerEditsDirectory(worldRoot).resolve("pending.bin"))) { throw new IOException("Pending inventory edit has no source descriptor; refusing to recreate one"); }
            return Optional.empty();
        }
        if (Files.size(path) > 65536) { throw new IOException("Oversized cubic bootstrap selection"); }
        try {
            var selected = Objects.requireNonNull(JSON.fromJson(Files.readString(path), CubeBootstrapSelection.class));
            if (selected.format() < 7 && Files.size(path) > 16384) { throw new IOException("Oversized legacy cubic bootstrap selection"); }
            if (selected.items() == null && itemDataExists(worldRoot)) { throw new IOException("Independent item components cannot be opened by an older source mode"); }
            if (selected.playerEdits() == null && Files.exists(playerEditsDirectory(worldRoot).resolve("pending.bin"))) {
                throw new IOException("Pending inventory edit cannot be opened by a palette-only source mode");
            }
            return Optional.of(selected);
        } catch (RuntimeException failure) { throw new IOException("Invalid cubic bootstrap selection; no automatic conversion", failure); }
    }
    public void writeNew(Path worldRoot) throws IOException {
        checkPaths(worldRoot);
        var manifest = directory(worldRoot).resolve("world.json");
        if (!Files.isRegularFile(manifest) || Files.isSymbolicLink(manifest) || Files.size(manifest) > 8192) { throw new IOException("Create the explicitly selected cube dataset before publishing its bootstrap marker"); }
        try {
            var saved = com.google.gson.JsonParser.parseString(Files.readString(manifest)).getAsJsonObject();
            if (saved.get("format").getAsInt() != 1 || saved.get("cubeSize").getAsInt() != CubePosition.SIZE
                || !definition.equals(JSON.fromJson(saved.get("definition"), CubeWorldDefinition.class))) { throw new IOException("Bootstrap selection differs from its cube dataset"); }
        } catch (RuntimeException failure) { throw new IOException("Invalid existing cube dataset manifest", failure); }
        byte[] bytes = JSON.toJson(this).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length > (format == 7 ? 65536 : 16384)) { throw new IOException("Oversized cubic bootstrap selection"); }
        try (var publication = FileChannel.open(marker(worldRoot).getParent().resolve("bootstrap.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            try (var claim = publication.tryLock()) {
                if (claim == null) { throw new IOException("Another bootstrap publisher owns this world"); }
                if (Files.exists(marker(worldRoot))) { throw new IOException("Cubic bootstrap selection already exists; no automatic replacement"); }
                var temporary = Files.createTempFile(marker(worldRoot).getParent(), "bootstrap-", ".tmp");
                try {
                    Files.write(temporary, bytes);
                    try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) { channel.force(true); }
                    Files.move(temporary, marker(worldRoot), StandardCopyOption.ATOMIC_MOVE);
                } finally { Files.deleteIfExists(temporary); }
            } catch (java.nio.channels.OverlappingFileLockException collision) { throw new IOException("Another bootstrap publisher owns this world", collision); }
        }
    }
}
