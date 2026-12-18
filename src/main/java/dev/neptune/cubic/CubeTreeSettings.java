package dev.neptune.cubic;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** Frozen native configurations and bounded geometry for the first cubic forest revision. */
public record CubeTreeSettings(int format, int spacing, int radius, int height, int maximumWrites, List<String> configurations) {
    public static final List<String> FEATURES = List.of("oak", "birch", "spruce", "pine", "acacia", "jungle_tree_no_vine");
    public CubeTreeSettings {
        configurations = List.copyOf(configurations);
        if (format != 1 || spacing < 6 || spacing > 32 || radius != 12 || height != 24 || maximumWrites < 1024 || maximumWrites > 8192
            || configurations.size() != FEATURES.size() || configurations.stream().anyMatch(value -> value == null || value.isBlank() || value.length() > 131072)) {
            throw new IllegalArgumentException("Invalid cubic tree settings/configuration bounds");
        }
    }
    public String fingerprint(String base) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update((base + "\n" + format + ":" + spacing + ":" + radius + ":" + height + ":" + maximumWrites + "\n").getBytes(StandardCharsets.UTF_8));
            for (int index = 0; index < FEATURES.size(); index++) { digest.update((FEATURES.get(index) + "\n" + configurations.get(index) + "\n").getBytes(StandardCharsets.UTF_8)); }
            return "geographic-native-trees-v1:" + HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }
    public long retainedBytes() { return 4L * 1048576; }
}
