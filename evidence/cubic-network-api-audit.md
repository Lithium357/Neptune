# Exact 1.21.11 independent cube networking API audit

Audit date: December 11, 2026. Read-only source/class inspection against the existing pinned Minecraft 1.21.11 / Yarn 1.21.11+build.6 and Fabric API 0.141.7+1.21.11 caches. No build or Minecraft process was launched, dependency changed, existing Java source edited, original user data accessed, or release artifact altered by this audit. The proposed integration below has **not** been implemented or runtime-tested by this audit.

The current immutable palette repository and durable edits remain distinct from gameplay world integration. A successful independent cube transfer would establish an actual server/client transport and client palette scene; it would not establish a Minecraft chunk replacement, renderer, simulation, entity/light/tick synchronization, arbitrary-height interactions or completed V1.

## Inspection provenance

Minecraft named common/client JAR paths and SHA-256 identities are recorded in [cubic-minecraft-1.21.11-api.txt](cubic-minecraft-1.21.11-api.txt). This audit inspected signatures and relevant bytecode with the workspace JDK 21 `javap -c -private`, without invoking Minecraft.

Pinned Fabric networking module: `fabric-networking-api-v1` **5.1.6+6b6d71a53e**. Read the cached source and the Loom-remapped named sources, rather than assuming an older Fabric callback API:

- Common named sources: `.gradle/loom-cache/remapped_mods/remapped/net/fabricmc/fabric-api/fabric-networking-api-v1-16c8840d-common/5.1.6+6b6d71a53e/fabric-networking-api-v1-16c8840d-common-5.1.6+6b6d71a53e-sources.jar`; SHA-256 `dddbc2e0ef924cb8218db5e080980502587691384775da1d0ffe7ae905296fa1`.
- Client named sources: the corresponding `fabric-networking-api-v1-16c8840d-client` path; SHA-256 `0129640b7a92bb8b87d4bbc11ba553a375b2da82a6f5913edd2b11cb9523b16d`.
- Client world lifecycle event checked in pinned `fabric-lifecycle-events-v1` **2.6.15+4ebb5c083e**, named client sources.

## Verified payload and registration boundary

`net.minecraft.network.packet.CustomPayload` supplies:

```java
CustomPayload.Id<? extends CustomPayload> getId();
static <B extends ByteBuf, T extends CustomPayload>
    PacketCodec<B, T> codecOf(ValueFirstEncoder<B, T> encoder, PacketDecoder<B, T> decoder);
```

The nested `CustomPayload.Id<T>` is the typed channel identity. `PacketCodec.ofStatic(encoder, decoder)` and `PacketCodec.of(valueFirstEncoder, decoder)` also exist. Either an explicit codec or a tuple codec can describe bounded immutable envelope fields.

`PayloadTypeRegistry.playS2C()` and `playC2S()` both return `PayloadTypeRegistry<RegistryByteBuf>`. Register each payload ID and codec on **both** sending and receiving sides, usually in common mod initialization, **before** registering receivers. `register` rejects duplicate IDs. The codec parameter accepts `PacketCodec<? super RegistryByteBuf, T>`.

`RegistryByteBuf(ByteBuf, DynamicRegistryManager)` and `getRegistryManager()` exist. Fabric's C2S custom-payload mixin chooses the play registry when the active buffer is a `RegistryByteBuf`; plain configuration buffers use the configuration registry. Do not register the cube play protocol as a configuration payload by accident.

Exact codec conveniences checked: `Identifier.PACKET_CODEC`, `Uuids.PACKET_CODEC`, `PacketCodecs.INTEGER`, `LONG`, `VAR_INT`, `VAR_LONG` and `PacketCodecs.byteArray(int)`. UUID's codec is on `net.minecraft.util.Uuids`, not `PacketCodecs`. The direct buffer alternatives are `readUuid/writeUuid`, `readIdentifier/writeIdentifier`, fixed signed `readInt/writeInt` and `readLong/writeLong`.

For example, a record `Ready(int version, long session)` implementing `CustomPayload` can declare `new CustomPayload.Id<Ready>(Identifier.of("neptune", "cube_ready"))`, override `public CustomPayload.Id<Ready> getId()`, and use this codec shape:

```java
PacketCodec<RegistryByteBuf, Ready> CODEC = PacketCodec.ofStatic(
    (buffer, value) -> {
        buffer.writeInt(value.version());
        buffer.writeLong(value.session());
    },
    buffer -> new Ready(buffer.readInt(), buffer.readLong())
);
```

This is a signature example, not a complete negotiation protocol. `ofStatic`'s encoder is buffer-first; `of`'s encoder is value-first. Register with `PayloadTypeRegistry.playC2S().register(Ready.ID, Ready.CODEC)` on both ends; server receiver is `ServerPlayNetworking.registerGlobalReceiver(Ready.ID, (payload, context) -> ...)`. The S2C mirror uses `playS2C` plus `ClientPlayNetworking.registerGlobalReceiver`.

Exact receiver/send calls:

```java
ClientPlayNetworking.registerGlobalReceiver(CustomPayload.Id<T>, PlayPayloadHandler<T>);
ServerPlayNetworking.registerGlobalReceiver(CustomPayload.Id<T>, PlayPayloadHandler<T>);
ServerPlayNetworking.canSend(ServerPlayerEntity, CustomPayload.Id<?>);
ServerPlayNetworking.send(ServerPlayerEntity, CustomPayload);
ClientPlayNetworking.canSend(CustomPayload.Id<?>);
ClientPlayNetworking.send(CustomPayload);
```

Per-connection `registerReceiver` variants also exist. Global receiver registration returns `false` when a receiver is already present, and throws if the corresponding codec is not registered. Keep physical-client receiver registration under `src/client`; common payload types must not reference client classes.

`ServerPlayNetworking.send` returns `void`: it constructs the custom S2C packet and calls the player's network handler. It does not prove receipt, successful decoding, scene admission or rendering. `canSend` checks the peer's advertised receiver channel set, not successful application or protocol-version agreement.

## Verified thread and connection lifecycle

The pinned object-based `ClientPlayNetworking.PlayPayloadHandler.receive(payload, context)` contract calls the handler on the client/render thread. `context.client()`, `player()` and `responseSender()` are provided. The server equivalent calls `receive` on the server thread and provides `context.server()`, `player()` and `responseSender()`.

`AbstractChanneledNetworkAddon.handle` checks `isOnReceiveThread()` before calling the registered payload handler and throws `OffThreadException` otherwise. Client and server addons check their corresponding execution context. There is no need to add an extra unconditional main-thread hop simply because older Fabric APIs required one. Parsing code in a packet codec still must not call world, repository or scene APIs; keep it to bounded immutable data. A bounded native palette decode in the handler is a first functional option; any later worker decode must capture the connection/session and reject its result after reset.

`ClientPlayConnectionEvents.INIT`, `JOIN`, `DISCONNECT` and their server counterparts exist. Disconnect event documentation forbids sending further packets from that event. `ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE` supplies `(MinecraftClient client, ClientWorld newWorld)` after a client-world change.

Important startup ordering: `ClientPlayNetworkAddon.onServerReady()` invokes the client `JOIN` event **before** sending its initial receiver-channel registration packet. Server `JOIN` therefore must not be treated as unconditional proof that the cube channel is advertised. Check `canSend`; use `S2CPlayChannelEvents.REGISTER` to observe newly advertised channels, or an explicit small ready/version message. That registration event may occur any time after login through disconnection and is scheduled to the server thread by the inspected addon.

For an independent scene, clear all client cube references and reset active session on disconnect and world change. Bind every acceptance to the live connection, Overworld identity and server-issued session. Clear server per-player pending/outbound state on server disconnect. A new session/reset must invalidate older queued work and receipts. Nether and End can keep their vanilla world and networking behavior, with no cube scene activated there.

## Verified one-section native packet representation

The exact `ChunkSection` methods are:

```java
ChunkSection(PalettesFactory palettes);
void toPacket(PacketByteBuf buffer);
void readDataPacket(PacketByteBuf buffer);
int getPacketSize();
void calculateCounts();
ChunkSection copy();
```

`toPacket` writes **one** short non-empty-block count, one native block-state palette/container and one native biome palette/container. `getPacketSize()` returns `2 + blockContainer.getPacketSize() + biomeContainer.getPacketSize()`. There is no chunk, heightmap, lighting, coordinate, entity or full-column serialization in this method.

`readDataPacket` reads the short into `nonEmptyBlockCount`, reads the block container, creates a biome slice and reads the biome container. It does **not** recalculate random-tick/fluid counts. Reconstruct the existing defensive `NativeCubeSnapshot` after decoding, or explicitly recalculate before using counts. Reject trailing bytes after reading the one section.

`PalettedContainer.readPacket` obtains its palette type from the incoming element-bit field, reads registry-indexed palette entries and reads storage into the size selected for that container. Its packet read/write take its native lock. Treat malformed bits, registry IDs, truncated palettes/storage and runtime decode exceptions as rejected packet data; do not publish a partially decoded section.

`PalettesFactory.fromRegistryManager(DynamicRegistryManager)` exists. It uses `Block.STATE_IDS` for block states and the manager's `RegistryKeys.BIOME` indexed entries for biomes. `ClientPlayNetworkHandler.getRegistryManager()` returns the active synchronized registry manager. Construct the client palette factory from that active connection. The wire representation contains numeric registry identities, so raw native section packet bytes belong to that registry session; they are not a substitute for the independently versioned persistent named palette format.

A local immutable section copy can encode with `PacketByteBuf` over a temporary Netty buffer; snapshot the resulting owned byte array and release the buffer in `finally`. Decode with a newly owned section and an equally scoped buffer. The cube's signed X/Y/Z live in the custom envelope and must not be converted to `BlockPos.asLong`, `writeBlockPos` or a vanilla column packet.

## Bounds and representation choice

`PacketByteBuf.readByteArray(int maximumLength)`, `writeByteArray(byte[])`, `readString(int maximumLength)`, `readUuid`, `writeUuid`, `readIdentifier` and `writeIdentifier` exist. `PacketCodecs.byteArray(int maximumLength)` exists. Give the cube bytes a dedicated explicit wire bound, check it on encode as well as decode, reject empty/malformed/trailing data, and reject unsupported protocol versions and invalid world/cube bounds before publication. Prefer full signed `writeInt`/`readInt` fields for XYZ in the first protocol.

The native unknown-payload fallback bounds and Fabric safe split sizes are **1,048,576 bytes S2C** and **32,767 bytes C2S**. These are not substitutes for a bound in a registered application's codec. Fabric `registerLarge(id, codec, maxPayloadSize)` exists and enables split/reassembly above the safe threshold. A single tightly bounded section need not enable it. Keep C2S acknowledgements/control messages small. The storage format's existing 2MiB maximum is not an appropriate implicit network bound.

Two concrete first-slice choices are available:

| Representation | Useful property | Required constraint |
| --- | --- | --- |
| `ChunkSection.toPacket/readDataPacket` | Reuses compact native section palette/storage, one cube only, avoids named NBT parsing in the transfer path. | Active synchronized registry factory; explicit bounded byte array, e.g. a provisional 64KiB per cube; measure and reject oversized cases. Native palette cardinalities also require validation as detailed below. Recalculate counts and reject trailing data. |
| Existing `NativeCubeSnapshot.encode/decode` named NBT envelope | Reuses tested strict snapshot codec and embedded signed identity checks; preserves named palette structure used by storage. | Apply an independent smaller wire cap, retain bounded NBT tracker, verify inner position equals outer XYZ, and measure decode work. For compressed 64KiB wire data, stream into a separately bounded decompressed buffer of at most the existing 2MiB payload cap, then use the existing 16MiB NBT tracker. Existing 2MiB storage permission does not authorize an oversized unsplit S2C packet. |

The provisional 64KiB bound is an engineering proposal, not an audited proof that every possible modded registry/container fits. Rejection plus a measured diverse-palette test is preferable to silently expanding a transport budget. Neither representation contains entities, block entities, ticks or light.

### Native malformed-count follow-up

The pinned native section reader is **not** a strict application-level palette cardinality validator. The exact additional bytecode inspection found:

- `PalettedContainer.readPacket` calls `PacketByteBuf.readFixedLengthLongArray(existingStorage.getData())`. It does not allocate a long array from a wire-supplied varint count. The fixed reader reads directly into the supplied array.
- `getCompatibleData` allocates palette storage using `paletteProvider.getSize()` (4096 block entries or 64 biome entries) and the selected type's `bitsInMemory`. Block provider bit values 1..4 map to an array-4 type, 5..8 to fixed bimap types; biome 1..3 map to fixed array types. Other values select a dynamic/global type whose memory bits derive from the existing registry, rather than allocating `1 << incomingBits` entries.
- `ArrayPalette.readPacket` assigns a wire varint directly to its `size`, then reads that many IDs into its existing fixed array. An oversized count throws while indexing that array; negative or zero counts are not rejected there as a valid palette cardinality check.
- `BiMapPalette.readPacket` clears its map, reads a wire varint count and loops over that many IDs, calling `Int2ObjectBiMap.add`. There is no check that the count is positive, at most `1 << indexBits`, or free of duplicate entries. The map grows incrementally. Each iteration consumes at least one byte, so a huge count alone does not produce an immediate huge allocation before input is read. Nevertheless a 64KiB packet can feed tens of thousands of entries, excessive map growth and duplicate-identity probing; input byte size alone does not impose the intended 32..256-entry native palette bound.
- `SingularPalette.readPacket` reads one ID through `IndexedIterable.getOrThrow`. `IdListPalette.readPacket` reads no palette IDs.
- The general `PacketByteBuf.readLongArray(ByteBuf)` first checks its varint length against `readableBytes()/8` before allocating. This is separate from the fixed-array method actually used by the section reader. `readByteArray(maximumLength)` checks the upper bound before allocating, though a custom envelope can additionally reject negative/empty lengths and insufficient remaining input explicitly.

Therefore the first production transport should reuse the existing bounded named-NBT snapshot path unless it also supplies a strict native packet preflight validator for palette bits/cardinalities/remaining bytes before invoking the raw native reader. A bounded compressed input plus capped streaming decompression and existing bounded NBT parsing is a concrete functional option. Do not claim raw native packet decode is safe solely because the input byte array is 64KiB. Whichever path is chosen still needs malformed input tests and client aggregate/work budgets.

## Minimum functional integration proposal

Use actual registered payloads feeding a concrete bounded client palette scene, rather than introducing unused engine interfaces:

1. Server-issued scene reset/open: protocol version, dataset/world identity, Overworld dimension identity, fresh session token and explicit cube-world bounds/fingerprint. Client resets its bounded map only for a valid active connection and supported protocol. Scene identity must not be inferred solely from coordinate or world seed.
2. One-cube S2C upsert: protocol/session identity, full signed integer XYZ, monotonically ordered delivery/revision number and bounded native-section bytes. Server sends only after its repository request succeeds and the intended player/connection/session remains valid. Client validates identity, bounds, ordering and aggregate scene capacity, fully decodes into a locally owned immutable snapshot, then atomically replaces that cube. Record actual wire bytes and cube count.
3. One-cube S2C forget: matching session, XYZ and ordering token. Remove only the intended resident cube. Retain sufficient ordering/session state to prevent delayed worker output from reinstalling a forgotten cube. A fresh reset clears the prior scene and invalidates all work from the old session.
4. For the first real connection proof, a tiny C2S applied receipt is useful: session, delivery token, XYZ and accepted/rejected status. Send it only after scene publication/removal. The server validates it against its own bounded outstanding deliveries; never let an unsolicited receipt become permission to generate arbitrary client-requested cubes. A transport send callback alone cannot establish the same assertion.
5. Bound outstanding deliveries, aggregate client resident bytes/cubes and any queued decode work. Stop issuing beyond budget and release request leases after producing an immutable owned packet payload. A client rejection must not be logged as successful scene delivery. Do not perform repository disk work or wait for futures on Minecraft owning threads; hand completion back to the live server context and revalidate session before sending.

The real Fabric GameTest should explicitly send the +9048 and -10952 cubes to that client scene through the active play connection; verify exact signed identities, all 4096 block states and 64 biomes per cube or equivalent exact hashes, independently count only requested cubes, exercise replacement/forget/reset, and verify no native full-column payload is constructed. Include malformed/oversize/version/stale-session rejection and disconnect cleanup. Report this as independent cube networking/client-query acceptance only. Native movement/interaction packets still have the packed-position restrictions documented in the earlier audit, and remain a separate gameplay integration gate.
