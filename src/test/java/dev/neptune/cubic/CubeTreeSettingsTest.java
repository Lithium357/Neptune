package dev.neptune.cubic;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CubeTreeSettingsTest {
    private CubeTreeSettings settings() { return new CubeTreeSettings(1, 8, 12, 24, 8192, Collections.nCopies(6, "{\"native-test-configuration\":1}")); }
    @Test void frozenConfigurationAndGeometrySurviveRoundTripAndBindIdentity() {
        var original = settings(); var json = new Gson(); var loaded = json.fromJson(json.toJson(original), CubeTreeSettings.class);
        assertEquals(original, loaded); assertEquals(original.fingerprint("base"), loaded.fingerprint("base"));
        assertNotEquals(original.fingerprint("base"), loaded.fingerprint("other-base"));
        var changed = new ArrayList<>(original.configurations()); changed.set(2, "{\"native-test-configuration\":2}");
        assertNotEquals(original.fingerprint("base"), new CubeTreeSettings(1, 8, 12, 24, 8192, changed).fingerprint("base"));
        assertNotEquals(original.fingerprint("base"), new CubeTreeSettings(1, 12, 12, 24, 8192, original.configurations()).fingerprint("base"));
    }
    @Test void malformedBudgetsAndUnversionedConfigurationsAreRefused() {
        var configs = settings().configurations();
        assertThrows(IllegalArgumentException.class, () -> new CubeTreeSettings(2, 8, 12, 24, 8192, configs));
        assertThrows(IllegalArgumentException.class, () -> new CubeTreeSettings(1, 8, 64, 24, 8192, configs));
        assertThrows(IllegalArgumentException.class, () -> new CubeTreeSettings(1, 8, 12, 24, Integer.MAX_VALUE, configs));
        assertThrows(IllegalArgumentException.class, () -> new CubeTreeSettings(1, 8, 12, 24, 8192, List.of("{}")));
        assertThrows(IllegalArgumentException.class, () -> new CubeTreeSettings(1, 8, 12, 24, 8192, Collections.nCopies(6, " ")));
    }
}
