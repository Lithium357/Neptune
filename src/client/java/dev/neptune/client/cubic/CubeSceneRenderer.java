package dev.neptune.client.cubic;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientWorldEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.resource.ResourceManager;
import net.minecraft.resource.ResourceType;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.Comparator;
import java.util.List;

/** Explicit independent scene with extraction/draw separation and lifecycle-owned GPU meshes. */
public final class CubeSceneRenderer {
    private record Frame(long revision, List<CubeGpuMesh> meshes, Matrix4f view, Vec3d camera) { }
    private static List<CubeGpuMesh> scene = List.of();
    private static Frame frame;
    private static long revision, frames;
    private static volatile long resourceEpoch;
    private static int maximumMeshes;
    private static boolean initialized;
    private CubeSceneRenderer() { }
    public static void initialize() {
        if (initialized) { throw new IllegalStateException("Independent cube renderer already initialized"); }
        initialized = true;
        maximumMeshes = dev.neptune.NeptuneMod.configuration().cubeInterest().maximumTrackedCubes();
        WorldRenderEvents.END_EXTRACTION.register(context -> {
            if (scene.isEmpty()) { frame = null; return; }
            var camera = context.camera().getCameraPos();
            var ordered = scene.stream().sorted(Comparator.comparingDouble((CubeGpuMesh mesh) -> distance(mesh, camera)).reversed()).toList();
            frame = new Frame(revision, ordered, new Matrix4f(context.viewMatrix()), camera);
        });
        WorldRenderEvents.END_MAIN.register(context -> {
            var drawing = frame;
            if (drawing == null || drawing.revision() != revision) { return; }
            for (var mesh : drawing.meshes()) { mesh.draw(drawing.view(), drawing.camera(), false); }
            for (var mesh : drawing.meshes()) { mesh.draw(drawing.view(), drawing.camera(), true); }
            if (!drawing.meshes().isEmpty()) { frames++; }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
        ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register((client, world) -> clear());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> clear());
        ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override public Identifier getFabricId() { return Identifier.of("neptune", "cube_gpu_meshes"); }
            @Override public void reload(ResourceManager manager) { resourceEpoch++; clear(); }
        });
    }
    /** Transfers mesh ownership; duplicate objects or already closed resources are rejected. */
    public static void install(List<CubeGpuMesh> meshes) {
        RenderSystem.assertOnRenderThread(); var next = List.copyOf(meshes);
        if (next.size() > maximumMeshes || next.stream().map(CubeGpuMesh::position).distinct().count() != next.size()
            || next.stream().anyMatch(mesh -> mesh.resourceEpoch() != resourceEpoch) || next.stream().anyMatch(CubeGpuMesh::isClosed)
            || next.stream().anyMatch(scene::contains)) { throw new IllegalArgumentException("Cube mesh scene must own distinct new GPU resources"); }
        clear(); scene = next;
    }
    public static long frames() { return frames; }
    public static int meshes() { return scene.size(); }
    public static boolean hasMesh(dev.neptune.cubic.CubePosition position) {
        RenderSystem.assertOnRenderThread(); return scene.stream().anyMatch(mesh -> mesh.position().equals(position));
    }
    public static long resourceEpoch() { return resourceEpoch; }
    /** Incremental ownership transfer keeps unrelated cached cube buffers alive. */
    public static void upsert(CubeGpuMesh mesh) {
        RenderSystem.assertOnRenderThread();
        if (mesh.isClosed() || mesh.resourceEpoch() != resourceEpoch || scene.contains(mesh)) { throw new IllegalArgumentException("Invalid cube GPU publication"); }
        var next = new java.util.ArrayList<CubeGpuMesh>();
        CubeGpuMesh previous = null;
        for (var existing : scene) { if (existing.position().equals(mesh.position())) { previous = existing; } else { next.add(existing); } }
        if (next.size() >= maximumMeshes) { throw new IllegalStateException("Cube GPU scene count budget is full"); }
        next.add(mesh); revision++; frame = null; scene = List.copyOf(next);
        if (previous != null) { previous.close(); }
    }
    public static void remove(dev.neptune.cubic.CubePosition position) {
        RenderSystem.assertOnRenderThread();
        var next = new java.util.ArrayList<CubeGpuMesh>();
        for (var mesh : scene) { if (mesh.position().equals(position)) { mesh.close(); } else { next.add(mesh); } }
        if (next.size() != scene.size()) { revision++; frame = null; scene = List.copyOf(next); }
    }
    /** A changed support palette invalidates every mesh using its one-block halo. */
    public static void invalidate(dev.neptune.cubic.CubePosition changed) {
        RenderSystem.assertOnRenderThread();
        if (scene.isEmpty()) { return; }
        var retained = new java.util.ArrayList<CubeGpuMesh>();
        for (var mesh : scene) {
            var position = mesh.position();
            if (Math.abs((long) changed.x() - position.x()) <= 1 && Math.abs((long) changed.y() - position.y()) <= 1
                && Math.abs((long) changed.z() - position.z()) <= 1) { mesh.close(); }
            else { retained.add(mesh); }
        }
        if (retained.size() != scene.size()) { revision++; frame = null; scene = List.copyOf(retained); }
    }
    public static void clear() {
        RenderSystem.assertOnRenderThread(); revision++; frame = null;
        var previous = scene; scene = List.of();
        for (var mesh : previous) { mesh.close(); }
    }
    public static void invalidateSky(int x, int z) {
        RenderSystem.assertOnRenderThread();
        var retained = new java.util.ArrayList<CubeGpuMesh>();
        for (var mesh : scene) {
            if (Math.abs((long) mesh.position().x() - x) <= 1 && Math.abs((long) mesh.position().z() - z) <= 1) { mesh.close(); }
            else { retained.add(mesh); }
        }
        if (retained.size() != scene.size()) { revision++; frame = null; scene = List.copyOf(retained); }
    }
    private static double distance(CubeGpuMesh mesh, Vec3d camera) {
        return camera.squaredDistanceTo(mesh.position().minBlockX() + 8, mesh.position().minBlockY() + 8, mesh.position().minBlockZ() + 8);
    }
}
