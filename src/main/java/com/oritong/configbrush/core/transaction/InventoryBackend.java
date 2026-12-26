package com.oritong.configbrush.core.transaction;

import com.oritong.configbrush.api.ConsumableRequirement;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Inventory abstraction enabling {@link ConsumableTransaction} to run identically on
 * live {@link ServerPlayer} inventories and in-memory unit-test inventories.
 */
public interface InventoryBackend {
    int countMatching(ConsumableRequirement requirement);

    ItemStack extractMatching(ConsumableRequirement requirement, int maxCount);

    void insertOrDrop(ItemStack stack);

    /**
     * Live server-side player inventory backend using {@link ItemReturnHelper#giveOrDrop}.
     */
    final class PlayerInventoryBackend implements InventoryBackend {
        private final ServerPlayer player;

        public PlayerInventoryBackend(ServerPlayer player) {
            this.player = Objects.requireNonNull(player, "player must not be null");
        }

        @Override
        public int countMatching(ConsumableRequirement requirement) {
            Inventory inv = player.getInventory();
            int total = 0;
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack stack = inv.getItem(i);
                if (requirement.matches(stack)) {
                    total += stack.getCount();
                }
            }
            return total;
        }

        @Override
        public ItemStack extractMatching(ConsumableRequirement requirement, int maxCount) {
            if (maxCount <= 0) {
                return ItemStack.EMPTY;
            }
            Inventory inv = player.getInventory();
            ItemStack collected = ItemStack.EMPTY;
            int remaining = maxCount;

            for (int i = 0; i < inv.getContainerSize() && remaining > 0; i++) {
                ItemStack slot = inv.getItem(i);
                if (!requirement.matches(slot)) {
                    continue;
                }
                if (!collected.isEmpty() && !ItemStack.isSameItemSameComponents(collected, slot)) {
                    continue;
                }
                int take = Math.min(remaining, slot.getCount());
                ItemStack extracted = slot.split(take);
                if (collected.isEmpty()) {
                    collected = extracted.copy();
                } else {
                    collected.grow(extracted.getCount());
                }
                remaining -= take;
                if (slot.isEmpty()) {
                    inv.setItem(i, ItemStack.EMPTY);
                }
            }
            if (!collected.isEmpty()) {
                inv.setChanged();
            }
            return collected;
        }

        @Override
        public void insertOrDrop(ItemStack stack) {
            ItemReturnHelper.giveOrDrop(player, stack);
        }
    }

    /**
     * Deterministic in-memory inventory backend for unit tests (supports fixed slot counts
     * and records overflow drops at feet).
     */
    final class SimpleInventoryBackend implements InventoryBackend {
        private final List<ItemStack> slots;
        private final List<ItemStack> droppedAtFeet = new ArrayList<>();

        public SimpleInventoryBackend(int slotCount) {
            if (slotCount < 0) {
                throw new IllegalArgumentException("slotCount must be non-negative: " + slotCount);
            }
            this.slots = new ArrayList<>(slotCount);
            for (int i = 0; i < slotCount; i++) {
                this.slots.add(ItemStack.EMPTY);
            }
        }

        public void setSlot(int index, ItemStack stack) {
            slots.set(index, stack == null ? ItemStack.EMPTY : stack.copy());
        }

        public ItemStack getSlot(int index) {
            return slots.get(index).copy();
        }

        public List<ItemStack> slots() {
            List<ItemStack> copy = new ArrayList<>(slots.size());
            for (ItemStack slot : slots) {
                copy.add(slot.copy());
            }
            return copy;
        }

        public List<ItemStack> droppedAtFeet() {
            List<ItemStack> copy = new ArrayList<>(droppedAtFeet.size());
            for (ItemStack drop : droppedAtFeet) {
                copy.add(drop.copy());
            }
            return copy;
        }

        public int totalMatching(ConsumableRequirement requirement) {
            return countMatching(requirement);
        }

        public int totalCount() {
            int total = 0;
            for (ItemStack slot : slots) {
                if (!slot.isEmpty()) {
                    total += slot.getCount();
                }
            }
            return total;
        }

        public int totalDroppedCount() {
            int total = 0;
            for (ItemStack drop : droppedAtFeet) {
                if (!drop.isEmpty()) {
                    total += drop.getCount();
                }
            }
            return total;
        }

        @Override
        public int countMatching(ConsumableRequirement requirement) {
            int total = 0;
            for (ItemStack slot : slots) {
                if (requirement.matches(slot)) {
                    total += slot.getCount();
                }
            }
            return total;
        }

        @Override
        public ItemStack extractMatching(ConsumableRequirement requirement, int maxCount) {
            if (maxCount <= 0) {
                return ItemStack.EMPTY;
            }
            ItemStack collected = ItemStack.EMPTY;
            int remaining = maxCount;
            for (int i = 0; i < slots.size() && remaining > 0; i++) {
                ItemStack slot = slots.get(i);
                if (!requirement.matches(slot)) {
                    continue;
                }
                if (!collected.isEmpty() && !ItemStack.isSameItemSameComponents(collected, slot)) {
                    continue;
                }
                int take = Math.min(remaining, slot.getCount());
                ItemStack taken = slot.split(take);
                if (collected.isEmpty()) {
                    collected = taken.copy();
                } else {
                    collected.grow(taken.getCount());
                }
                remaining -= take;
                if (slot.isEmpty()) {
                    slots.set(i, ItemStack.EMPTY);
                }
            }
            return collected;
        }

        @Override
        public void insertOrDrop(ItemStack stack) {
            if (stack == null || stack.isEmpty()) {
                return;
            }
            ItemStack remaining = stack.copy();
            for (int i = 0; i < slots.size() && !remaining.isEmpty(); i++) {
                ItemStack slot = slots.get(i);
                if (!slot.isEmpty()
                    && ItemStack.isSameItemSameComponents(slot, remaining)
                    && slot.getCount() < slot.getMaxStackSize()) {
                    int move = Math.min(remaining.getCount(), slot.getMaxStackSize() - slot.getCount());
                    slot.grow(move);
                    remaining.shrink(move);
                }
            }
            for (int i = 0; i < slots.size() && !remaining.isEmpty(); i++) {
                if (slots.get(i).isEmpty()) {
                    int move = Math.min(remaining.getCount(), remaining.getMaxStackSize());
                    slots.set(i, remaining.split(move));
                }
            }
            if (!remaining.isEmpty()) {
                droppedAtFeet.add(remaining.copy());
            }
        }
    }
}
