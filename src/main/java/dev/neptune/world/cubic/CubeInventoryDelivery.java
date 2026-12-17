package dev.neptune.world.cubic;

import net.minecraft.entity.EntityEquipment;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;

/** Native insertion rules on an isolated inventory; no temporary mutation of the actual player. */
final class CubeInventoryDelivery {
    private CubeInventoryDelivery() { }
    static int fits(ServerPlayerEntity player, ItemStack stack) {
        var actual = player.getInventory(); var preview = new PlayerInventory(player, new EntityEquipment());
        for (int slot = 0; slot < actual.size(); slot++) { preview.setStack(slot, actual.getStack(slot).copy()); }
        preview.setSelectedSlot(actual.getSelectedSlot());
        var remaining = stack.copy(); preview.insertStack(remaining);
        return stack.getCount() - remaining.getCount();
    }
    static boolean give(ServerPlayerEntity player, ItemStack stack) {
        if (fits(player, stack) != stack.getCount()) { return false; }
        var remaining = stack.copy(); player.getInventory().insertStack(remaining);
        if (!remaining.isEmpty()) { throw new IllegalStateException("Native preview/insertion disagree; transfer must remain owned"); }
        player.getInventory().markDirty(); return true;
    }
}
