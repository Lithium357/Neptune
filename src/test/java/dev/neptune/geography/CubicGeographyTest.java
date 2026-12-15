package dev.neptune.geography;

import com.google.gson.Gson;
import dev.neptune.compute.CpuBackend;
import dev.neptune.geology.GeologyRequest;
import dev.neptune.glaciation.GlacialDataset;
import dev.neptune.glaciation.GlacialStore;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.LandscapeField;
import dev.neptune.storage.GeographicStore;
import dev.neptune.storage.TileKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

class CubicGeographyTest {
    @TempDir Path directory;

    @Test void newProfileIsExplicitAndOldJsonKeepsItsOriginalProfile() {
        var settings = GenerationSettings.cubicDefaults(177);
        assertTrue(settings.cubic()); assertEquals(-12288, settings.minY()); assertEquals(12287, settings.maximumY());
        assertEquals(9048, settings.maximumTerrainY()); assertEquals(11000, settings.ocean().maximumDepth());
        assertTrue(settings.withSeed(7).cubic());
        var json = new Gson().toJsonTree(GenerationSettings.defaults(177)).getAsJsonObject(); json.remove("cubic");
        assertEquals(GenerationSettings.defaults(177), new Gson().fromJson(json, GenerationSettings.class));
        var properties = new Properties(); properties.setProperty("geography.cubic", "true");
        assertEquals(settings, GenerationSettings.fromProperties(properties, 177));
        assertThrows(IllegalArgumentException.class, () -> new GenerationSettings(177, 250000, 250000, -12288, 24576, 48,
            5, 24, 750, 128, 256, 256, 24576, 6, 16384, OceanProfile.cubicDefaults()));
    }

    @Test void legacyPlansAndSamplesMatchThePreChangeBinaryEvidence() throws Exception {
        long[] seeds = {1313165396L, 177L, -123456789012345L};
        String[] fingerprints = {"32639b35dc46449c777fb1b577dc15d3eed817479fe51891ed80455405ae6eb9",
            "aaa19aa70dc0c76234f2e0da37b84f805f1bcb067ee09b3ce2991d7a68dc3a34", "ee03074a7403471bda6ec76a3633c94976dcbad333cf78e620252002cc0cb6a4"};
        String[] checksums = {"d5d3caaf334abf9d5f4d703b46b329773fa499a06e2112367c4327c3ed90db7a",
            "88f72cdd1021ed27e682d55f0da134042b7df3d51ef51f872c226dd4d407e081", "e623a06826603c0adb72b481704b31d5e3c648eaade8760fac86aed904d624d4"};
        for (int seed = 0; seed < seeds.length; seed++) {
            var plan = GeographicPlan.create(GenerationSettings.defaults(seeds[seed]));
            assertEquals(11, plan.algorithmVersion()); assertEquals(fingerprints[seed], plan.fingerprint());
            var hash = MessageDigest.getInstance("SHA-256"); var bytes = ByteBuffer.allocate(GeoField.COUNT * 4); var point = new int[GeoField.COUNT];
            for (int z = 0; z < 128; z++) { for (int x = 0; x < 128; x++) {
                plan.sample(-125000 + x * 1953, -125000 + z * 1953, point, 0); bytes.clear();
                for (int value : point) { bytes.putInt(value); } hash.update(bytes.array());
            } }
            for (int x = 19480; x <= 19700; x++) {
                plan.sample(x, -95048, point, 0); bytes.clear(); for (int value : point) { bytes.putInt(value); } hash.update(bytes.array());
            }
            assertEquals(checksums[seed], HexFormat.of().formatHex(hash.digest()));
        }
    }

    @Test void revisedReliefIsReproducibleWithAnExplicitNewGeographicIdentity() {
        var old = GeographicPlan.create(GenerationSettings.defaults(1313165396));
        var plan = GeographicPlan.create(GenerationSettings.cubicDefaults(1313165396));
        assertEquals(13, plan.algorithmVersion()); assertNotEquals(old.fingerprint(), plan.fingerprint());
        var repeat = GeographicPlan.create(GenerationSettings.cubicDefaults(1313165396));
        assertArrayEquals(plan.packed(), repeat.packed()); assertEquals(plan.fingerprint(), repeat.fingerprint());
        var grid = new GridRequest(-125000, -125000, 1953, 128, 128);
        try (var cpu = new CpuBackend()) {
            int[] expected = cpu.geography(plan, grid).values(); var point = new int[GeoField.COUNT];
            int minimum = Integer.MAX_VALUE, maximum = Integer.MIN_VALUE;
            for (int cell = 128 * 128 - 1; cell >= 0; cell--) {
                int x = grid.originX() + cell % 128 * grid.spacing(), z = grid.originZ() + cell / 128 * grid.spacing();
                plan.sample(x, z, point, 0);
                for (int field = 0; field < GeoField.COUNT; field++) { assertEquals(expected[cell * GeoField.COUNT + field], point[field]); }
                assertTrue(point[GeoField.CONTINENT.ordinal()] >= -1 && point[GeoField.CONTINENT.ordinal()] < plan.settings().continents());
                assertTrue(point[GeoField.PLATE.ordinal()] >= 0 && point[GeoField.PLATE.ordinal()] < plan.settings().plates());
                if (point[GeoField.CONTINENT.ordinal()] < 0 && point[0] >= plan.settings().seaLevel()) {
                    assertNotEquals(0, point[GeoField.VOLCANIC_FEATURE.ordinal()], "Ocean land has an actual volcanic foundation, not detail-noise speckles");
                }
                minimum = Math.min(minimum, point[0]); maximum = Math.max(maximum, point[0]);
                assertTrue(point[0] >= -10952 && point[0] <= 9048);
            }
            assertTrue(minimum < -8000, "Actual deep ocean exceeds the historical range");
            assertTrue(maximum > 7000, "Actual mountain belts exceed the historical range");
        }
    }

    @Test void expandedClimateDrainageAndGlaciersPersistWithoutFixedHeightBuckets() throws Exception {
        var plan = GeographicPlan.create(GenerationSettings.cubicDefaults(1313165396));
        try (var cpu = new CpuBackend()) {
            var landscape = LandscapeDataset.generate(plan, 2048, cpu);
            var path = directory.resolve("cubic-glaciers.gz");
            var first = GlacialStore.open(path, landscape); var loaded = GlacialStore.open(path, landscape);
            int high = 0, deep = 0;
            for (int cell = 0; cell < landscape.width() * landscape.height(); cell++) {
                int elevation = landscape.value(LandscapeField.BASE_ELEVATION, cell);
                if (elevation > 7000) { high++; } if (elevation < -8000) { deep++; }
                for (int field = 0; field < GlacialDataset.FIELDS; field++) { assertEquals(first.value(field, cell), loaded.value(field, cell)); }
            }
            assertTrue(high > 0 && deep > 0);
            assertEquals(landscape.metrics().runoff(), landscape.metrics().outletRunoff());
            var sample = new LandscapeDataset.Sample(8500, Integer.MIN_VALUE, -250, 800, 0, 400,
                dev.neptune.landscape.LandscapeBiome.SNOWY_PEAKS, Integer.MIN_VALUE);
            assertEquals(8510, sample.erodedBy(10, 48, -12288, 12287, 9048).elevation());
        }
    }

    @Test void geographicManifestRejectsColumnIdentityAndRetainsExactCubicTileEdges() throws Exception {
        var plan = GeographicPlan.create(GenerationSettings.cubicDefaults(177));
        var path = directory.resolve("geography"); var key = new TileKey(64, -1, -1);
        try (var cpu = new CpuBackend()) {
            try (var store = new GeographicStore(path, plan, cpu)) { store.tile(key); }
            byte[] manifest = Files.readAllBytes(path.resolve("manifest.json"));
            assertThrows(java.io.IOException.class, () -> new GeographicStore(path, GeographicPlan.create(GenerationSettings.defaults(177)), cpu));
            assertArrayEquals(manifest, Files.readAllBytes(path.resolve("manifest.json")));
            try (var store = new GeographicStore(path, plan, cpu)) {
                var left = store.tile(key); var right = store.tile(new TileKey(64, 0, -1));
                for (int z = 0; z <= left.cells(); z++) { for (var field : GeoField.values()) { assertEquals(left.value(left.cells(), z, field), right.value(0, z, field)); } }
                assertEquals(1, store.metrics().loadedTiles());
            }
        }
    }

    @Test void geologyAcceptsOnlyTheRequestedSixteenVerticalLayersAtBothExtremes() {
        var settings = GenerationSettings.cubicDefaults(177); var grid = new GridRequest(0, 0, 1, 16, 16);
        try (var cpu = new CpuBackend()) {
            for (int origin : new int[]{9040, -10960}) {
                int[] columns = new int[256 * GeologyRequest.STRIDE];
                for (int cell = 0; cell < 256; cell++) { columns[cell * GeologyRequest.STRIDE] = origin + 8; columns[cell * GeologyRequest.STRIDE + 1] = 48; }
                var request = new GeologyRequest(settings, grid, columns, origin, 16, 1, false);
                assertEquals(4096, cpu.geology(request).values().length);
                assertTrue(request.estimatedWorkingBytes() < 256 * 1024);
            }
        }
    }
}
