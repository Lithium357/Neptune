package dev.neptune.landscape;

import dev.neptune.compute.ComputeBackend;
import dev.neptune.geography.GeographicPlan;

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

public final class LandscapeStore {
    private static final int MAGIC = 0x4e504c31;

    private LandscapeStore() {
    }

    public static LandscapeDataset open(Path file, GeographicPlan plan, int spacing, ComputeBackend backend) throws IOException {
        LandscapeDataset.dimensions(plan, spacing);
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (var channel = FileChannel.open(file.resolveSibling(file.getFileName() + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) {
                throw new IOException("Landscape dataset is locked by another process");
            }
            if (Files.exists(file)) {
                return read(file, plan, spacing);
            }
            LandscapeDataset dataset = LandscapeDataset.generate(plan, spacing, backend);
            write(file, dataset);
            return dataset;
        }
    }

    private static void write(Path file, LandscapeDataset dataset) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".pending-" + UUID.randomUUID());
        try {
            try (var output = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(temporary))))) {
                output.writeInt(MAGIC);
                output.writeInt(LandscapeDataset.VERSION);
                output.writeUTF(dataset.plan().fingerprint());
                output.writeInt(dataset.spacing());
                output.writeInt(dataset.width());
                output.writeInt(dataset.height());
                output.writeInt(LandscapeField.COUNT);
                for (int[] field : dataset.fields()) {
                    for (int value : field) {
                        output.writeInt(value);
                    }
                }
            }
            if (Files.size(temporary) > dataset.plan().settings().storageBudgetMiB() * 1048576L) {
                throw new IOException("Landscape exceeds configured storage budget");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static LandscapeDataset read(Path file, GeographicPlan plan, int spacing) throws IOException {
        int[] dimensions = LandscapeDataset.dimensions(plan, spacing);
        if (Files.size(file) > plan.settings().storageBudgetMiB() * 1048576L) {
            throw new IOException("Persisted landscape exceeds storage budget");
        }
        try (var input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (input.readInt() != MAGIC || input.readInt() != LandscapeDataset.VERSION
                || !input.readUTF().equals(plan.fingerprint()) || input.readInt() != spacing
                || input.readInt() != dimensions[0] || input.readInt() != dimensions[1]
                || input.readInt() != LandscapeField.COUNT) {
                throw new IOException("Landscape settings/seed/format do not match");
            }
            int count = dimensions[0] * dimensions[1];
            int[][] fields = new int[LandscapeField.COUNT][count];
            for (int[] field : fields) {
                for (int index = 0; index < count; index++) {
                    field[index] = input.readInt();
                }
            }
            if (input.read() != -1) {
                throw new IOException("Unexpected trailing landscape data");
            }
            long runoff = 0;
            int lakes = 0;
            int rivers = 0;
            for (int cell = 0; cell < count; cell++) {
                int receiver = fields[LandscapeField.RECEIVER.ordinal()][cell];
                if (receiver < -1 || receiver >= count || receiver == cell) {
                    throw new IOException("Invalid landscape receiver");
                }
                if (receiver == -1) { runoff += fields[LandscapeField.ACCUMULATION.ordinal()][cell]; }
                int elevation = fields[LandscapeField.BASE_ELEVATION.ordinal()][cell] + fields[LandscapeField.THERMAL_DELTA.ordinal()][cell];
                if (elevation > plan.settings().seaLevel()) {
                    if (fields[LandscapeField.SPILL_HEIGHT.ordinal()][cell] - elevation >= 2) { lakes++; }
                    if (fields[LandscapeField.ACCUMULATION.ordinal()][cell] >= 128) { rivers++; }
                }
            }
            var metrics = new LandscapeDataset.Metrics(0, 0, 0, 0, 0, 0, (long) count * LandscapeField.COUNT * 4,
                (long) count * 128 + 16777216, runoff, runoff, lakes, rivers);
            return new LandscapeDataset(plan, spacing, dimensions[0], dimensions[1], fields, metrics);
        }
    }
}
