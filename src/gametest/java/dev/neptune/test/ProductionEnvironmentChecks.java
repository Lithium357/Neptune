package dev.neptune.test;

import dev.neptune.NeptuneMod;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Workspace-only proof that the production tests execute the actual distributable. */
public final class ProductionEnvironmentChecks implements ClientModInitializer {
    @Override public void onInitializeClient() {
        if (!Boolean.getBoolean("neptune.test.production")) { return; }
        var loader = FabricLoader.getInstance();
        require(!loader.isDevelopmentEnvironment(), "Production verification cannot use development mode");
        require(loader.getMappingResolver().getCurrentRuntimeNamespace().equals("intermediary"), "Production runtime must use intermediary mappings");
        require(Runtime.version().feature() == 21, "Production verification requires Java21");
        require(loader.getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString().equals("1.21.11"), "Production verification requires exact Minecraft1.21.11");
        var expected = Path.of(System.getProperty("neptune.test.productionJar")).toAbsolutePath().normalize();
        try {
            require(Files.isRegularFile(expected), "Expected distributable is a regular file");
            boolean matched = false;
            for (var origin : loader.getModContainer("neptune").orElseThrow().getOrigin().getPaths()) {
                if (Files.isSameFile(origin, expected)) { matched = true; }
            }
            require(matched, "Loaded Neptune origin must be the exact distributable JAR");
            var digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(expected)) {
                byte[] buffer = new byte[32768]; int read;
                while ((read = input.read(buffer)) >= 0) { digest.update(buffer, 0, read); }
            }
            NeptuneMod.LOGGER.info("PRODUCTION ENVIRONMENT PASS: development=false namespace=intermediary Minecraft=1.21.11 Java={} artifact={} bytes={} sha256={}",
                Runtime.version(), expected.getFileName(), Files.size(expected), HexFormat.of().formatHex(digest.digest()));
        } catch (Exception failure) { throw new IllegalStateException("Production artifact origin verification failed", failure); }
    }
    private static void require(boolean valid, String message) { if (!valid) { throw new IllegalStateException(message); } }
}
