package dev.neptune.network.cubic;

import dev.neptune.cubic.*;
import dev.neptune.lighting.CubeLightEngine;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class CubeStreamSkyTest {
    private static final CubeWorldDefinition WORLD = CubeWorldDefinition.proposedPrimary(7, "sky-stream-test");
    private static final CubeLightEngine.Bounds HIGH = new CubeLightEngine.Bounds(1, 9048, 1, 8, 8, 8);
    private static CubeSkyColumn column(int x, int z, int height) {
        int[] heights = new int[256]; Arrays.fill(heights, height); return new CubeSkyColumn(x, z, heights);
    }
    @Test void orderedMetadataIsImmutableAndEditInvalidationRetiresAllElevations() {
        var state = new CubeStreamState<String>(3, 8192, value -> 100L);
        state.begin("minecraft:overworld", 1, WORLD);
        int[] heights = new int[256]; Arrays.fill(heights, 8999);
        var column = new CubeSkyColumn(0, 0, heights);
        heights[0] = 12000; column.blockers()[0] = 12000;
        assertTrue(state.putSky(1, 1, column));
        var old = state.skyExterior(HIGH).orElseThrow();
        assertEquals(15, old.minimum().sky(CubeLightEngine.Face.UP, 0));
        assertTrue(state.forgetSky(1, 2, 0, 0));
        assertTrue(state.skyExterior(HIGH).isEmpty());
        assertFalse(state.putSky(1, 1, column));
        assertTrue(state.putSky(1, 3, column(0, 0, 11000)));
        var roof = state.skyExterior(HIGH).orElseThrow();
        assertEquals(0, roof.minimum().sky(CubeLightEngine.Face.UP, 0));
        assertEquals(14, roof.maximum().sky(CubeLightEngine.Face.UP, 0));
        assertEquals(15, roof.maximum().block(CubeLightEngine.Face.UP, 0));
        assertEquals(15, old.minimum().sky(CubeLightEngine.Face.UP, 0));
        assertTrue(state.put(1, 4, CubeRole.PHYSICS, new CubePosition(0, -685, 0), "physics"));
        assertEquals(1, state.skyColumns());
        assertTrue(state.put(1, 5, new CubePosition(0, -685, 0), "first visual residency"));
        assertEquals(1, state.skyColumns());
        assertTrue(state.put(1, 6, new CubePosition(0, -685, 0), "edited replacement"));
        assertEquals(0, state.skyColumns()); assertTrue(state.skyExterior(HIGH).isEmpty());
    }
    @Test void verticalResidencyAndReentryDoNotChangeTheCertifiedWorldColumn() {
        var state = new CubeStreamState<String>(8, 8192, value -> 100L);
        var below = new CubePosition(0, 3, 0); var above = new CubePosition(0, 4, 0);
        state.begin("minecraft:overworld", 1, WORLD);
        state.put(1, 1, above, "resident terrain");
        state.putSky(1, 2, column(0, 0, 69));
        assertTrue(state.put(1, 3, below, "newly loaded lower cube"));
        assertEquals(1, state.skyColumns(), "Loading an existing part of the world does not edit its full-column proof");
        assertEquals(2248, state.metrics().residentBytes());
        assertTrue(state.forget(1, 4, below));
        assertTrue(state.put(1, 5, below, "reloaded existing lower cube"));
        assertEquals(1, state.skyColumns(), "Independent vertical unloading/reentry retains the world-owned proof");
        assertTrue(state.put(1, 6, CubeRole.PHYSICS, below, "physics ownership"));
        assertEquals(1, state.skyColumns());
        assertTrue(state.put(1, 7, below, "actual visual replacement"));
        assertEquals(0, state.skyColumns(), "Replacing existing terrain still invalidates every elevation");
        assertTrue(state.putSky(1, 8, column(0, 0, 70)));
        assertTrue(state.forgetSky(1, 9, 0, 0));
        assertTrue(state.skyExterior(HIGH).isEmpty(), "Explicit server retirement remains authoritative");
    }
    @Test void metadataSharesBytesButHasIndependentBoundedCountAndAtomicAdmission() {
        var state = new CubeStreamState<String>(2, 4200, value -> 200L);
        state.begin("minecraft:overworld", 1, WORLD);
        state.putSky(1, 1, column(0, 0, -12289));
        state.putSky(1, 2, column(1, 0, -12289));
        assertEquals(4096, state.metrics().residentBytes());
        assertThrows(IllegalStateException.class, () -> state.putSky(1, 3, column(2, 0, 0)));
        assertThrows(IllegalStateException.class, () -> state.put(1, 3, new CubePosition(0, 0, 0), "cannot fit"));
        assertEquals(2, state.lastSequence()); assertEquals(2, state.skyColumns());
        assertTrue(state.putSky(1, 3, column(0, 0, 48)));
        assertEquals(4096, state.metrics().residentBytes());
        state.forgetSky(1, 4, 1, 0);
        assertTrue(state.put(1, 5, new CubePosition(1, 0, 0), "fits"));
        assertEquals(2248, state.metrics().residentBytes());
    }
    @Test void invalidAndGappedMetadataCannotAdvanceOrResurrectSessions() {
        var state = new CubeStreamState<String>(4, 8192, value -> 1L);
        state.begin("minecraft:overworld", 5, WORLD);
        assertThrows(IllegalArgumentException.class, () -> state.putSky(5, 1, column(0, 0, 12288)));
        assertThrows(IllegalArgumentException.class, () -> state.putSky(5, 1, column(0, 0, -12290)));
        assertThrows(IllegalArgumentException.class, () -> state.putSky(5, 1, column(1000000, 0, 0)));
        assertThrows(IllegalStateException.class, () -> state.putSky(5, 2, column(0, 0, 0)));
        assertEquals(0, state.lastSequence()); assertEquals(0, state.metrics().residentBytes());
        state.putSky(5, 1, column(0, 0, 0)); state.end(5, 2);
        assertEquals(0, state.skyColumns()); assertTrue(state.skyExterior(HIGH).isEmpty());
        assertFalse(state.putSky(5, 3, column(0, 0, 0)));
        state.begin("minecraft:overworld", 6, WORLD);
        assertFalse(state.putSky(5, 1, column(0, 0, 0)));
        state.putSky(6, 1, column(0, 0, 0)); state.reset();
        assertEquals(0, state.skyColumns()); assertEquals(0, state.metrics().residentBytes());
    }
    @Test void incompleteRayCoverageIsUnknownAndOutsideHorizontalBorderIsExplicitAir() {
        var state = new CubeStreamState<String>(16, 65536, value -> 1L);
        state.begin("minecraft:overworld", 1, WORLD);
        state.putSky(1, 1, column(0, 0, -12289));
        assertTrue(state.skyExterior(new CubeLightEngine.Bounds(0, -10952, 0, 16, 16, 16)).isEmpty());
        var edge = new CubeLightEngine.Bounds(-125010, -10952, -125010, 2, 2, 2);
        assertEquals(15, state.skyExterior(edge).orElseThrow().minimum().sky(CubeLightEngine.Face.UP, 0));
        assertThrows(IllegalArgumentException.class, () -> new CubeSkyColumn(0, 0, new int[255]));
    }
}
