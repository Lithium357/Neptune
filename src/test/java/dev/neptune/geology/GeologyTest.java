package dev.neptune.geology;

import dev.neptune.blocks.BlockCatalog;
import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeResult;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.FixedMath;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GridRequest;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static dev.neptune.geology.GeologicalMaterial.*;
import static org.junit.jupiter.api.Assertions.*;

class GeologyTest {
    @Test
    void sedimentsFormThickContinuousLayersAndTheirMetamorphicCounterparts() {
        var column = new GeologyReference.Column(1000, Integer.MIN_VALUE, 0, 100, 800, 0, 0, 0, 0, -1000, 0, 32);
        for (int y = 0; y < 64; y++) { assertEquals(LIMESTONE, column.at(0, y, 0, 48, 177)); }
        for (int y = 64; y < 96; y++) { assertEquals(SHALE, column.at(0, y, 0, 48, 177)); }
        for (int y = 96; y < 128; y++) { assertEquals(CALCITE, column.at(0, y, 0, 48, 177)); }
        assertEquals(CALCITE, column.at(0, -1, 0, 48, 177));
        assertEquals(MARBLE, GeologyReference.metamorphose(LIMESTONE, 800));
        assertEquals(SLATE, GeologyReference.metamorphose(SHALE, 600));
        assertEquals(SCHIST, GeologyReference.metamorphose(SHALE, 900));
        assertEquals(QUARTZITE, GeologyReference.metamorphose(SANDSTONE, 700));
        assertEquals(LIMESTONE, GeologyReference.metamorphose(LIMESTONE, 400));
    }

    @Test
    void volcanicAndSpringMaterialsRespectTheirContexts() {
        var volcano = new GeologyReference.Column(1000, Integer.MIN_VALUE, 0, 100, 800, 2, 300, 900, 1, 0, 0, 32);
        assertEquals(SCORIA, volcano.at(0, 960, 0, 48, 177));
        assertEquals(BASALT, volcano.at(0, 0, 0, 48, 177));
        assertNotEquals(BASALT, volcano.at(0, -1800, 0, 48, 177));
        var arc = new GeologyReference.Column(1500, Integer.MIN_VALUE, 0, 100, 800, 2, 800, 900, 0, 1000, 0, 32);
        assertEquals(BASALT, arc.at(0, 1400, 0, 48, 177));
        assertNotEquals(BASALT, arc.at(0, 0, 0, 48, 177));
        assertEquals(AIR, volcano.at(0, 1001, 0, 48, 177));
        var shore = new GeologyReference.Column(50, Integer.MIN_VALUE, 0, 100, 800, 2, 0, 900, 1, 0, 0, 32);
        assertEquals(BLACK_VOLCANIC_SAND, shore.at(0, 50, 0, 48, 177));
        var wet = new GeologyReference.Column(100, 102, 256, 100, 900, 0, 0, 0, 0, -1000, 0, 32);
        var dry = new GeologyReference.Column(100, Integer.MIN_VALUE, 256, 100, 900, 0, 0, 0, 0, -1000, 0, 32);
        boolean spring = false;
        for (int z = -4096; z < 4096 && !spring; z += 512) {
            for (int x = -4096; x < 4096 && !spring; x += 128) {
                if (FixedMath.preciseNoise(x, z, 512, 307, 177) > 18000) {
                    assertEquals(TRAVERTINE, wet.at(x, 100, z, 48, 177));
                    assertNotEquals(TRAVERTINE, dry.at(x, 100, z, 48, 177));
                    spring = true;
                }
            }
        }
        assertTrue(spring);
        for (var material : GeologicalMaterial.values()) {
            if (material.blockId().startsWith("neptune:")) { assertNotNull(BlockCatalog.definition(material.blockId().substring(8))); }
            assertFalse(material.blockId().endsWith("_ore"));
        }
    }

    @Test
    void fullHeightChunkFitsTheBoundedVolumeAndRequestsAreImmutable() {
        var settings = GenerationSettings.defaults(-1);
        var grid = new GridRequest(-16, -16, 1, 16, 16);
        int[] columns = new int[256 * GeologyRequest.STRIDE];
        for (int index = 0; index < 256; index++) {
            columns[index * GeologyRequest.STRIDE] = 200;
            columns[index * GeologyRequest.STRIDE + GeologyRequest.WATER] = Integer.MIN_VALUE;
            columns[index * GeologyRequest.STRIDE + GeologyRequest.PRECIPITATION] = 800;
        }
        var request = new GeologyRequest(settings, grid, columns, -2032, 4064, 1, false);
        assertEquals(1040384, request.outputElements());
        columns[0] = 1900;
        request.columns()[0] = 2000;
        assertEquals(200, request.columns()[0]);
        int[] values = GeologyReference.calculate(request);
        assertEquals(AIR.ordinal(), values[values.length - 1]);
        assertTrue(Arrays.stream(values).allMatch(value -> value >= 0 && value < GeologicalMaterial.values().length));
        var truncated = new GeologyRequest(settings, grid, request.columns(), -2032, 2233, 1, false);
        int[] solidInterval = GeologyReference.calculate(truncated);
        assertArrayEquals(Arrays.copyOf(values, solidInterval.length), solidInterval);
        assertTrue(Arrays.stream(values, solidInterval.length, values.length).allMatch(value -> value == AIR.ordinal()));
        int[] invalidPlate = request.columns();
        invalidPlate[GeologyRequest.PLATE] = settings.plates();
        assertThrows(IllegalArgumentException.class, () -> new GeologyRequest(settings, grid, invalidPlate, -2032, 4064, 1, false));
        var tightBudget = new java.util.Properties();
        tightBudget.setProperty("geography.workingMiB", "4");
        var tightSettings = GenerationSettings.fromProperties(tightBudget, -1);
        assertThrows(IllegalArgumentException.class, () -> new GeologyRequest(tightSettings, grid, request.columns(), -2032, 4064, 1, false));
        assertThrows(IllegalArgumentException.class, () -> new GeologyRequest(settings, new GridRequest(0, 0, 1, 17, 16), new int[17 * 16 * GeologyRequest.STRIDE], -2032, 4064, 1, false));
    }

    @Test
    void unavailableGpuRetriesTheActualGeologicalVolume() {
        var request = new GeologyRequest(GenerationSettings.defaults(177), new GridRequest(-1, -1, 16, 1, 1),
            new int[]{100, Integer.MIN_VALUE, 0, 100, 800, 0, 0, 0, 0, 0, 100, 0}, 0, 64, 4, true);
        boolean[] closed = {false};
        ComputeBackend unsupported = new ComputeBackend() {
            public String name() { return "GPU without geology"; }
            public ComputeResult hash(int[] values, int seed) { throw new AssertionError("Wrong operation"); }
            public void close() { closed[0] = true; }
        };
        try (var backend = ComputeSelection.open(ComputeOptions.defaults(), () -> unsupported, ignored -> { })) {
            assertArrayEquals(GeologyReference.calculate(request), backend.geology(request).values());
            assertTrue(closed[0]);
        }
    }
}
