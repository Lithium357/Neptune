package dev.neptune.client.cubic;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import dev.neptune.cubic.CubePosition;
import net.fabricmc.fabric.api.renderer.v1.render.BlockVertexConsumerProvider;
import net.minecraft.block.BlockRenderType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BlockRenderLayer;
import net.minecraft.client.render.BlockRenderLayers;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.block.BlockRenderManager;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;

import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.Map;

/** Owned native model/fluid vertex buffers, ready for bounded render-thread GPU upload. */
public final class CubeNativeMesh implements AutoCloseable {
    public record Format(VertexFormat.DrawMode mode, VertexFormat format) { }
    public record BuildContext(BlockRenderManager manager, Map<BlockRenderLayer, Format> formats, long resourceEpoch) {
        public BuildContext { java.util.Objects.requireNonNull(manager); formats = Map.copyOf(formats); }
    }
    public record Limits(int layerBytes, int totalVertexBytes) {
        public Limits {
            if (layerBytes < 4096 || layerBytes > 32 * 1048576 || totalVertexBytes < layerBytes || totalVertexBytes > 64 * 1048576) {
                throw new IllegalArgumentException("Invalid cube mesh build budget");
            }
        }
        public static Limits defaults() { return new Limits(4 * 1048576, 16 * 1048576); }
    }
    public record Metrics(int layers, int vertices, int indices, long vertexBytes, int modelBlocks, int fluidBlocks) { }
    static final class Part implements AutoCloseable {
        final BuiltBuffer buffer;
        final BufferAllocator vertices;
        BufferAllocator indices;
        Part(BuiltBuffer buffer, BufferAllocator vertices) { this.buffer = buffer; this.vertices = vertices; }
        BuiltBuffer.SortState indices(VertexSorter sorter) {
            if (indices != null) { throw new IllegalStateException("Mesh indices already prepared"); }
            var parameters = buffer.getDrawParameters();
            indices = BufferAllocator.fixedSized(Math.multiplyExact(parameters.indexCount(), parameters.indexType().size));
            return buffer.sortQuads(indices, sorter);
        }
        @Override public void close() {
            try { buffer.close(); }
            finally { try { vertices.close(); } finally { if (indices != null) { indices.close(); } } }
        }
    }
    private final CubePosition position;
    private final EnumMap<BlockRenderLayer, Part> parts;
    private final Metrics metrics;
    private final long resourceEpoch;
    private boolean closed;
    private CubeNativeMesh(CubePosition position, EnumMap<BlockRenderLayer, Part> parts, int models, int fluids, long resourceEpoch) {
        this.position = position; this.parts = parts;
        this.resourceEpoch = resourceEpoch;
        int vertices = 0, indices = 0; long bytes = 0;
        for (var part : parts.values()) {
            var parameters = part.buffer.getDrawParameters(); vertices += parameters.vertexCount(); indices += parameters.indexCount();
            bytes += part.buffer.getBuffer().remaining();
        }
        metrics = new Metrics(parts.size(), vertices, indices, bytes, models, fluids);
    }
    public static RenderLayer drawLayer(BlockRenderLayer layer) {
        return switch (layer) {
            case SOLID -> RenderLayers.solid();
            case CUTOUT -> RenderLayers.cutout();
            case TRANSLUCENT -> RenderLayers.translucentMovingBlock();
            case TRIPWIRE -> RenderLayers.tripwire();
        };
    }
    public static CubeNativeMesh build(CubeRenderRegion region, Limits limits) {
        RenderSystem.assertOnRenderThread();
        return build(region, limits, context());
    }
    public static BuildContext context() {
        RenderSystem.assertOnRenderThread();
        var formats = new EnumMap<BlockRenderLayer, Format>(BlockRenderLayer.class);
        for (var layer : BlockRenderLayer.values()) { var draw = drawLayer(layer); formats.put(layer, new Format(draw.getDrawMode(), draw.getVertexFormat())); }
        return new BuildContext(MinecraftClient.getInstance().getBlockRenderManager(), formats, CubeSceneRenderer.resourceEpoch());
    }
    /** CPU-only, exclusively owned buffers. Frozen view/context permit native chunk-style worker execution. */
    public static CubeNativeMesh build(CubeRenderRegion region, Limits limits, BuildContext context) {
        if (region.resourceEpoch() != context.resourceEpoch() || context.resourceEpoch() != CubeSceneRenderer.resourceEpoch()) {
            throw new IllegalStateException("Native render region predates model resource reload");
        }
        var allocators = new EnumMap<BlockRenderLayer, BufferAllocator>(BlockRenderLayer.class);
        var builders = new EnumMap<BlockRenderLayer, BufferBuilder>(BlockRenderLayer.class);
        var completed = new EnumMap<BlockRenderLayer, Part>(BlockRenderLayer.class);
        var manager = context.manager();
        var matrices = new MatrixStack();
        BlockVertexConsumerProvider consumers = layer -> builders.computeIfAbsent(layer, key -> {
            if ((long) (allocators.size() + 1) * limits.layerBytes() > limits.totalVertexBytes()) {
                throw new IllegalStateException("Cube model layers exceed explicit allocator budget");
            }
            var allocator = BufferAllocator.fixedSized(limits.layerBytes()); allocators.put(key, allocator);
            var format = context.formats().get(key); return new BufferBuilder(allocator, format.mode(), format.format());
        });
        int models = 0, fluids = 0;
        try {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        var position = new BlockPos(region.center().minBlockX() + x, region.center().minBlockY() + y, region.center().minBlockZ() + z);
                        var state = region.getBlockState(position);
                        if (state.isAir()) { continue; }
                        if (state.hasBlockEntity()) { throw new UnsupportedOperationException("Cube model mesh lacks block-entity render contents at " + position); }
                        if (state.getRenderType() == BlockRenderType.MODEL) {
                            matrices.push();
                            try {
                                matrices.translate(x, y, z);
                                manager.getModelRenderer().render(region, manager.getModel(state), state, position, matrices, consumers, true,
                                    state.getRenderingSeed(position), OverlayTexture.DEFAULT_UV);
                            } finally { matrices.pop(); }
                            models++;
                        }
                        var fluid = state.getFluidState();
                        if (!fluid.isEmpty()) {
                            manager.renderFluid(position, region, consumers.getBuffer(BlockRenderLayers.getFluidLayer(fluid)), state, fluid);
                            fluids++;
                        }
                    }
                }
            }
            for (var entry : builders.entrySet()) {
                var buffer = entry.getValue().endNullable();
                if (buffer != null) { completed.put(entry.getKey(), new Part(buffer, allocators.get(entry.getKey()))); }
                else { allocators.remove(entry.getKey()).close(); }
            }
            return new CubeNativeMesh(region.center(), completed, models, fluids, region.resourceEpoch());
        } catch (RuntimeException | Error problem) {
            for (var part : completed.values()) { part.close(); }
            for (var entry : allocators.entrySet()) { if (!completed.containsKey(entry.getKey())) { entry.getValue().close(); } }
            throw problem;
        }
    }
    public CubePosition position() { return position; }
    public Metrics metrics() { return metrics; }
    public long resourceEpoch() { return resourceEpoch; }
    public ByteBuffer vertexBytes(BlockRenderLayer layer) {
        checkOpen(); var part = parts.get(layer);
        if (part == null) { throw new IllegalArgumentException("Cube has no " + layer + " geometry"); }
        return part.buffer.getBuffer().asReadOnlyBuffer().order(java.nio.ByteOrder.nativeOrder());
    }
    Map<BlockRenderLayer, Part> parts() { checkOpen(); return Map.copyOf(parts); }
    private void checkOpen() { if (closed) { throw new IllegalStateException("Native cube mesh closed"); } }
    @Override public void close() {
        if (!closed) { closed = true; for (var part : parts.values()) { part.close(); } parts.clear(); }
    }
}
