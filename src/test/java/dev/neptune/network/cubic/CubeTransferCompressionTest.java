package dev.neptune.network.cubic;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class CubeTransferCompressionTest {
    @Test void roundTripsSmallMixedAndMaximumBoundedRawPayloads() throws Exception {
        byte[] mixed = new byte[32768];
        new Random(47).nextBytes(mixed);
        byte[] maximum = new byte[CubeTransferCompression.MAXIMUM_RAW_BYTES];
        for (int index = 0; index < maximum.length; index++) { maximum[index] = (byte) (index % 251); }
        for (byte[] raw : new byte[][]{new byte[]{37}, mixed, maximum}) {
            byte[] compressed = CubeTransferCompression.pack(raw);
            assertTrue(compressed.length > 0);
            assertTrue(compressed.length <= CubeTransferCompression.MAXIMUM_WIRE_BYTES);
            byte[] restored = CubeTransferCompression.unpack(raw.length, compressed);
            assertArrayEquals(raw, restored);
            assertNotSame(raw, restored, "Decoded data is independently owned");
        }
    }

    @Test void incompressibleRawPayloadFailsWireBudgetRatherThanReturningAnOversizedPacket() {
        byte[] raw = new byte[2 * CubeTransferCompression.MAXIMUM_WIRE_BYTES];
        new Random(1313165396L).nextBytes(raw);
        assertThrows(IOException.class, () -> CubeTransferCompression.pack(raw));
    }

    @Test void emptyAndOutOfRangeRawAndWireDeclarationsAreRejected() throws Exception {
        assertThrows(IOException.class, () -> CubeTransferCompression.pack(new byte[0]));
        assertThrows(IOException.class, () -> CubeTransferCompression.pack(new byte[CubeTransferCompression.MAXIMUM_RAW_BYTES + 1]));
        byte[] valid = CubeTransferCompression.pack(new byte[]{1});
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(0, valid));
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(-1, valid));
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(CubeTransferCompression.MAXIMUM_RAW_BYTES + 1, valid));
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(1, new byte[0]));
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(1, new byte[CubeTransferCompression.MAXIMUM_WIRE_BYTES + 1]));
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(1, independentGzip(new byte[0])));
    }

    @Test void truncatedHeaderBodyAndTrailerCannotBeMistakenForACompleteCube() throws Exception {
        byte[] raw = new byte[8192];
        new Random(9048).nextBytes(raw);
        byte[] compressed = CubeTransferCompression.pack(raw);
        for (int truncatedLength : new int[]{1, 9, compressed.length / 2, compressed.length - 8, compressed.length - 1}) {
            byte[] truncated = Arrays.copyOf(compressed, truncatedLength);
            assertThrows(IOException.class, () -> CubeTransferCompression.unpack(raw.length, truncated),
                "Truncation at " + truncatedLength + " must reject without publishing decoded bytes");
        }
    }

    @Test void corruptHeaderDeflateBodyAndCrcAreRejectedEvenWithCorrectDeclaredRawLength() throws Exception {
        byte[] raw = new byte[4096];
        new Random(-10952).nextBytes(raw);
        byte[] compressed = CubeTransferCompression.pack(raw);
        for (int corruptIndex : new int[]{0, compressed.length / 2, compressed.length - 8}) {
            byte[] corrupt = compressed.clone();
            corrupt[corruptIndex] ^= 1;
            assertThrows(IOException.class, () -> CubeTransferCompression.unpack(raw.length, corrupt),
                "Corruption at " + corruptIndex + " must fail format or checksum validation");
        }
    }

    @Test void declaredRawLengthMustMatchExactlyInBothDirections() throws Exception {
        byte[] raw = new byte[4096];
        Arrays.fill(raw, (byte) 17);
        byte[] compressed = CubeTransferCompression.pack(raw);
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(raw.length - 1, compressed));
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(raw.length + 1, compressed));
        assertArrayEquals(raw, CubeTransferCompression.unpack(raw.length, compressed));
    }

    @Test void independentlyConstructedGzipBombCannotExpandBeyondDeclaredMaximumCube() throws Exception {
        byte[] oversizedRaw = new byte[CubeTransferCompression.MAXIMUM_RAW_BYTES + 1];
        byte[] compressed = independentGzip(oversizedRaw);
        assertTrue(compressed.length < CubeTransferCompression.MAXIMUM_WIRE_BYTES,
            "This negative control fits the wire cap while expanding beyond the raw cap");
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(CubeTransferCompression.MAXIMUM_RAW_BYTES, compressed),
            "Reader may retain only the bounded declared raw data and probe for excess, never collect the expanded stream");
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(oversizedRaw.length, compressed),
            "An oversized declaration is rejected before decompression");
    }

    @Test void concatenatedGzipMemberContainingAdditionalDataCannotHideAfterDeclaredCube() throws Exception {
        byte[] first = independentGzip(new byte[]{1, 2, 3});
        byte[] second = independentGzip(new byte[]{4});
        byte[] joined = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, joined, first.length, second.length);
        assertThrows(IOException.class, () -> CubeTransferCompression.unpack(3, joined));
    }

    private static byte[] independentGzip(byte[] raw) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(bytes)) { gzip.write(raw); }
        return bytes.toByteArray();
    }
}
