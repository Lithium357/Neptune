package dev.neptune.network.cubic;

import java.util.Properties;

/** Runtime transport budgets, independent of persisted geography settings. */
public record CubeStreamLimits(int maximumResidentCubes, long maximumResidentBytes, int maximumPendingMessages,
                               long maximumPendingBytes, int messagesPerTick, long decodeBudgetNanos,
                               int maximumInFlight, long receiptTimeoutNanos) {
    public CubeStreamLimits {
        if (maximumResidentCubes < 1 || maximumResidentCubes > 1048576 || maximumResidentBytes < 1048576
            || maximumPendingMessages < 1 || maximumPendingMessages > 4096 || maximumPendingBytes < 131072
            || messagesPerTick < 1 || messagesPerTick > maximumPendingMessages || decodeBudgetNanos < 100000
            || decodeBudgetNanos > 100000000 || maximumInFlight < 1 || maximumInFlight > maximumPendingMessages
            || receiptTimeoutNanos < 1000000000L || receiptTimeoutNanos > 300000000000L) {
            throw new IllegalArgumentException("Invalid cube stream budgets");
        }
    }
    public static CubeStreamLimits defaults() {
        return new CubeStreamLimits(32768, 128L * 1048576, 64, 4L * 1048576, 8, 2000000, 8, 10000000000L);
    }
    public static CubeStreamLimits fromProperties(Properties properties) {
        var d = defaults();
        return new CubeStreamLimits(Integer.parseInt(properties.getProperty("cubes.stream.maximumResidentCubes", "" + d.maximumResidentCubes)),
            amount(properties, "residentBytes", "residentMiB", 128, 1048576),
            Integer.parseInt(properties.getProperty("cubes.stream.maximumPendingMessages", "64")),
            amount(properties, "pendingBytes", "pendingMiB", 4, 1048576),
            Integer.parseInt(properties.getProperty("cubes.stream.messagesPerTick", "8")),
            amount(properties, "decodeBudgetNanos", "decodeBudgetMicros", 2000, 1000),
            Integer.parseInt(properties.getProperty("cubes.stream.maximumInFlight", "8")),
            amount(properties, "receiptTimeoutNanos", "receiptTimeoutSeconds", 10, 1000000000));
    }
    private static long amount(Properties properties, String exact, String legacy, long fallback, long multiplier) {
        String precise = properties.getProperty("cubes.stream." + exact);
        return precise == null ? Math.multiplyExact(Long.parseLong(properties.getProperty("cubes.stream." + legacy, "" + fallback)), multiplier)
            : Long.parseLong(precise);
    }
    public void write(Properties properties) {
        properties.setProperty("cubes.stream.maximumResidentCubes", "" + maximumResidentCubes);
        properties.setProperty("cubes.stream.residentBytes", "" + maximumResidentBytes);
        properties.setProperty("cubes.stream.maximumPendingMessages", "" + maximumPendingMessages);
        properties.setProperty("cubes.stream.pendingBytes", "" + maximumPendingBytes);
        properties.setProperty("cubes.stream.messagesPerTick", "" + messagesPerTick);
        properties.setProperty("cubes.stream.decodeBudgetNanos", "" + decodeBudgetNanos);
        properties.setProperty("cubes.stream.maximumInFlight", "" + maximumInFlight);
        properties.setProperty("cubes.stream.receiptTimeoutNanos", "" + receiptTimeoutNanos);
    }
}
