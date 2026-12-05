package dev.neptune.hydrology;

import java.util.Arrays;

/** Global eight-neighbor priority flood with deterministic flat routing and runoff accumulation. */
public final class DrainageNetwork {
    private final int width;
    private final int height;
    private final int[] receiver;
    private final int[] spillHeight;
    private final int[] order;
    private final long[] accumulation;
    private final long runoff;

    private DrainageNetwork(int width, int height, int[] receiver, int[] spillHeight,
                            int[] order, long[] accumulation, long runoff) {
        this.width = width;
        this.height = height;
        this.receiver = receiver;
        this.spillHeight = spillHeight;
        this.order = order;
        this.accumulation = accumulation;
        this.runoff = runoff;
    }

    public static DrainageNetwork calculate(int width, int height, int[] elevation, int[] precipitation, int seaLevel) {
        int count = Math.multiplyExact(width, height);
        if (width < 2 || height < 2 || count > 4194304 || elevation.length != count || precipitation.length != count) {
            throw new IllegalArgumentException("Invalid bounded drainage grid");
        }
        int[] receiver = new int[count];
        int[] spill = new int[count];
        int[] order = new int[count];
        boolean[] visited = new boolean[count];
        Arrays.fill(receiver, -1);
        var heap = new FloodHeap(count, spill);
        for (int index = 0; index < count; index++) {
            if (precipitation[index] < 0 || precipitation[index] > 10000) {
                throw new IllegalArgumentException("Precipitation outside supported range");
            }
            int x = index % width;
            int z = index / width;
            if (elevation[index] <= seaLevel || x == 0 || z == 0 || x == width - 1 || z == height - 1) {
                spill[index] = Math.max(seaLevel, elevation[index]);
                visited[index] = true;
                heap.add(index);
            }
        }
        int processed = 0;
        while (!heap.empty()) {
            int current = heap.remove();
            order[processed++] = current;
            int x = current % width;
            int z = current / width;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx;
                    int nz = z + dz;
                    if (nx < 0 || nz < 0 || nx >= width || nz >= height) {
                        continue;
                    }
                    int next = nz * width + nx;
                    if (!visited[next]) {
                        visited[next] = true;
                        spill[next] = Math.max(elevation[next], spill[current]);
                        receiver[next] = current;
                        heap.add(next);
                    }
                }
            }
        }
        if (processed != count) {
            throw new IllegalStateException("Drainage flood did not visit every cell");
        }
        for (int cell = 0; cell < count; cell++) {
            if (receiver[cell] < 0) {
                continue;
            }
            int x = cell % width;
            int z = cell / width;
            long steepest = 0;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx;
                    int nz = z + dz;
                    if (nx < 0 || nz < 0 || nx >= width || nz >= height || dx == 0 && dz == 0) {
                        continue;
                    }
                    int neighbor = nz * width + nx;
                    long slope = (spill[cell] - (long) spill[neighbor]) * 1000 / (dx != 0 && dz != 0 ? 1414 : 1000);
                    if (slope > steepest) {
                        steepest = slope;
                        receiver[cell] = neighbor;
                    }
                }
            }
        }
        long[] accumulation = new long[count];
        long runoff = 0;
        for (int index = 0; index < count; index++) {
            if (elevation[index] > seaLevel) {
                accumulation[index] = Math.max(1, precipitation[index] / 100);
                runoff += accumulation[index];
            }
        }
        for (int step = count - 1; step >= 0; step--) {
            int cell = order[step];
            int parent = receiver[cell];
            if (parent >= 0) {
                accumulation[parent] = Math.addExact(accumulation[parent], accumulation[cell]);
            }
        }
        return new DrainageNetwork(width, height, receiver, spill, order, accumulation, runoff);
    }

    public int width() { return width; }
    public int height() { return height; }
    public int receiver(int cell) { return receiver[cell]; }
    public int spillHeight(int cell) { return spillHeight[cell]; }
    public int orderedCell(int position) { return order[position]; }
    public long accumulation(int cell) { return accumulation[cell]; }
    public long runoff() { return runoff; }

    /** Primitive stable min heap avoids millions of boxed priority-queue nodes. */
    private static final class FloodHeap {
        private final int[] cells;
        private final int[] heights;
        private int size;

        private FloodHeap(int capacity, int[] heights) {
            cells = new int[capacity];
            this.heights = heights;
        }

        private boolean before(int first, int second) {
            return heights[first] < heights[second] || heights[first] == heights[second] && first < second;
        }

        private void add(int cell) {
            int at = size++;
            while (at > 0) {
                int parent = (at - 1) / 2;
                if (!before(cell, cells[parent])) {
                    break;
                }
                cells[at] = cells[parent];
                at = parent;
            }
            cells[at] = cell;
        }

        private boolean empty() { return size == 0; }

        private int remove() {
            int result = cells[0];
            int replacement = cells[--size];
            if (size > 0) {
                int at = 0;
                while (at * 2 + 1 < size) {
                    int child = at * 2 + 1;
                    if (child + 1 < size && before(cells[child + 1], cells[child])) {
                        child++;
                    }
                    if (!before(cells[child], replacement)) {
                        break;
                    }
                    cells[at] = cells[child];
                    at = child;
                }
                cells[at] = replacement;
            }
            return result;
        }
    }
}
