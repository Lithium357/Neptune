package dev.neptune.lighting;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class CubeLightEngineTest {
    private static CubeLightEngine.Field solve(CubeLightEngine.Bounds bounds, byte[] opacity, byte[] emission, byte[] blocked, CubeLightEngine.Boundary boundary) {
        return CubeLightEngine.solve(new CubeLightEngine.Input(bounds, opacity, emission, blocked, boundary, 1), CubeLightEngine.workingBytes(bounds));
    }
    @Test void directSkyAndOpaqueEmitterUseFullSignedCoordinates() {
        for (int y : new int[]{9048, -10952}) {
            var b = new CubeLightEngine.Bounds(-8, y - 8, -8, 16, 16, 16);
            var opacity = new byte[b.cells()]; var emission = new byte[b.cells()];
            opacity[b.index(8, 8, 8)] = 15; emission[b.index(8, 8, 8)] = 15;
            var light = solve(b, opacity, emission, new byte[b.cells()], CubeLightEngine.Boundary.skyAbove(b));
            assertEquals(15, light.block(0, y, 0)); assertEquals(14, light.block(1, y, 0));
            assertEquals(12, light.block(1, y + 1, 1)); assertEquals(15, light.sky(1, y - 7, 0));
            assertEquals(0, light.sky(0, y, 0)); assertFalse(light.visibleSky(0, y, 0));
            assertThrows(IllegalArgumentException.class, () -> light.block(0, y > 0 ? 856 : 1336, 0));
        }
    }
    @Test void waterStopsDirectSkyAndOrdinarySkyAttenuatesEveryStep() {
        var b = new CubeLightEngine.Bounds(0, 9040, 0, 1, 4, 1); var opacity = new byte[b.cells()]; opacity[b.index(0, 2, 0)] = 1;
        var light = solve(b, opacity, new byte[b.cells()], new byte[b.cells()], CubeLightEngine.Boundary.skyAbove(b));
        assertEquals(15, light.sky(0, 9043, 0)); assertEquals(14, light.sky(0, 9042, 0));
        assertEquals(13, light.sky(0, 9041, 0)); assertEquals(12, light.sky(0, 9040, 0)); assertFalse(light.visibleSky(0, 9042, 0));
    }
    @Test void faceOcclusionStopsLightEvenWhenScalarOpacityIsZero() {
        var b = new CubeLightEngine.Bounds(-2, -10952, 0, 5, 1, 1); var emission = new byte[5]; emission[0] = 15;
        var blocked = new byte[5]; blocked[1] = (byte) (1 << CubeLightEngine.Face.EAST.ordinal()); blocked[2] = (byte) (1 << CubeLightEngine.Face.WEST.ordinal());
        var light = solve(b, new byte[5], emission, blocked, CubeLightEngine.Boundary.dark(b));
        assertEquals(14, light.block(-1, -10952, 0)); assertEquals(0, light.block(0, -10952, 0));
        blocked[2] = 0;
        assertThrows(IllegalArgumentException.class, () -> new CubeLightEngine.Input(b, new byte[5], emission, blocked, CubeLightEngine.Boundary.dark(b), 1));
    }
    @Test void finiteRoofReceivesAttenuatedSideLight() {
        var b = new CubeLightEngine.Bounds(-4, 9040, -4, 9, 8, 9); var opacity = new byte[b.cells()];
        for (int z = 3; z <= 5; z++) { for (int x = 3; x <= 5; x++) { opacity[b.index(x, 4, z)] = 15; } }
        var light = solve(b, opacity, new byte[b.cells()], new byte[b.cells()], CubeLightEngine.Boundary.skyAbove(b));
        assertEquals(13, light.sky(0, 9043, 0)); assertEquals(15, light.sky(2, 9043, 0));
    }
    @Test void completeSkyOcclusionAndDarkExteriorNeverFabricateSky() {
        var b = new CubeLightEngine.Bounds(0, 0, 0, 5, 5, 5); var opacity = new byte[b.cells()];
        for (int z = 0; z < 5; z++) { for (int x = 0; x < 5; x++) { opacity[b.index(x, 3, z)] = 15; } }
        var light = solve(b, opacity, new byte[b.cells()], new byte[b.cells()], CubeLightEngine.Boundary.skyAbove(b));
        assertEquals(0, light.sky(2, 2, 2)); assertEquals(15, light.sky(2, 4, 2));
        light = solve(b, new byte[b.cells()], new byte[b.cells()], new byte[b.cells()], CubeLightEngine.Boundary.dark(b));
        assertEquals(0, light.sky(2, 2, 2)); assertEquals(0, light.block(2, 2, 2));
    }
    @Test void recomputationRemovesOldLightAndImmutableVersionsStaySeparate() {
        var b = new CubeLightEngine.Bounds(0, 0, 0, 16, 16, 16); var opacity = new byte[b.cells()]; var emission = new byte[b.cells()];
        emission[b.index(8, 8, 8)] = 15;
        var input = new CubeLightEngine.Input(b, opacity, emission, new byte[b.cells()], CubeLightEngine.Boundary.dark(b), 17);
        Arrays.fill(emission, (byte) 0); Arrays.fill(opacity, (byte) 15);
        var old = CubeLightEngine.solve(input, input.workingBytes());
        var changed = CubeLightEngine.solve(new CubeLightEngine.Input(b, opacity, emission, new byte[b.cells()], CubeLightEngine.Boundary.dark(b), 18), input.workingBytes());
        assertEquals(14, old.block(9, 8, 8)); assertEquals(0, changed.block(9, 8, 8));
        assertEquals(17, old.sourceVersion()); assertEquals(18, changed.sourceVersion());
    }
    @Test void queueAndWorkingMemoryAreBoundedBeforeSolverAllocation() {
        var b = new CubeLightEngine.Bounds(0, -10960, 0, 32, 32, 32); var emission = new byte[b.cells()]; Arrays.fill(emission, (byte) 15);
        var input = new CubeLightEngine.Input(b, new byte[b.cells()], emission, new byte[b.cells()], CubeLightEngine.Boundary.dark(b), 1);
        assertThrows(IllegalArgumentException.class, () -> CubeLightEngine.solve(input, input.workingBytes() - 1));
        var light = CubeLightEngine.solve(input, input.workingBytes());
        assertEquals(b.cells(), light.metrics().peakQueue()); assertEquals(15, light.block(16, -10952, 16));
        assertThrows(IllegalArgumentException.class, () -> new CubeLightEngine.Bounds(0, 0, 0, 250000, 24576, 250000));
        assertThrows(ArithmeticException.class, () -> new CubeLightEngine.Bounds(Integer.MAX_VALUE, 0, 0, 2, 1, 1));
    }
    @Test void everyBoundaryIsExplicitAndDefensivelyCopied() {
        var b = new CubeLightEngine.Bounds(0, 0, 0, 1, 3, 1); var sky = new byte[6][]; var block = new byte[6][];
        for (var face : CubeLightEngine.Face.values()) { sky[face.ordinal()] = new byte[b.faceCells(face)]; block[face.ordinal()] = new byte[b.faceCells(face)]; }
        sky[CubeLightEngine.Face.UP.ordinal()][0] = 8;
        var boundary = new CubeLightEngine.Boundary(b, sky, block); sky[CubeLightEngine.Face.UP.ordinal()][0] = 15;
        var light = solve(b, new byte[3], new byte[3], new byte[3], boundary);
        assertEquals(7, light.sky(0, 2, 0)); assertEquals(5, light.sky(0, 0, 0));
        sky[0] = null; assertThrows(IllegalArgumentException.class, () -> new CubeLightEngine.Boundary(b, sky, block));
        var invalid = new byte[3]; invalid[0] = -1;
        assertThrows(IllegalArgumentException.class, () -> new CubeLightEngine.Input(b, invalid, new byte[3], new byte[3], boundary, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubeLightEngine.Input(b, new byte[3], new byte[3], new byte[3], boundary, 0));
    }
    @Test void directSkyCanEnterAPartialCellAndBeBlockedAtItsLowerFace() {
        var b = new CubeLightEngine.Bounds(0, 0, 0, 1, 4, 1); var blocked = new byte[4];
        blocked[2] = (byte) (1 << CubeLightEngine.Face.DOWN.ordinal()); blocked[1] = (byte) (1 << CubeLightEngine.Face.UP.ordinal());
        var light = solve(b, new byte[4], new byte[4], blocked, CubeLightEngine.Boundary.skyAbove(b));
        assertEquals(15, light.sky(0, 2, 0)); assertEquals(0, light.sky(0, 1, 0));
    }
    @Test void independentlySolvedAdjacentCubesMatchKnownGlobalLightAtTheirSeam() {
        var whole = new CubeLightEngine.Bounds(-16, -16, -16, 64, 64, 64);
        var opacity = new byte[whole.cells()]; var emission = new byte[whole.cells()];
        emission[whole.index(31, 24, 24)] = 15; emission[whole.index(24, 31, 24)] = 15;
        var reference = solve(whole, opacity, emission, new byte[whole.cells()], CubeLightEngine.Boundary.skyAbove(whole));
        assertEquals(14, reference.block(16, 8, 8)); assertEquals(14, reference.block(8, 16, 8));
        for (int origin : new int[]{16, 0}) {
            var tile = new CubeLightEngine.Bounds(origin, 0, 0, 16, 16, 16); var tileEmission = new byte[tile.cells()];
            for (int y = 0; y < 16; y++) { for (int z = 0; z < 16; z++) { for (int x = 0; x < 16; x++) {
                tileEmission[tile.index(x, y, z)] = emission[whole.index(origin + x + 16, y + 16, z + 16)];
            } } }
            var field = solve(tile, new byte[tile.cells()], tileEmission, new byte[tile.cells()], CubeLightEngine.Boundary.capture(tile, reference::sky, reference::block));
            for (int y = 0; y < 16; y++) { for (int z = 0; z < 16; z++) { for (int x = origin; x < origin + 16; x++) {
                assertEquals(reference.sky(x, y, z), field.sky(x, y, z)); assertEquals(reference.block(x, y, z), field.block(x, y, z));
            } } }
        }
        var unavailable = new CubeLightEngine.Bounds(10000, 0, 0, 16, 16, 16);
        assertThrows(IllegalArgumentException.class, () -> CubeLightEngine.Boundary.capture(unavailable, reference::sky, reference::block));
    }
}
