package dev.neptune.world.cubic;

/** Runtime save ownership survives manager shutdown; native column saving must never duplicate these items. */
public interface CubeItemOwnership {
    boolean neptune$cubeItem();
    void neptune$cubeItem(boolean owned);
}
