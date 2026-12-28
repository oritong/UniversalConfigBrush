package com.oritong.configbrush.api;

import net.minecraft.world.item.ItemStack;

import java.util.Objects;

/**
 * Records the real physical item movement performed during a single consumable slot mutation.
 */
public record ConsumedDelta(
    String slotKey,
    ItemStack removedFromPlayer,
    ItemStack replacedFromMachine
) {
    public ConsumedDelta {
        if (slotKey == null || slotKey.isBlank()) {
            throw new IllegalArgumentException("slotKey must not be blank");
        }
        removedFromPlayer = removedFromPlayer == null ? ItemStack.EMPTY : removedFromPlayer.copy();
        replacedFromMachine = replacedFromMachine == null ? ItemStack.EMPTY : replacedFromMachine.copy();
    }

    @Override
    public ItemStack removedFromPlayer() {
        return removedFromPlayer.copy();
    }

    @Override
    public ItemStack replacedFromMachine() {
        return replacedFromMachine.copy();
    }

    public boolean hasInsertedItem() {
        return !removedFromPlayer.isEmpty();
    }

    public boolean hasReplacedItem() {
        return !replacedFromMachine.isEmpty();
    }

    public static ConsumedDelta inserted(String slotKey, ItemStack inserted) {
        Objects.requireNonNull(inserted, "inserted must not be null");
        return new ConsumedDelta(slotKey, inserted, ItemStack.EMPTY);
    }
}
