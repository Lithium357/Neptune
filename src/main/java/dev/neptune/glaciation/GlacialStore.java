package dev.neptune.glaciation;

import com.google.gson.Gson;
import dev.neptune.geography.FixedMath;
import dev.neptune.landscape.LandscapeDataset;
import dev.neptune.landscape.LandscapeField;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class GlacialStore {
    private static final int MAGIC = 0x4e504931;
    private GlacialStore() { }

    public static GlacialDataset open(Path file, LandscapeDataset landscape) throws IOException {
        int count = landscape.width() * landscape.height();
        if (count * 128L + 16777216 > landscape.plan().settings().workingMiB() * 1048576L) {
            throw new IOException("Glacial snapshot exceeds configured working budget");
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (var channel = FileChannel.open(file.resolveSibling(file.getFileName() + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) { throw new IOException("Glacial snapshot is locked by another process"); }
            if (Files.exists(file)) { return read(file, landscape); }
            var dataset = GlacialDataset.generate(landscape);
            write(file, dataset);
            return dataset;
        }
    }

    private static void write(Path file, GlacialDataset dataset) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".pending-" + UUID.randomUUID());
        var landscape = dataset.landscape();
        try {
            try (var output = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(temporary))))) {
                output.writeInt(MAGIC); output.writeInt(GlacialDataset.VERSION); output.writeInt(IceFlowNetwork.VERSION);
                output.writeInt(GlacialReference.VERSION); output.writeInt(LandscapeDataset.VERSION);
                output.writeUTF(landscape.plan().fingerprint());
                output.writeInt(landscape.spacing()); output.writeInt(landscape.width()); output.writeInt(landscape.height());
                output.writeInt(GlacialDataset.FIELDS);
                output.writeUTF(new Gson().toJson(dataset.flowMetrics()));
                for (int[] field : dataset.fields()) {
                    for (int value : field) { output.writeInt(value); }
                }
            }
            if (Files.size(temporary) > landscape.plan().settings().storageBudgetMiB() * 1048576L) {
                throw new IOException("Glacial snapshot exceeds disk budget");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static GlacialDataset read(Path file, LandscapeDataset landscape) throws IOException {
        if (Files.size(file) > landscape.plan().settings().storageBudgetMiB() * 1048576L) { throw new IOException("Glacial snapshot exceeds disk budget"); }
        try (var input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (input.readInt() != MAGIC || input.readInt() != GlacialDataset.VERSION || input.readInt() != IceFlowNetwork.VERSION
                || input.readInt() != GlacialReference.VERSION || input.readInt() != LandscapeDataset.VERSION
                || !input.readUTF().equals(landscape.plan().fingerprint()) || input.readInt() != landscape.spacing()
                || input.readInt() != landscape.width() || input.readInt() != landscape.height() || input.readInt() != GlacialDataset.FIELDS) {
                throw new IOException("Incompatible glacial snapshot versions, seed, settings or shape");
            }
            IceFlowNetwork.Metrics metrics;
            try { metrics = new Gson().fromJson(input.readUTF(), IceFlowNetwork.Metrics.class); }
            catch (RuntimeException failure) { throw new IOException("Invalid glacial metrics", failure); }
            if (metrics == null || metrics.snowfallMass() < 0 || metrics.meltedMass() < 0 || metrics.calvedMass() < 0 || metrics.retainedMass() < 0
                || metrics.snowfallMass() != metrics.meltedMass() + metrics.calvedMass() + metrics.retainedMass()) {
                throw new IOException("Invalid glacial mass budget");
            }
            int count = landscape.width() * landscape.height();
            int[][] fields = new int[GlacialDataset.FIELDS][count];
            for (int[] field : fields) {
                for (int cell = 0; cell < count; cell++) { field[cell] = input.readInt(); }
            }
            if (input.read() != -1) { throw new IOException("Unexpected trailing glacial payload"); }
            validate(landscape, fields);
            return new GlacialDataset(landscape, fields, metrics);
        }
    }

    private static void validate(LandscapeDataset landscape, int[][] fields) throws IOException {
        var settings = landscape.plan().settings();
        int count = landscape.width() * landscape.height();
        for (int cell = 0; cell < count; cell++) {
            int next = fields[GlacialDataset.RECEIVER][cell];
            if (fields[GlacialDataset.BED][cell] < settings.minY() || fields[GlacialDataset.BED][cell] > settings.maximumY()
                || fields[GlacialDataset.HEAD][cell] < settings.minY() || fields[GlacialDataset.HEAD][cell] > settings.maximumY()
                || fields[GlacialDataset.WIDTH][cell] < 0 || fields[GlacialDataset.WIDTH][cell] > 384
                || fields[GlacialDataset.SPEED][cell] < 0 || fields[GlacialDataset.SPEED][cell] > 1000
                || fields[GlacialDataset.SOURCE][cell] < 0 || fields[GlacialDataset.SOURCE][cell] > 4096
                || next < -1 || next >= count || fields[GlacialDataset.OUTLET][cell] < 0 || fields[GlacialDataset.OUTLET][cell] >= count
                || fields[GlacialDataset.DISTANCE][cell] < 0) { throw new IOException("Invalid glacial field value"); }
            if (next < 0) {
                if (fields[GlacialDataset.OUTLET][cell] != cell || fields[GlacialDataset.DISTANCE][cell] != 0) { throw new IOException("Invalid glacial outlet"); }
            } else {
                int dx = next % landscape.width() - cell % landscape.width(), dz = next / landscape.width() - cell / landscape.width();
                int height = landscape.value(LandscapeField.BASE_ELEVATION, cell) + landscape.value(LandscapeField.THERMAL_DELTA, cell);
                int lower = landscape.value(LandscapeField.BASE_ELEVATION, next) + landscape.value(LandscapeField.THERMAL_DELTA, next);
                int length = (int) FixedMath.squareRoot((long) (dx * dx + dz * dz) * landscape.spacing() * landscape.spacing());
                if (Math.abs(dx) > 1 || Math.abs(dz) > 1 || height <= lower
                    || fields[GlacialDataset.OUTLET][cell] != fields[GlacialDataset.OUTLET][next]
                    || fields[GlacialDataset.DISTANCE][cell] != fields[GlacialDataset.DISTANCE][next] + length
                    || fields[GlacialDataset.WIDTH][cell] > 0 && fields[GlacialDataset.HEAD][cell] < fields[GlacialDataset.HEAD][next]) {
                    throw new IOException("Invalid glacial flow continuity");
                }
            }
        }
    }
}
