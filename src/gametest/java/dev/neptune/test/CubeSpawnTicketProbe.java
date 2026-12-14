package dev.neptune.test;

import java.util.concurrent.atomic.AtomicLong;

public final class CubeSpawnTicketProbe {
    private static final AtomicLong initial = new AtomicLong(), refresh = new AtomicLong();
    private CubeSpawnTicketProbe() { }
    public static void reset() { initial.set(0); refresh.set(0); }
    public static void initial() { initial.incrementAndGet(); }
    public static void refresh() { refresh.incrementAndGet(); }
    public static long initialCount() { return initial.get(); }
    public static long refreshCount() { return refresh.get(); }
}
