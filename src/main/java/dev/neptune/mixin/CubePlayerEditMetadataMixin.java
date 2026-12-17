package dev.neptune.mixin;

import dev.neptune.world.cubic.CubePlayerEditMetadata;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.storage.ReadView;
import net.minecraft.storage.WriteView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

@Mixin(PlayerEntity.class)
public abstract class CubePlayerEditMetadataMixin implements CubePlayerEditMetadata {
    @Unique private UUID neptune$inventoryEdit;
    @Unique private boolean neptune$pendingInventoryEdit;
    @Unique private UUID neptune$inventorySaveReceipt;
    @Override public void neptune$inventorySaveReceipt(UUID receipt) { neptune$inventorySaveReceipt = receipt; }
    @Override public UUID neptune$inventorySaveReceipt() { return neptune$inventorySaveReceipt; }
    @Override public UUID neptune$lastInventoryEdit() { return neptune$inventoryEdit; }
    @Override public boolean neptune$inventoryEditPending() { return neptune$pendingInventoryEdit; }
    @Override public void neptune$inventoryEdit(UUID id, boolean pending) {
        if (id == null && pending) { throw new IllegalArgumentException("Pending inventory edit needs an identity"); }
        neptune$inventoryEdit = id; neptune$pendingInventoryEdit = pending;
    }
    @Inject(method = "writeCustomData", at = @At("TAIL"))
    private void neptune$writeInventoryReceipt(WriteView view, CallbackInfo callback) {
        if (neptune$inventoryEdit != null) {
            view.putString("neptune_edit_id_v1", neptune$inventoryEdit.toString());
            view.putBoolean("neptune_edit_pending_v1", neptune$pendingInventoryEdit);
        }
        if (neptune$inventorySaveReceipt != null) { view.putString("neptune_inventory_save_v1", neptune$inventorySaveReceipt.toString()); }
    }
    @Inject(method = "readCustomData", at = @At("TAIL"))
    private void neptune$readInventoryReceipt(ReadView view, CallbackInfo callback) {
        String id = view.getString("neptune_edit_id_v1", "");
        neptune$inventoryEdit(id.isEmpty() ? null : UUID.fromString(id), view.getBoolean("neptune_edit_pending_v1", false));
        String receipt = view.getString("neptune_inventory_save_v1", "");
        neptune$inventorySaveReceipt = receipt.isEmpty() ? null : UUID.fromString(receipt);
    }
}
