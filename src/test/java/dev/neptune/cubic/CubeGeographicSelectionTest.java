package dev.neptune.cubic;

import dev.neptune.config.CubeInterestSettings;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicTerrain;
import dev.neptune.landscape.RegionalSettings;
import dev.neptune.glaciation.SurfaceSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

class CubeGeographicSelectionTest {
    @TempDir Path root;
    private CubeGeographicSettings settings() {
        return new CubeGeographicSettings(1, "1.21.11", GenerationSettings.cubicDefaults(47), 512,
            RegionalSettings.defaults(), SurfaceSettings.defaults(), GeographicTerrain.Limits.defaults(),
            new CubeResidency.Limits(32 * 5120, 5120, 64L * 1048576, 32L * 1048576, 2, 32, 128), 128 * 5120, 32, 3600000000000L);
    }
    private CubeBootstrapSelection selection() {
        var profile = new CubeInterestSettings(1, 1, 128, 2, 4, 128, 8, 16);
        return new CubeBootstrapSelection(2, CubeBootstrapSelection.GEOGRAPHIC, CubeWorldDefinition.proposedPrimary(47, "geographic-identity-test"),
            profile, profile, new CubeRoleBudgets(128, 16L * 1048576, 128, 16L * 1048576),
            new CubeResidency.Limits(16L * 1048576, 1048576, 64L * 1048576, 32L * 1048576, 2, 32, 256),
            32L * 1048576, 30000000000L, settings());
    }
    @Test void savesCompleteGeographicSettingsWithoutChangingDatasetIdentity() throws Exception {
        var selection = selection();
        try (var ignored = new CubeFileStore(CubeBootstrapSelection.directory(root), selection.definition(), selection.diskBytes(), 65536)) { }
        selection.writeNew(root);
        assertEquals(selection, CubeBootstrapSelection.read(root).orElseThrow());
        assertEquals(3600000000000L, CubeBootstrapSelection.read(root).orElseThrow().geography().initializationTimeoutNanos());
        var original = Files.readAllBytes(root.resolve("neptune/cubic-bootstrap.json"));
        assertThrows(IOException.class, () -> selection.writeNew(root));
        assertArrayEquals(original, Files.readAllBytes(root.resolve("neptune/cubic-bootstrap.json")));
    }
    @Test void sourceModesCannotImplicitlyAdoptOrDiscardGeometry() {
        var s = selection();
        assertThrows(IllegalArgumentException.class, () -> new CubeBootstrapSelection(2, s.source(), s.definition(), s.visual(), s.physics(), s.roles(), s.residency(), s.diskBytes(), s.timeoutNanos()));
        assertThrows(IllegalArgumentException.class, () -> new CubeBootstrapSelection(1, CubeBootstrapSelection.EXISTING_PALETTES, s.definition(), s.visual(), s.physics(), s.roles(), s.residency(), s.diskBytes(), s.timeoutNanos(), s.geography()));
        assertThrows(IllegalArgumentException.class, () -> settings().requireDefinition(CubeWorldDefinition.proposedPrimary(48, "wrong-seed")));
    }
    @Test void unsupportedMinecraftAndColumnGeometryCannotBecomeGeographicSources() {
        var s = settings();
        assertThrows(IllegalArgumentException.class, () -> new CubeGeographicSettings(1, "1.21.10", s.generation(), s.landscapeSpacing(), s.regional(), s.surface(), s.reference(), s.sky(), s.retainedSkyBytes(), s.maximumSkyColumns(), s.initializationTimeoutNanos()));
        assertThrows(IllegalArgumentException.class, () -> new CubeGeographicSettings(1, s.minecraft(), GenerationSettings.defaults(47), s.landscapeSpacing(), s.regional(), s.surface(), s.reference(), s.sky(), s.retainedSkyBytes(), s.maximumSkyColumns(), s.initializationTimeoutNanos()));
        assertTrue(s.logicalModelBytes() > 200L * 1048576);
    }
    @Test void itemAndMiningSourcesKeepTheirExplicitModesAcrossDiskReopen() throws Exception {
        var s = selection();
        for (int mode : new int[]{4, 5, 6}) {
            var value = new CubeBootstrapSelection(mode, mode == 4 ? CubeBootstrapSelection.ITEM_GEOGRAPHIC : mode == 5 ? CubeBootstrapSelection.MINING_GEOGRAPHIC : CubeBootstrapSelection.NATIVE_RESOURCE_GEOGRAPHIC,
                s.definition(), s.visual(), s.physics(), s.roles(), s.residency(), 1024L * 1048576, s.timeoutNanos(), s.geography(),
                dev.neptune.config.CubePlayerEditSettings.defaults(), dev.neptune.config.CubeItemSettings.defaults());
            var directory = root.resolve("source" + mode);
            try (var ignored = new CubeFileStore(CubeBootstrapSelection.directory(directory), s.definition(), value.diskBytes(), 65536)) { }
            value.writeNew(directory); assertEquals(value, CubeBootstrapSelection.read(directory).orElseThrow());
        }
    }
    @Test void forestSourceRetainsFrozenConfigurationsAndRefusesCapabilityDowngrades() throws Exception {
        var s = selection(); var old = settings();
        var trees = new CubeTreeSettings(1, 8, 12, 24, 8192, java.util.Collections.nCopies(6, "{\"frozen\":1}"));
        var forest = new CubeGeographicSettings(2, old.minecraft(), old.generation(), old.landscapeSpacing(), old.regional(), old.surface(), old.reference(),
            old.sky(), old.retainedSkyBytes(), old.maximumSkyColumns(), old.initializationTimeoutNanos(), trees);
        var value = new CubeBootstrapSelection(7, CubeBootstrapSelection.TREE_GEOGRAPHIC, s.definition(), s.visual(), s.physics(), s.roles(), s.residency(),
            1024L * 1048576, s.timeoutNanos(), forest, dev.neptune.config.CubePlayerEditSettings.defaults(), dev.neptune.config.CubeItemSettings.defaults());
        try (var ignored = new CubeFileStore(CubeBootstrapSelection.directory(root), value.definition(), value.diskBytes(), 65536)) { }
        value.writeNew(root);
        assertEquals(value, CubeBootstrapSelection.read(root).orElseThrow());
        assertEquals(trees, CubeBootstrapSelection.read(root).orElseThrow().geography().trees());
        assertThrows(IllegalArgumentException.class, () -> new CubeBootstrapSelection(6, CubeBootstrapSelection.NATIVE_RESOURCE_GEOGRAPHIC, s.definition(),
            s.visual(), s.physics(), s.roles(), s.residency(), value.diskBytes(), s.timeoutNanos(), forest, value.playerEdits(), value.items()));
        assertThrows(IllegalArgumentException.class, () -> new CubeBootstrapSelection(7, CubeBootstrapSelection.TREE_GEOGRAPHIC, s.definition(),
            s.visual(), s.physics(), s.roles(), s.residency(), value.diskBytes(), s.timeoutNanos(), old, value.playerEdits(), value.items()));
    }
}
