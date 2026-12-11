package dev.neptune.network.cubic;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class CubeTransferCompression {
    public static final int MAXIMUM_WIRE_BYTES = 65536;
    public static final int MAXIMUM_RAW_BYTES = 2 * 1048576;
    private CubeTransferCompression() { }
    public static byte[] pack(byte[] raw) throws IOException {
        if (raw.length == 0 || raw.length > MAXIMUM_RAW_BYTES) { throw new IOException("Invalid uncompressed cube transfer size"); }
        var bytes = new ByteArrayOutputStream(Math.min(raw.length, MAXIMUM_WIRE_BYTES));
        var bounded = new OutputStream() {
            @Override public void write(int value) throws IOException {
                if (bytes.size() >= MAXIMUM_WIRE_BYTES) { throw new IOException("Cube exceeds bounded wire payload"); }
                bytes.write(value);
            }
            @Override public void write(byte[] data, int offset, int length) throws IOException {
                if (length > MAXIMUM_WIRE_BYTES - bytes.size()) { throw new IOException("Cube exceeds bounded wire payload"); }
                bytes.write(data, offset, length);
            }
        };
        try (var gzip = new GZIPOutputStream(bounded)) { gzip.write(raw); }
        return bytes.toByteArray();
    }
    public static byte[] unpack(int rawLength, byte[] compressed) throws IOException {
        if (rawLength < 1 || rawLength > MAXIMUM_RAW_BYTES || compressed.length < 1 || compressed.length > MAXIMUM_WIRE_BYTES) {
            throw new IOException("Invalid cube wire/decompression bounds");
        }
        try (var gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] raw = gzip.readNBytes(rawLength);
            if (raw.length != rawLength || gzip.read() != -1) { throw new IOException("Cube decompressed size mismatch"); }
            return raw;
        }
    }
}
