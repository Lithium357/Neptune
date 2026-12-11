package dev.neptune.storage;

public final class MemoryBudget {
    private final long limit;
    private long reserved;
    private long peak;

    public MemoryBudget(long limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("Memory budget must be positive");
        }
        this.limit = limit;
    }

    public synchronized Lease reserve(long bytes) throws InterruptedException {
        if (bytes < 1 || bytes > limit) {
            throw new IllegalArgumentException("Allocation exceeds working-memory budget");
        }
        while (reserved > limit - bytes) {
            wait();
        }
        reserved += bytes;
        peak = Math.max(peak, reserved);
        return new Lease(bytes);
    }

    public synchronized long peak() {
        return peak;
    }

    public synchronized java.util.Optional<Lease> tryReserve(long bytes) {
        if (bytes < 1 || bytes > limit) { throw new IllegalArgumentException("Allocation exceeds working-memory budget"); }
        if (reserved > limit - bytes) { return java.util.Optional.empty(); }
        reserved += bytes; peak = Math.max(peak, reserved);
        return java.util.Optional.of(new Lease(bytes));
    }

    public synchronized long reserved() { return reserved; }

    public final class Lease implements AutoCloseable {
        private final long bytes;
        private boolean released;

        private Lease(long bytes) {
            this.bytes = bytes;
        }

        @Override
        public void close() {
            synchronized (MemoryBudget.this) {
                if (!released) {
                    reserved -= bytes;
                    released = true;
                    MemoryBudget.this.notifyAll();
                }
            }
        }
    }
}
