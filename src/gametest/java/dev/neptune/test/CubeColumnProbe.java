package dev.neptune.test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Native column activity across the integrated server and client during the physics smoke test. */
public final class CubeColumnProbe {
    private static final AtomicLong REQUESTS = new AtomicLong();
    private static final AtomicLong CREATE_REQUESTS = new AtomicLong();
    private static final AtomicLong CHUNK_CONTAINERS = new AtomicLong();
    private static final AtomicInteger MAXIMUM_VERTICAL_SECTIONS = new AtomicInteger();
    private static final AtomicLong LOADERS = new AtomicLong();

    private CubeColumnProbe() { }

    public static void reset() {
        REQUESTS.set(0);
        CREATE_REQUESTS.set(0);
        CHUNK_CONTAINERS.set(0);
        MAXIMUM_VERTICAL_SECTIONS.set(0);
        LOADERS.set(0);
    }

    public static Snapshot snapshot() {
        return new Snapshot(REQUESTS.get(), CREATE_REQUESTS.get(), CHUNK_CONTAINERS.get(),
            MAXIMUM_VERTICAL_SECTIONS.get(), LOADERS.get());
    }

    public static void request(boolean create) {
        if (Boolean.getBoolean("neptune.test.cubePhysicsSmoke") || Boolean.getBoolean("neptune.test.cubeBlockEntityOwnerSmoke")) {
            REQUESTS.incrementAndGet();
            if (create) {
                CREATE_REQUESTS.incrementAndGet();
            }
        }
    }

    public static void chunkContainer(int verticalSections) {
        if (Boolean.getBoolean("neptune.test.cubePhysicsSmoke") || Boolean.getBoolean("neptune.test.cubeBlockEntityOwnerSmoke")) {
            CHUNK_CONTAINERS.incrementAndGet();
            MAXIMUM_VERTICAL_SECTIONS.accumulateAndGet(verticalSections, Math::max);
        }
    }

    public static void loader() {
        if (Boolean.getBoolean("neptune.test.cubePhysicsSmoke") || Boolean.getBoolean("neptune.test.cubeBlockEntityOwnerSmoke")) {
            LOADERS.incrementAndGet();
        }
    }

    /** Individual counters are atomic; capture after activity settles for a consistent comparison. */
    public record Snapshot(long requests, long createRequests, long chunkContainers,
                           int maximumVerticalSections, long loaders) { }
}
