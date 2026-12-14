package dev.neptune.world.cubic;

/** Task-local selection survives map cleanup, so a canceled independent spawn never falls back to terrain tickets. */
public interface CubeSavedSpawnTask {
    boolean neptune$independentSpawn();
    void neptune$selectIndependentSpawn();
}
