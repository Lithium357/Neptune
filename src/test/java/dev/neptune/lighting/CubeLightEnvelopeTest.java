package dev.neptune.lighting;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class CubeLightEnvelopeTest {
    private static CubeLightEnvelope.Result solve(CubeLightEngine.Bounds bounds, CubeLightEngine.Bounds interior,
        byte[] opacity, byte[] emission, CubeLightEnvelope.Exterior exterior) {
        var input = new CubeLightEngine.Input(bounds, opacity, emission, new byte[bounds.cells()], exterior.minimum(), 17);
        return CubeLightEnvelope.solve(input, exterior, interior, CubeLightEnvelope.workingBytes(bounds));
    }
    @Test void unknownDirectSkyNeverBecomesAnAssumedOpenSkyValue() {
        var bounds = new CubeLightEngine.Bounds(-15, 9033, -15, 46, 46, 46);
        var core = new CubeLightEngine.Bounds(-1, 9047, -1, 18, 18, 18);
        var result = solve(bounds, core, new byte[bounds.cells()], new byte[bounds.cells()], CubeLightEnvelope.Exterior.unknown(bounds));
        assertTrue(result.field().isEmpty()); assertEquals(core.cells(), result.uncertainSkyCells()); assertEquals(0, result.uncertainBlockCells());
    }
    @Test void knownTopSkyAndUnknownOtherFacesCertifyOpenAirAndInteriorEmission() {
        var bounds = new CubeLightEngine.Bounds(-15, 9033, -15, 46, 46, 46);
        var core = new CubeLightEngine.Bounds(-1, 9047, -1, 18, 18, 18); var emission = new byte[bounds.cells()];
        emission[bounds.index(15, 15, 15)] = 15;
        var exterior = new CubeLightEnvelope.Exterior(CubeLightEngine.Boundary.skyAbove(bounds), CubeLightEnvelope.Exterior.unknown(bounds).maximum());
        var result = solve(bounds, core, new byte[bounds.cells()], emission, exterior);
        var field = result.field().orElseThrow();
        assertEquals(15, field.sky(0, 9048, 0)); assertEquals(15, field.block(0, 9048, 0)); assertEquals(14, field.block(1, 9048, 0));
        assertEquals(core, field.bounds()); assertEquals(17, field.sourceVersion());
        assertThrows(IllegalArgumentException.class, () -> field.sky(-2, 9048, 0));
        assertTrue(field.residentBytes() < result.workingBytes());
    }
    @Test void realWaterAttenuationCertifiesDarknessWithoutKnowingAnyExteriorFace() {
        var bounds = new CubeLightEngine.Bounds(-15, -10967, -15, 46, 46, 46);
        var core = new CubeLightEngine.Bounds(-1, -10953, -1, 18, 18, 18); var opacity = new byte[bounds.cells()]; Arrays.fill(opacity, (byte) 1);
        var field = solve(bounds, core, opacity, new byte[bounds.cells()], CubeLightEnvelope.Exterior.unknown(bounds)).field().orElseThrow();
        for (int y = 0; y < 18; y++) { for (int z = -1; z <= 16; z++) { for (int x = -1; x <= 16; x++) {
            assertEquals(0, field.sky(x, core.y() + y, z)); assertEquals(0, field.block(x, core.y() + y, z));
        } } }
    }
    @Test void insufficientHaloLeavesPossibleExteriorEmissionUnknown() {
        var bounds = new CubeLightEngine.Bounds(0, 0, 0, 29, 29, 29);
        var core = new CubeLightEngine.Bounds(13, 13, 13, 3, 3, 3); var opacity = new byte[bounds.cells()]; Arrays.fill(opacity, (byte) 1);
        var result = solve(bounds, core, opacity, new byte[bounds.cells()], CubeLightEnvelope.Exterior.unknown(bounds));
        assertTrue(result.field().isEmpty()); assertTrue(result.uncertainBlockCells() > 0); assertTrue(result.uncertainSkyCells() > 0);
    }
    @Test void capturedOpticsAndKnownBoundaryRemainImmutableAndVersioned() {
        var bounds = new CubeLightEngine.Bounds(0, -10952, 0, 1, 4, 1); var opacity = new byte[4]; Arrays.fill(opacity, (byte) 1);
        var boundary = CubeLightEngine.Boundary.skyAbove(bounds);
        var input = new CubeLightEngine.Input(bounds, opacity, new byte[4], new byte[4], boundary, 99); Arrays.fill(opacity, (byte) 15);
        var result = CubeLightEnvelope.solve(input, CubeLightEnvelope.Exterior.exact(boundary), bounds, CubeLightEnvelope.workingBytes(bounds));
        var field = result.field().orElseThrow(); assertEquals(14, field.sky(0, -10949, 0)); assertEquals(11, field.sky(0, -10952, 0));
        assertEquals(99, field.sourceVersion()); assertEquals(result.lower(), result.upper());
    }
    @Test void invertedBoundsMismatchedShapesAndUnbudgetedSolvesFailBeforeWork() {
        var bounds = new CubeLightEngine.Bounds(0, 0, 0, 16, 16, 16); var unknown = CubeLightEnvelope.Exterior.unknown(bounds);
        assertThrows(IllegalArgumentException.class, () -> new CubeLightEnvelope.Exterior(unknown.maximum(), unknown.minimum()));
        assertThrows(IllegalArgumentException.class, () -> new CubeLightEnvelope.Exterior(unknown.minimum(), CubeLightEngine.Boundary.dark(new CubeLightEngine.Bounds(1, 0, 0, 16, 16, 16))));
        var input = new CubeLightEngine.Input(bounds, new byte[bounds.cells()], new byte[bounds.cells()], new byte[bounds.cells()], unknown.minimum(), 1);
        assertThrows(IllegalArgumentException.class, () -> CubeLightEnvelope.solve(input, unknown, bounds, CubeLightEnvelope.workingBytes(bounds) - 1));
        assertThrows(IllegalArgumentException.class, () -> CubeLightEnvelope.solve(input, unknown, new CubeLightEngine.Bounds(-1, 0, 0, 16, 16, 16), Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> CubeLightEnvelope.solve(input, CubeLightEnvelope.Exterior.unknown(new CubeLightEngine.Bounds(0, 1, 0, 16, 16, 16)), bounds, Long.MAX_VALUE));
    }
    @Test void certifiedValuesMatchIndependentSolvesWithArbitraryActualBoundariesInsideTheIntervals() {
        var random = new java.util.Random(4193167); int certified = 0, uncertain = 0;
        var bounds = new CubeLightEngine.Bounds(-6, 9040, -6, 12, 12, 12);
        var core = new CubeLightEngine.Bounds(-2, 9044, -2, 4, 4, 4);
        for (int trial = 0; trial < 24; trial++) {
            var opacity = new byte[bounds.cells()]; var emission = new byte[bounds.cells()];
            for (int cell = 0; cell < bounds.cells(); cell++) {
                opacity[cell] = (byte) (trial % 3 == 0 ? 15 : trial % 3 == 1 ? 0 : random.nextInt(16));
                emission[cell] = (byte) random.nextInt(16);
            }
            var sky = new byte[3][6][]; var block = new byte[3][6][];
            for (var face : CubeLightEngine.Face.values()) {
                int f = face.ordinal(); for (int sample = 0; sample < 3; sample++) { sky[sample][f] = new byte[bounds.faceCells(face)]; block[sample][f] = new byte[bounds.faceCells(face)]; }
                for (int at = 0; at < bounds.faceCells(face); at++) {
                    int low = trial % 3 == 1 ? 0 : random.nextInt(16), high = trial % 3 == 1 ? 15 : low + random.nextInt(16 - low);
                    sky[0][f][at] = (byte) low; sky[1][f][at] = (byte) high; sky[2][f][at] = (byte) (low + random.nextInt(high - low + 1));
                    low = random.nextInt(16); high = low + random.nextInt(16 - low);
                    block[0][f][at] = (byte) low; block[1][f][at] = (byte) high; block[2][f][at] = (byte) (low + random.nextInt(high - low + 1));
                }
            }
            var lower = new CubeLightEngine.Boundary(bounds, sky[0], block[0]); var upper = new CubeLightEngine.Boundary(bounds, sky[1], block[1]);
            var actual = new CubeLightEngine.Boundary(bounds, sky[2], block[2]);
            var result = solve(bounds, core, opacity, emission, new CubeLightEnvelope.Exterior(lower, upper));
            var reference = CubeLightEngine.solve(new CubeLightEngine.Input(bounds, opacity, emission, new byte[bounds.cells()], actual, 17), CubeLightEngine.workingBytes(bounds));
            if (result.field().isEmpty()) { uncertain++; continue; }
            certified++;
            for (int y = 9044; y < 9048; y++) { for (int z = -2; z < 2; z++) { for (int x = -2; x < 2; x++) {
                assertEquals(reference.sky(x, y, z), result.field().orElseThrow().sky(x, y, z));
                assertEquals(reference.block(x, y, z), result.field().orElseThrow().block(x, y, z));
            } } }
        }
        assertTrue(certified >= 8 && uncertain >= 8);
    }
}
