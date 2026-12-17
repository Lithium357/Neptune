package dev.neptune.config;

import java.util.Properties;

/** Saved bounds for independently loaded item components, including replay working space. */
public record CubeItemSettings(int format, long diskBytes, int maximumCubes, int maximumEntities,
                               int entitiesPerCube, int payloadBytes, int itemBytes, int batchBytes, int saveTicks) {
    public CubeItemSettings {
        if (format != 2 || maximumCubes < 27 || maximumCubes > 4096 || maximumEntities < 64 || maximumEntities > 65536
            || entitiesPerCube < 1 || entitiesPerCube > 256 || payloadBytes < 16384 || payloadBytes > 1048576 || itemBytes < 1024 || itemBytes > payloadBytes
            || batchBytes < payloadBytes + 16384 || batchBytes > 128 * 1048576 || diskBytes < 2L * batchBytes + dev.neptune.cubic.CubeItemTransferJournal.diskBytes(payloadBytes) + 1048576
            || diskBytes > 64L * 1024 * 1048576 || saveTicks < 1 || saveTicks > 1200 || (long) maximumCubes * payloadBytes + 16384 > batchBytes) {
            throw new IllegalArgumentException("Invalid cube item budgets/version");
        }
    }
    public static CubeItemSettings defaults() { return new CubeItemSettings(2, 256L * 1048576, 60, 1024, 64, 524288, 393216, 32 * 1048576, 100); }
    public long workingBytes() {
        return Math.addExact(16L * 1048576, Math.addExact(4L * batchBytes,
            Math.addExact(65L * maximumCubes * payloadBytes, (long) maximumEntities * 4096)));
    }
    public static CubeItemSettings fromProperties(Properties p) {
        var d = defaults(); String prefix = "cubes.items.";
        return new CubeItemSettings(2, Long.parseLong(p.getProperty(prefix + "diskBytes", "" + d.diskBytes)),
            Integer.parseInt(p.getProperty(prefix + "maximumCubes", "" + d.maximumCubes)), Integer.parseInt(p.getProperty(prefix + "maximumEntities", "" + d.maximumEntities)),
            Integer.parseInt(p.getProperty(prefix + "entitiesPerCube", "" + d.entitiesPerCube)), Integer.parseInt(p.getProperty(prefix + "payloadBytes", "" + d.payloadBytes)), Integer.parseInt(p.getProperty(prefix + "itemBytes", "" + d.itemBytes)),
            Integer.parseInt(p.getProperty(prefix + "batchBytes", "" + d.batchBytes)), Integer.parseInt(p.getProperty(prefix + "saveTicks", "" + d.saveTicks)));
    }
    public void write(Properties p) {
        p.setProperty("cubes.items.diskBytes", "" + diskBytes); p.setProperty("cubes.items.maximumCubes", "" + maximumCubes);
        p.setProperty("cubes.items.maximumEntities", "" + maximumEntities); p.setProperty("cubes.items.entitiesPerCube", "" + entitiesPerCube);
        p.setProperty("cubes.items.payloadBytes", "" + payloadBytes); p.setProperty("cubes.items.batchBytes", "" + batchBytes); p.setProperty("cubes.items.saveTicks", "" + saveTicks);
        p.setProperty("cubes.items.itemBytes", "" + itemBytes);
    }
}
