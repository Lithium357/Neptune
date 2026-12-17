package dev.neptune.storage;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;
import java.util.Arrays;

/** Reject oversized encodings while writing, before a growing output buffer can exceed its reservation. */
public final class BoundedByteOutput extends OutputStream {
    private final int maximumBytes;
    private byte[] bytes;
    private int size;
    public BoundedByteOutput(int maximumBytes) {
        if (maximumBytes < 0) { throw new IllegalArgumentException("Negative byte budget"); }
        this.maximumBytes = maximumBytes; bytes = new byte[Math.min(1024, maximumBytes)];
    }
    private void require(int length) throws IOException {
        if (length > maximumBytes - size) { throw new IOException("Encoded value exceeds its " + maximumBytes + " byte budget"); }
        int required = size + length;
        if (required > bytes.length) { bytes = Arrays.copyOf(bytes, (int) Math.max(required, Math.min(maximumBytes, Math.max(1L, 2L * bytes.length)))); }
    }
    @Override public void write(int value) throws IOException { require(1); bytes[size++] = (byte) value; }
    @Override public void write(byte[] value, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, value.length); require(length); System.arraycopy(value, offset, bytes, size, length); size += length;
    }
    public byte[] toByteArray() { return Arrays.copyOf(bytes, size); }
}
