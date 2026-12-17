package dev.neptune.cubic;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

/** Single inventory/component transfer, using the existing CRC/atomic envelope rather than a second file codec. */
public final class CubeItemTransferJournal implements AutoCloseable {
    public enum Kind { DROP, PICKUP }
    public record Intent(int format, UUID id, UUID player, Kind kind, int slot, CubePosition cube, UUID entity,
                         String item, String before, String after) {
        public Intent {
            Objects.requireNonNull(id); Objects.requireNonNull(player); Objects.requireNonNull(kind); Objects.requireNonNull(cube);
            Objects.requireNonNull(entity); Objects.requireNonNull(item); Objects.requireNonNull(before); Objects.requireNonNull(after);
            if (format != 1 || slot < 0 || slot > 8 || item.isEmpty() || before.isEmpty() || after.isEmpty() || before.equals(after)) {
                throw new IllegalArgumentException("Invalid item transfer intent");
            }
        }
    }
    private static final Gson JSON = new Gson();
    private final CubeFileStore store;
    private final CubeWorldDefinition definition;
    private final CubePosition slot;
    private final int maximumBytes;
    public static int maximumBytes(int payloadBytes) { return Math.addExact(4 * payloadBytes, 65536); }
    public static long diskBytes(int payloadBytes) { return 2L * maximumBytes(payloadBytes) + 65536; }
    public CubeItemTransferJournal(Path directory, CubeWorldDefinition definition, int payloadBytes) throws IOException {
        this.definition = definition; maximumBytes = maximumBytes(payloadBytes); slot = new CubePosition(0, Math.floorDiv(definition.minimumY(), 16), 0);
        store = new CubeFileStore(directory, definition, diskBytes(payloadBytes), maximumBytes);
        try { pending(); } catch (IOException | RuntimeException failure) { store.close(); throw failure; }
    }
    public synchronized Optional<Intent> pending() throws IOException {
        var bytes = store.read(slot); if (bytes.isEmpty() || bytes.orElseThrow().length == 0) { return Optional.empty(); }
        try {
            var intent = Objects.requireNonNull(JSON.fromJson(new String(bytes.orElseThrow(), StandardCharsets.UTF_8), Intent.class));
            if (!definition.contains(intent.cube())) { throw new IOException("Transfer escaped its world"); }
            return Optional.of(intent);
        } catch (RuntimeException failure) { throw new IOException("Invalid item transfer intent; retained", failure); }
    }
    public synchronized void prepare(Intent intent) throws IOException {
        if (pending().isPresent() || !definition.contains(intent.cube())) { throw new IOException("Another/invalid item transfer owns the journal"); }
        byte[] bytes = JSON.toJson(intent).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maximumBytes) { throw new IOException("Item transfer exceeds its record budget"); }
        store.write(slot, bytes);
    }
    public synchronized void clear(UUID id) throws IOException {
        if (!pending().orElseThrow(() -> new IOException("Missing item transfer")).id().equals(id)) { throw new IOException("Another transfer owns this intent"); }
        store.write(slot, new byte[0]);
    }
    @Override public synchronized void close() throws IOException { store.close(); }
}
