package dev.neptune.glaciation;

import dev.neptune.geography.FixedMath;

import java.util.Arrays;

/** Steady climatic ice budget routed over true downhill terrain; units are model mass, not annual metres. */
public final class IceFlowNetwork {
    public static final int VERSION = 1;
    private final int[] receivers;
    private final int[] sources;
    private final long[] flux;
    private final int[] thickness;
    private final int[] erosion;
    private final int[] speed;
    private final Metrics metrics;

    public record Metrics(long snowfallMass, long meltedMass, long calvedMass, long retainedMass,
                          int icyCells, int accumulationCells, int ablationCells, int maximumThickness,
                          long maximumFlux, long conservativeWorkingBytes, double hostMilliseconds) { }

    private IceFlowNetwork(int[] receivers, int[] sources, long[] flux, int[] thickness, int[] erosion, int[] speed, Metrics metrics) {
        this.receivers = receivers; this.sources = sources; this.flux = flux;
        this.thickness = thickness; this.erosion = erosion; this.speed = speed; this.metrics = metrics;
    }

    public static IceFlowNetwork calculate(int width, int height, int spacing, int seaLevel,
                                          int[] elevation, int[] temperature, int[] precipitation, long workingBudgetBytes) {
        return calculate(width, height, spacing, seaLevel, elevation, temperature, precipitation, workingBudgetBytes, -2032, 2031);
    }

    public static IceFlowNetwork calculate(int width, int height, int spacing, int seaLevel,
                                          int[] elevation, int[] temperature, int[] precipitation, long workingBudgetBytes, int minimumY, int maximumY) {
        long requested = (long) width * height;
        long working = requested * 80 + 16777216;
        if (width < 1 || height < 1 || spacing < 1 || spacing > 4096 || requested > 4194304
            || elevation.length != requested || temperature.length != requested || precipitation.length != requested
            || working > workingBudgetBytes || minimumY < -12288 || maximumY > 12287 || minimumY >= maximumY) {
            throw new IllegalArgumentException("Glacial network exceeds configured shape or working budget");
        }
        int count = Math.toIntExact(requested);
        long start = System.nanoTime();
        int[] receivers = new int[count];
        int[] donors = new int[count];
        int[] sources = new int[count];
        int[] meltCapacity = new int[count];
        long[] flux = new long[count];
        int[] thickness = new int[count];
        int[] erosion = new int[count];
        int[] speed = new int[count];
        Arrays.fill(receivers, -1);
        long snowfallMass = 0;
        for (int cell = 0; cell < count; cell++) {
            if (temperature[cell] < -1000 || temperature[cell] > 1000 || precipitation[cell] < 0 || precipitation[cell] > 10000
                || elevation[cell] < minimumY || elevation[cell] > maximumY) {
                throw new IllegalArgumentException("Invalid glacial climate or elevation");
            }
            if (elevation[cell] <= seaLevel) { continue; }
            sources[cell] = elevation[cell] > seaLevel + 64 && precipitation[cell] >= 100
                ? Math.min(4096, Math.max(0, -temperature[cell] - 10) * precipitation[cell] / 100) : 0;
            snowfallMass += sources[cell];
            meltCapacity[cell] = Math.max(0, temperature[cell] + 10) * 24 + Math.max(0, 100 - precipitation[cell]);
            int x = cell % width, z = cell / width;
            long bestSlope = 0;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx, nz = z + dz;
                    if (dx == 0 && dz == 0 || nx < 0 || nz < 0 || nx >= width || nz >= height) { continue; }
                    int neighbor = nz * width + nx;
                    long drop = elevation[cell] - (long) elevation[neighbor];
                    long slope = drop * 1000000 / (dx != 0 && dz != 0 ? 1414 : 1000);
                    if (slope > bestSlope) { bestSlope = slope; receivers[cell] = neighbor; }
                }
            }
            if (receivers[cell] >= 0) { donors[receivers[cell]]++; }
        }
        int[] queue = new int[count];
        int queued = 0;
        for (int cell = 0; cell < count; cell++) {
            if (donors[cell] == 0) { queue[queued++] = cell; }
        }
        long meltedMass = 0, calvedMass = 0, retainedMass = 0, maximumFlux = 0;
        int icyCells = 0, accumulationCells = 0, ablationCells = 0, maximumThickness = 0;
        for (int step = 0; step < queued; step++) {
            int cell = queue[step];
            long available = flux[cell] + sources[cell];
            if (elevation[cell] <= seaLevel) {
                calvedMass += available;
                flux[cell] = 0;
                continue;
            }
            long melted = Math.min(available, meltCapacity[cell]);
            meltedMass += melted;
            flux[cell] = available - melted;
            maximumFlux = Math.max(maximumFlux, flux[cell]);
            int next = receivers[cell];
            int drop = next < 0 ? 0 : elevation[cell] - elevation[next];
            if (flux[cell] >= 128) {
                int root = (int) FixedMath.squareRoot(flux[cell]);
                thickness[cell] = Math.min(192, root * 3 / 2);
                erosion[cell] = Math.min(160, root / 2 + Math.min(64, drop / 4));
                speed[cell] = Math.max(1, Math.min(1000, root / 8 + drop * 1000 / spacing));
                icyCells++;
                if (sources[cell] > melted) { accumulationCells++; } else { ablationCells++; }
                maximumThickness = Math.max(maximumThickness, thickness[cell]);
            }
            if (next < 0) {
                retainedMass += flux[cell];
            } else {
                flux[next] += flux[cell];
                if (--donors[next] == 0) { queue[queued++] = next; }
            }
        }
        if (queued != count || snowfallMass != meltedMass + calvedMass + retainedMass) {
            throw new IllegalStateException("Glacial routing cycle or mass-budget failure");
        }
        var metrics = new Metrics(snowfallMass, meltedMass, calvedMass, retainedMass, icyCells, accumulationCells, ablationCells,
            maximumThickness, maximumFlux, working, (System.nanoTime() - start) / 1e6);
        return new IceFlowNetwork(receivers, sources, flux, thickness, erosion, speed, metrics);
    }

    public int cells() { return receivers.length; }
    public int receiver(int cell) { return receivers[cell]; }
    public int source(int cell) { return sources[cell]; }
    public long flux(int cell) { return flux[cell]; }
    public int thickness(int cell) { return thickness[cell]; }
    public int erosion(int cell) { return erosion[cell]; }
    public int speed(int cell) { return speed[cell]; }
    public Metrics metrics() { return metrics; }
}
