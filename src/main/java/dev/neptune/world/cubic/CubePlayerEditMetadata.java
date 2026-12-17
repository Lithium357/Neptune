package dev.neptune.world.cubic;

import java.util.UUID;

/** Saved atomically with the native inventory, never inferred from a client receipt. */
public interface CubePlayerEditMetadata {
    UUID neptune$lastInventoryEdit();
    boolean neptune$inventoryEditPending();
    void neptune$inventoryEdit(UUID id, boolean pending);
    void neptune$inventorySaveReceipt(UUID receipt);
    UUID neptune$inventorySaveReceipt();
}
