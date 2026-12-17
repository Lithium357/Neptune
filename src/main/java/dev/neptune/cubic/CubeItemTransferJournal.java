package dev.neptune.cubic;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

/** Single inventory/component transfer, using the existing CRC/atomic envelope rather than a second file codec. */
public final class CubeItemTransferJournal implements AutoCloseable {
    public enum Kind { DROP, PICKUP, MINE }
    public record Mining(int x, int y, int z, String block, String toolAfter, int damage) {
        public Mining {
            Objects.requireNonNull(block); Objects.requireNonNull(toolAfter);
            if (block.isEmpty() || block.length() > 8192 || toolAfter.isEmpty() || damage < 0) { throw new IllegalArgumentException("Invalid mining outcome"); }
            CubePosition.fromBlock(x, y, z);
        }
    }
    public record Intent(int format, UUID id, UUID player, Kind kind, int slot, CubePosition cube, UUID entity,
                         String item, String before, String after, Mining mining) {
        public Intent(int format, UUID id, UUID player, Kind kind, int slot, CubePosition cube, UUID entity, String item, String before, String after) {
            this(format, id, player, kind, slot, cube, entity, item, before, after, null);
        }
        public Intent {
            Objects.requireNonNull(id); Objects.requireNonNull(player); Objects.requireNonNull(kind); Objects.requireNonNull(cube);
            Objects.requireNonNull(entity); Objects.requireNonNull(item); Objects.requireNonNull(before); Objects.requireNonNull(after);
            if ((kind == Kind.MINE ? format != 2 || mining == null : format != 1 || mining != null)
                || slot < 0 || slot > 8 || item.isEmpty() || before.isEmpty() || after.isEmpty() || before.equals(after)
                || mining != null && !cube.equals(CubePosition.fromBlock(mining.x(), mining.y(), mining.z()))) {
                throw new IllegalArgumentException("Invalid item transfer intent");
            }
        }
    }
    private static final Gson JSON = new Gson();
    private final CubeFileStore store;
    private final CubeWorldDefinition definition;
    private final CubePosition slot;
    private final int maximumBytes;
    private final boolean miningSupported;
    public static int maximumBytes(int payloadBytes) { return Math.addExact(4 * payloadBytes, 65536); }
    public static long diskBytes(int payloadBytes) { return 2L * maximumBytes(payloadBytes) + 65536; }
    public static long diskBytes(int payloadBytes, boolean mining) { return mining ? 2L * (6L * payloadBytes + 65536) + 65536 : diskBytes(payloadBytes); }
    public CubeItemTransferJournal(Path directory, CubeWorldDefinition definition, int payloadBytes) throws IOException {
        this(directory, definition, payloadBytes, false);
    }
    public CubeItemTransferJournal(Path directory, CubeWorldDefinition definition, int payloadBytes, boolean miningSupported) throws IOException {
        this.definition = definition; this.miningSupported = miningSupported;
        maximumBytes = miningSupported ? Math.addExact(6 * payloadBytes, 65536) : maximumBytes(payloadBytes);
        slot = new CubePosition(0, Math.floorDiv(definition.minimumY(), 16), 0);
        store = new CubeFileStore(directory, definition, diskBytes(payloadBytes, miningSupported), maximumBytes);
        try { pending(); } catch (IOException | RuntimeException failure) { store.close(); throw failure; }
    }
    public synchronized Optional<Intent> pending() throws IOException {
        var bytes = store.read(slot); if (bytes.isEmpty() || bytes.orElseThrow().length == 0) { return Optional.empty(); }
        try {
            var intent = Objects.requireNonNull(JSON.fromJson(new String(bytes.orElseThrow(), StandardCharsets.UTF_8), Intent.class));
            if (!supported(intent)) { throw new IOException("Transfer escaped its world or supported source mode"); }
            return Optional.of(intent);
        } catch (RuntimeException failure) { throw new IOException("Invalid item transfer intent; retained", failure); }
    }
    public synchronized void prepare(Intent intent) throws IOException {
        if (pending().isPresent() || !supported(intent)) { throw new IOException("Another/invalid item transfer owns the journal"); }
        byte[] bytes = JSON.toJson(intent).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maximumBytes) { throw new IOException("Item transfer exceeds its record budget"); }
        store.write(slot, bytes);
    }
    public synchronized void clear(UUID id) throws IOException {
        if (!pending().orElseThrow(() -> new IOException("Missing item transfer")).id().equals(id)) { throw new IOException("Another transfer owns this intent"); }
        store.write(slot, new byte[0]);
    }
    private boolean supported(Intent intent) {
        return definition.contains(intent.cube()) && (intent.kind() != Kind.MINE || miningSupported
            && definition.containsBlock(intent.mining().x(), intent.mining().y(), intent.mining().z()));
    }
    @Override public synchronized void close() throws IOException { store.close(); }
}
