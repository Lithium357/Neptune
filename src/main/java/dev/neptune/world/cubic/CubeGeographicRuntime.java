package dev.neptune.world.cubic;

import dev.neptune.config.CubeInterestSettings;
import dev.neptune.cubic.CubeResidency;
import dev.neptune.cubic.CubeRoleBudgets;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.chunk.PalettesFactory;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;

/** Owns geographic terrain/sky residency and actor streaming; the geographic model is borrowed until close. */
public final class CubeGeographicRuntime implements AutoCloseable {
    private static final LinkedHashSet<CubeGeographicRuntime> active = new LinkedHashSet<>();
    private final MinecraftServer server;
    private final NativeCubeRepository repository;
    private final NativeCubeSkyCache sky;
    private final CubeWorldSession session;
    private boolean closed;

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var runtime : List.copyOf(active)) {
                if (runtime.server == server && runtime.session.closed().isDone() && runtime.session.interest().closed().isDone()) {
                    runtime.closeUnchecked();
                }
            }
        });
        // Registered after actor/interest teardown, so accepted terrain and sky owners can physically drain first.
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (var runtime : List.copyOf(active)) { if (runtime.server == server) { runtime.closeUnchecked(); } }
        });
    }

    public CubeGeographicRuntime(MinecraftServer server, ServerPlayerEntity player, Path directory,
            NativeGeographicCubeGenerator generator, PalettesFactory palettes, CubeResidency.Limits terrain,
            long diskBytes, CubeResidency.Limits skyLimits, long retainedSkyBytes, int maximumSkyColumns,
            CubeInterestSettings visual, CubeInterestSettings physics, CubeRoleBudgets budgets, long timeoutNanos) throws IOException {
        if (!server.isOnThread()) { throw new IllegalStateException("Geographic runtime belongs to its server owner"); }
        if (generator.definition().seed() != server.getOverworld().getSeed()) { throw new IllegalArgumentException("Geographic dataset seed differs from its world"); }
        if (maximumSkyColumns < 1 || maximumSkyColumns > 65536 || skyLimits.residentBytes() / NativeCubeSkyCache.CERTIFICATE_BYTES < maximumSkyColumns
            || retainedSkyBytes / NativeCubeSkyCache.CERTIFICATE_BYTES < maximumSkyColumns
            || (2L * visual.horizontalDistance() + 1) * (2L * visual.horizontalDistance() + 1) > maximumSkyColumns) {
            throw new IllegalArgumentException("Sky cache must hold its entire admitted interest");
        }
        long charges = Math.addExact(Math.addExact(terrain.residentBytes(), terrain.workingBytes()),
            Math.addExact(Math.addExact(skyLimits.residentBytes(), skyLimits.workingBytes()),
                Math.addExact(retainedSkyBytes, Math.addExact(budgets.visualBytes(), budgets.physicsBytes()))));
        if (charges > dev.neptune.NeptuneMod.configuration().generation().systemBudgetMiB() * 1048576L) {
            throw new IllegalArgumentException("Geographic runtime reservations exceed configured system budget");
        }
        this.server = server;
        repository = new NativeCubeRepository(directory, generator.definition(), diskBytes, terrain, palettes, generator, maximumSkyColumns);
        NativeCubeSkyCache cache = null;
        try {
            cache = new NativeCubeSkyCache(new NativeCubeSkyColumns(repository, generator), skyLimits, retainedSkyBytes);
            sky = cache;
            session = new CubeWorldSession(server, player, repository, palettes, visual, physics, budgets, timeoutNanos,
                new ServerCubeInterest.Sky(sky, maximumSkyColumns));
        } catch (RuntimeException | Error failure) {
            try { if (cache != null) { cache.close(); } } catch (IOException | RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            try { repository.close(); } catch (IOException | RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
        active.add(this);
    }
    public CubeWorldSession session() { requireOwner(); return session; }
    public NativeCubeRepository repository() { requireOwner(); return repository; }
    public NativeCubeSkyCache sky() { requireOwner(); return sky; }
    public boolean closed() { requireOwner(); return closed; }
    @Override public void close() throws IOException {
        requireOwner();
        if (closed) { return; }
        if (!session.closed().isDone() || !session.interest().closed().isDone()) {
            throw new IllegalStateException("Detach or stop the actor and drain its stream before closing geographic resources");
        }
        sky.close();
        repository.close();
        closed = true; active.remove(this);
    }
    private void closeUnchecked() {
        try { close(); } catch (IOException failure) { throw new IllegalStateException("Geographic cube resources failed to drain", failure); }
    }
    private void requireOwner() { if (!server.isOnThread()) { throw new IllegalStateException("Geographic runtime belongs to its server owner"); } }
}
