package dev.neptune.world.cubic;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.neptune.cubic.CubeItemTransferJournal;
import dev.neptune.mixin.CubeMiningDamageAccess;
import net.minecraft.block.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.*;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import java.io.IOException;

/** Captures native durability randomness once, without inventory/stat/break callbacks before a decision. */
final class CubeMiningPlan {
    final BlockPos position;
    final BlockState block;
    final ItemStack toolAfter;
    final int damage;
    CubeMiningPlan(ServerPlayerEntity player, BlockPos position, BlockState block) throws IOException {
        this.position = position.toImmutable(); this.block = block;
        var tool = player.getMainHandStack();
        if (!tool.isEmpty() && tool.getItem().getClass() != Item.class && tool.getItem().getClass() != BlockItem.class) {
            throw new IOException("Special mining item callbacks are not integrated yet");
        }
        var component = tool.get(DataComponentTypes.TOOL);
        damage = component == null || block.getHardness(player.getEntityWorld(), position) == 0 ? 0
            : ((CubeMiningDamageAccess) (Object) tool).neptune$miningDamage(component.damagePerBlock(), player.getEntityWorld(), player);
        toolAfter = result(tool, damage);
    }
    CubeMiningPlan(net.minecraft.server.MinecraftServer server, CubeItemTransferJournal.Mining saved, ItemStack before, int itemBytes) throws IOException {
        position = new BlockPos(saved.x(), saved.y(), saved.z()); damage = saved.damage();
        try { block = BlockState.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(saved.block())).getOrThrow(); }
        catch (RuntimeException failure) { throw new IOException("Invalid mining block state", failure); }
        if (block.isAir() || block.getBlock().getClass() != Block.class || block.hasBlockEntity() || !block.getFluidState().isEmpty()) { throw new IOException("Unsupported mining block in journal"); }
        toolAfter = CubeNativeItemCodec.decodeOptional(server, saved.toolAfter(), itemBytes);
        if (!ItemStack.areEqual(result(before, damage), toolAfter)) { throw new IOException("Mining tool outcome differs from its saved damage decision"); }
    }
    private static ItemStack result(ItemStack before, int damage) throws IOException {
        var after = before.copy();
        if (damage < 0 || damage > 0 && !after.isDamageable()) { throw new IOException("Invalid native mining wear"); }
        if (damage > 0) {
            long next = (long) after.getDamage() + damage;
            after.setDamage((int) Math.min(next, after.getMaxDamage()));
            if (next >= after.getMaxDamage()) { after.decrement(1); }
        }
        return after;
    }
    CubeItemTransferJournal.Mining encode(net.minecraft.server.MinecraftServer server, int itemBytes) throws IOException {
        return new CubeItemTransferJournal.Mining(position.getX(), position.getY(), position.getZ(),
            BlockState.CODEC.encodeStart(JsonOps.INSTANCE, block).getOrThrow().toString(), CubeNativeItemCodec.encodeOptional(server, toolAfter, itemBytes), damage);
    }
}
