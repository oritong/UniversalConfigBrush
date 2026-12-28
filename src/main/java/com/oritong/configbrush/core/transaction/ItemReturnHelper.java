package com.oritong.configbrush.core.transaction;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Safely returns items to a player, dropping overflow stacks at the player's feet so
 * a full inventory never deletes refunded or replaced items.
 */
public final class ItemReturnHelper {
    private ItemReturnHelper() {
    }

    public static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty()) {
            return;
        }
        ItemStack copy = stack.copy();
        player.getInventory().add(copy);
        if (!copy.isEmpty()) {
            ItemEntity dropped = player.drop(copy, false);
            if (dropped != null) {
                dropped.setNoPickUpDelay();
                dropped.setTarget(player.getUUID());
            }
        }
    }
}
