# Exact 1.21.11 independent cube rendering API audit

December 11, 2026. Cached source/signature/bytecode/shader inspection only; no build or Minecraft process launch. No Java or existing artifacts changed. Minecraft common/client named JAR identities are preserved in [cubic-minecraft-1.21.11-api.txt](cubic-minecraft-1.21.11-api.txt).

Pinned named Fabric sources inspected: rendering-v1 **16.2.10+0290ad933e** (SHA-256 `7f820ff649cee8da216ded04e1072ea5f461b12d64ee0c4fd6f7b04539e5d65e`), renderer-api-v1 **8.0.3+f4ffd2e53e** (`f9e9deb35029669f49a04ae7b46dcda2d2ddc3f540bc3b8f5e45f431099a43a9`), and renderer-indigo **5.0.3+f4ffd2e53e**, from `.gradle/loom-cache/remapped_mods/remapped/net/fabricmc/fabric-api/`. This is the current extraction/drawing API, not the older Fabric world-event API.

## Reusable native geometry boundary

Verified Minecraft signatures:

```java
BlockRenderManager.getModel(BlockState) -> BlockStateModel;
BlockRenderManager.getModelRenderer() -> BlockModelRenderer;
BlockRenderManager.renderBlock(BlockState, BlockPos, BlockRenderView,
    MatrixStack, VertexConsumer, boolean cull, List<BlockModelPart>);
BlockRenderManager.renderFluid(BlockPos, BlockRenderView,
    VertexConsumer, BlockState, FluidState);
BlockStateModel.addParts(Random, List<BlockModelPart>);
BlockStateModel.getParts(Random) -> List<BlockModelPart>;
```

These take a full integer `BlockPos` and an interface view. They do not require a world chunk or a vanilla column. The caller supplies actual global coordinates for neighbor/model/light/tint queries, and separately supplies local mesh transforms.

For correct Fabric model compatibility, prefer the verified injected FRAPI interface on `BlockModelRenderer`:

```java
FabricBlockModelRenderer.render(BlockRenderView, BlockStateModel, BlockState,
    BlockPos, MatrixStack, BlockVertexConsumerProvider, boolean cull,
    long seed, int overlay);
BlockVertexConsumerProvider.getBuffer(BlockRenderLayer) -> VertexConsumer;
```

Its documentation explicitly prefers this overload over vanilla's preselected parts list: it invokes enhanced `emitQuads` and preserves models emitting geometry on multiple layers. Use the global position's `state.getRenderingSeed(position)`, not a rebased local position, for variant selection. No custom replacement renderer needs to be registered.

Pinned Indigo's corresponding `TerrainLikeRenderContext` uses direct light/AO queries and releases its view/model buffering references in `finally`. It does not use the raw vanilla packed-position brightness map. Its section-specific renderer has a separate relative 18³ light/AO array cache, but direct use of Indigo implementation classes is unnecessary.

`BlockRenderLayer` has **SOLID, CUTOUT, TRANSLUCENT, TRIPWIRE**, with `getPipeline()`, `getBufferSize()` and `isTranslucent()`. `BlockRenderLayers.getBlockLayer(state)` and `getFluidLayer(fluid)` exist. Use the provider to keep the actual model layers and call the native fluid renderer for nonempty fluids, including waterlogged states; do not replace either with manually colored boxes.

## Coordinate and native-section constraints

`SectionBuilder.build(ChunkSectionPos, ChunkRendererRegion, VertexSorter, BlockBufferAllocatorStorage)` requires the concrete native region. `ChunkRendererRegion` wraps a `World` and native `RenderedChunk[]`; its constructor is package-private, and its light/color methods delegate to native world infrastructure. It is not an adapter accepting `CubePaletteView`.

`SectionBuilder` also enables vanilla `BlockModelRenderer` brightness caching. The native `BrightnessCache` uses `BlockPos.asLong()` keys for both AO and packed light, so sharing it across unrelated high/aliased Y locations is unsafe. `BlockModelRenderer.disableBrightnessCache()` disables and clears those maps. A direct vanilla model path must keep that cache disabled, or scope/clear it so distinct cube neighborhoods cannot alias; the FRAPI terrain-like path above avoids that cache in the inspected default renderer.

Native `FluidRenderer.render` queries neighbors using global `BlockPos`, including the upper/diagonal fluid neighborhood, but emits vertex positions from **`x & 15`, `y & 15`, `z & 15`**. Translate its output by the cube origin exactly once. Native model meshing instead expects the caller's matrix translated by the block's local coordinates, as verified in `SectionBuilder`. Do not add a block-local translation to fluid output again.

Keep mesh vertices cube-local and use `(cube integer origin − camera double position)` before converting the small draw offset to floats. This retains signed Y9048/-10952 identity without packed block positions or large absolute float vertices. Camera/view presentation at those coordinates still needs an explicit diagnostic camera or later real cubic camera integration; drawing a cube relocated near the ordinary player is not proof of visitation at its saved height.

## Required render view and neighboring data

The existing `CubePaletteView` implements only `BlockView`. Native terrain tessellation requires `BlockRenderView`, adding:

```java
float getBrightness(Direction, boolean shaded);
LightingProvider getLightingProvider();
int getColor(BlockPos, ColorResolver);
// Override light defaults to avoid dispatching into the native column provider:
int getLightLevel(LightType, BlockPos);
int getBaseLightLevel(BlockPos, int ambientDarkness);
boolean isSkyVisible(BlockPos);
```

Verified `WorldRenderer.BrightnessGetter.DEFAULT` obtains sky and block light through the view's `getLightLevel`, and native model/fluid rendering calls that lightmap path. A concrete adapter can therefore supply independent light samples without using the world's native lighting provider. Arbitrary external models may directly request `getLightingProvider`, so unsupported provider access must be explicit; returning the ordinary provider would reintroduce invalid column/packed-position assumptions.

Biome tint must come from the cube's native biome palette and the supplied `ColorResolver`; do not query `ClientWorld.getColor` at an extreme coordinate. Grass/leaves/water otherwise use the wrong dataset or trigger native cache behavior. Directional brightness can be captured as immutable six-direction values during extraction; no live `ClientWorld` reference belongs in draw state.

Ordinary native AO, culling and fluid corner heights need the center cube plus a **one-block halo (18³ samples)**, which may intersect up to 27 independent cubes. Require those in-bounds support cubes or defer the mesh; missing in-bounds cubes must not silently become air. Outer world bounds can retain the explicit VOID_AIR policy. Rebuild affected neighbors when a boundary cube changes, appears or is forgotten. External model queries beyond the captured halo remain an explicit unsupported/deferred case.

Current snapshots contain no light arrays, dynamic propagation, block-entity contents or render states. Thus correct dynamic terrain lighting and animated/block-entity rendering remain blockers. A first native geometry diagnostic may declare its fixed/reference illumination, but cannot claim that proves deep-ocean darkness, emission propagation or completed world lighting. Skip/reject unsupported block-entity render types explicitly rather than claiming complete geometry for those blocks.

## Actual draw and upload APIs

Current Fabric world events live under `net.fabricmc.fabric.api.client.rendering.v1.world`:

- `WorldRenderEvents.END_EXTRACTION`: `WorldExtractionContext` exposes `camera()`, `frustum()`, `world()`, `viewMatrix()`, `cullProjectionMatrix()` and `worldState()`. Capture the immutable cube/session/reload revision, mesh references and draw transforms here.
- `BEFORE_ENTITIES`: `WorldRenderContext` supplies `matrices()`, `consumers()` and `commandQueue()` after opaque terrain. Appropriate for independent solid/cutout output.
- `BEFORE_TRANSLUCENT`: before native translucent terrain and its fabulous-mode combine. Transparency target/order needs testing.
- `END_MAIN`: after main terrain/entity/translucent drawing, before particles/weather/hand/GUI; useful for a separate diagnostic presentation, with clear compositing limits.

Fabric documentation requires drawing events to consume extracted state, rather than reaching back into mutable world/scene state. `context.worldState().cameraRenderState.pos` is available. Shared consumers require camera-relative positions. The old `LAST`/`AFTER_TRANSLUCENT` examples do not describe this pinned API.

An immediate native textured draw is possible with `RenderLayers.solid()`, `cutout()`, `translucentMovingBlock()` and `tripwire()`. The first three inspected setups bind the block atlas and lightmap; moving-block shaders use `block.vsh` with `DynamicTransforms/ModelOffset`, rather than `terrain.vsh`'s chunk-position uniforms. These preserve Minecraft baked texture UVs, native tint/light attributes and layer behavior without entering `BuiltChunkStorage`.

`BufferBuilder(BufferAllocator, VertexFormat.DrawMode, VertexFormat)`, `endNullable()/end()`, `BuiltBuffer.getBuffer()/getDrawParameters()/sortQuads(...)` and `BufferAllocator.fixedSized(int)` exist. An initial-capacity allocator alone is not a mesh budget. **`RenderLayer.draw(BuiltBuffer)` uploads immediate buffers and closes the supplied BuiltBuffer in finally.** It cannot be a repeatedly drawn persistent mesh cache.

For retained meshes, own budgeted GPU buffers and copy the verified native binding sequence:

```java
RenderSystem.getDevice().createBuffer(labelSupplier, usageFlags, vertexBytes);
RenderSystem.getDevice().createCommandEncoder().createRenderPass(
    labelSupplier, colorView, OptionalInt.empty(), depthView, OptionalDouble.empty());
RenderSystem.bindDefaultUniforms(pass);
RenderSystem.getDynamicUniforms().write(modelView, color, modelOffset, textureMatrix);
pass.setPipeline(pipeline);
pass.setUniform("DynamicTransforms", transformsSlice);
pass.bindTexture("Sampler0", atlasView, sampler);
pass.bindTexture("Sampler2", lightmapView, sampler);
pass.setVertexBuffer(0, vertices);
pass.setIndexBuffer(indices, indexType);
pass.drawIndexed(firstIndex, baseVertex, indexCount, instances);
```

Use the actual selected native pipeline's vertex format/draw mode, such as the block format carrying position/color/UV/light/normal, and bind its complete required state. `RenderLayer.draw` bytecode is the exact reference for native setup, output targets, uniforms, index selection and texture binding. Raw `BlockRenderLayer.getPipeline()` terrain shaders additionally require chunk-section uniforms; they are not drop-in moving-block pipelines. GPU work belongs on the render thread; close owned VBO/IBOs, CPU allocations and any temporary buffers on replacement/forget/reset/resource reload. Sort translucent quads using the current camera and verify inter-cube/native-water ordering; enum bucketing alone does not solve transparency.

## Practical next implementation and acceptance boundary

Implement a bounded mesh builder over immutable received center/halo snapshots and a real render-view adapter, using FRAPI terrain-like model output plus native fluid output. Record vertices, indices, UVs, layers, tint/light samples, CPU/GPU bytes and rebuild counters. First prove stone/slab geometry, native cutout foliage, biome-tinted blocks and water with actual atlas textures at both exact saved heights; include a cross-cube water/culling boundary and a packed-Y alias negative control. Draw that geometry through an explicitly activated diagnostic scene/camera and capture visual evidence; native player/world heights stay unchanged.

Then retain independently keyed cube GPU meshes, bounded build/upload work and independent H/V visibility, with session/reload generation checks preventing stale publication. Reclaim on Forget/End/disconnect/world change and resource reload; test repeated rebuild/unload for memory growth. Normal worlds, vanilla Nether/End, native chunk renderer and native position wire formats remain untouched. This would establish real independent native geometry rendering, while gameplay camera/world integration, full lighting, block entities, dynamic terrain edits and complete transparency acceptance remain separate gates.
