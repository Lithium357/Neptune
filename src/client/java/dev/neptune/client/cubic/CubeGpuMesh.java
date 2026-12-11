package dev.neptune.client.cubic;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import com.mojang.blaze3d.textures.FilterMode;
import dev.neptune.cubic.CubePosition;
import dev.neptune.storage.MemoryBudget;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BlockRenderLayer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.EnumMap;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/** Persistent explicitly budgeted VBO/IBOs using native textured block pipelines. Render-thread owned. */
public final class CubeGpuMesh implements AutoCloseable {
    private record Part(GpuBuffer vertices, GpuBuffer indices, BuiltBuffer.DrawParameters parameters, BuiltBuffer.SortState sort) implements AutoCloseable {
        @Override public void close() { try { vertices.close(); } finally { indices.close(); } }
    }
    private final CubePosition position;
    private final EnumMap<BlockRenderLayer, Part> parts = new EnumMap<>(BlockRenderLayer.class);
    private final MemoryBudget.Lease reservation;
    private final long bytes;
    private final long resourceEpoch;
    private Vec3d sortedFrom;
    private boolean closed;
    private long draws, resorts;

    public CubeGpuMesh(CubeNativeMesh source, MemoryBudget budget, Vec3d camera) {
        RenderSystem.assertOnRenderThread(); position = source.position();
        resourceEpoch = source.resourceEpoch();
        if (resourceEpoch != CubeSceneRenderer.resourceEpoch()) { throw new IllegalStateException("Cube vertices predate model resource reload"); }
        long required = 0;
        for (var part : source.parts().values()) {
            var parameters = part.buffer.getDrawParameters();
            required = Math.addExact(required, part.buffer.getBuffer().remaining() + (long) parameters.indexCount() * parameters.indexType().size);
        }
        bytes = required;
        reservation = required == 0 ? null : budget.tryReserve(required).orElseThrow(() -> new IllegalStateException("Independent cube GPU cache budget is full"));
        var sorter = sorter(camera);
        try {
            for (var entry : source.parts().entrySet()) {
                var sourcePart = entry.getValue();
                var sort = sourcePart.indices(sorter);
                var vertex = RenderSystem.getDevice().createBuffer(() -> "Neptune cube vertices " + position, GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, sourcePart.buffer.getBuffer());
                try {
                    var index = RenderSystem.getDevice().createBuffer(() -> "Neptune cube indices " + position, GpuBuffer.USAGE_INDEX | GpuBuffer.USAGE_COPY_DST, sourcePart.buffer.getSortedBuffer());
                    parts.put(entry.getKey(), new Part(vertex, index, sourcePart.buffer.getDrawParameters(), entry.getKey().isTranslucent() ? sort : null));
                } catch (RuntimeException | Error failure) { vertex.close(); throw failure; }
            }
            sortedFrom = camera;
        } catch (RuntimeException | Error failure) { close(); throw failure; }
    }
    public CubePosition position() { return position; }
    public long bytes() { return bytes; }
    public long resourceEpoch() { return resourceEpoch; }
    public long draws() { return draws; }
    public long resorts() { return resorts; }
    public boolean isClosed() { return closed; }
    private VertexSorter sorter(Vec3d camera) {
        return VertexSorter.byDistance((float) (camera.x - position.minBlockX()), (float) (camera.y - position.minBlockY()), (float) (camera.z - position.minBlockZ()));
    }
    public void draw(Matrix4fc view, Vec3d camera, boolean translucent) {
        RenderSystem.assertOnRenderThread();
        if (closed) { throw new IllegalStateException("Cube GPU mesh closed"); }
        if (resourceEpoch != CubeSceneRenderer.resourceEpoch()) { throw new IllegalStateException("Cube GPU mesh predates model resource reload"); }
        var client = MinecraftClient.getInstance();
        var framebuffer = client.getFramebuffer();
        var atlas = client.getTextureManager().getTexture(SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE);
        var lightmap = client.gameRenderer.getLightmapTextureManager().getGlTextureView();
        var matrix = new Matrix4f(view).translate((float) (position.minBlockX() - camera.x), (float) (position.minBlockY() - camera.y), (float) (position.minBlockZ() - camera.z));
        var transforms = RenderSystem.getDynamicUniforms().write(matrix, new Vector4f(1, 1, 1, 1), new Vector3f(), new Matrix4f());
        boolean resort = translucent && sortedFrom.squaredDistanceTo(camera) >= 0.25;
        for (var entry : parts.entrySet()) {
            if (entry.getKey().isTranslucent() != translucent) { continue; }
            var part = entry.getValue();
            if (resort && part.sort() != null) {
                int size = Math.multiplyExact(part.parameters().indexCount(), part.parameters().indexType().size);
                try (var allocator = BufferAllocator.fixedSized(size); var indices = part.sort().sortAndStore(allocator, sorter(camera))) {
                    RenderSystem.getDevice().createCommandEncoder().writeToBuffer(part.indices().slice(), indices.getBuffer());
                }
                resorts++;
            }
            try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Neptune independent cube " + position,
                framebuffer.getColorAttachmentView(), OptionalInt.empty(), framebuffer.getDepthAttachmentView(), OptionalDouble.empty())) {
                pass.setPipeline(CubeNativeMesh.drawLayer(entry.getKey()).getRenderPipeline());
                RenderSystem.bindDefaultUniforms(pass); pass.setUniform("DynamicTransforms", transforms);
                pass.bindTexture("Sampler0", atlas.getGlTextureView(), atlas.getSampler());
                pass.bindTexture("Sampler2", lightmap, RenderSystem.getSamplerCache().get(FilterMode.LINEAR));
                pass.setVertexBuffer(0, part.vertices()); pass.setIndexBuffer(part.indices(), part.parameters().indexType());
                pass.drawIndexed(0, 0, part.parameters().indexCount(), 1); draws++;
            }
        }
        if (resort) { sortedFrom = camera; }
    }
    @Override public void close() {
        RenderSystem.assertOnRenderThread();
        if (!closed) {
            closed = true;
            try { for (var part : parts.values()) { part.close(); } parts.clear(); }
            finally { if (reservation != null) { reservation.close(); } }
        }
    }
}
