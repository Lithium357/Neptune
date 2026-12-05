package dev.neptune.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientMemoryBudgetTest {
    @Test void twoGiBHeapCannotRequestTheCrashingThirtyTwoChunkLoad() {
        var plan = ClientMemoryBudget.plan(2 * 1073741824L, 32, 12, ClientMemorySettings.defaults());
        assertEquals(6, plan.renderDistance()); assertEquals(5, plan.simulationDistance()); assertEquals(2048, plan.heapMiB());
        assertEquals(3, ClientMemoryBudget.plan(2 * 1073741824L, 3, 5, ClientMemorySettings.defaults()).renderDistance());
    }
    @Test void settingsRoundTripAndExplicitOptOutAreRespected() {
        var properties = new java.util.Properties(); ClientMemorySettings.defaults().write(properties);
        assertEquals(ClientMemorySettings.defaults(), ClientMemorySettings.fromProperties(properties));
        var disabled = new ClientMemorySettings(false, 0, 0, 88);
        assertEquals(32, ClientMemoryBudget.plan(2 * 1073741824L, 32, 12, disabled).renderDistance());
        var capped = new ClientMemorySettings(true, 4, 5, 85);
        assertEquals(4, ClientMemoryBudget.plan(8 * 1073741824L, 32, 12, capped).renderDistance());
        assertThrows(IllegalArgumentException.class, () -> new ClientMemorySettings(true, 1, 0, 88));
        properties.setProperty("client.memorySafety", "treu");
        assertThrows(IllegalArgumentException.class, () -> ClientMemorySettings.fromProperties(properties));
    }
}
