package com.oritong.configbrush.api;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Version-neutral consumable inventory bridge passed into adapters during preview and apply.
 * Guarantees adapters never fabricate items or bypass anti-dupe transaction accounting.
 */
public interface IConsumableProvider {
    int countAvailable(ConsumableRequirement requirement);

    /**
     * Removes up to {@code desiredCount} matching items from the backing inventory (or synthesizes in creative mode).
     * Returns {@link ItemStack#EMPTY} if none can be taken or if {@link #isDryRun()} is true.
     */
    ItemStack consume(ConsumableRequirement requirement, int desiredCount);

    /**
     * Safely returns an unused or replaced item back to the player (dropping at feet if inventory is full).
     */
    void returnItem(ItemStack stack);

    /**
     * Records a finalized slot mutation for anti-dupe undo tracking.
     */
    void recordDelta(ConsumedDelta delta);

    List<ConsumedDelta> recordedDeltas();

    boolean isCreative();

    boolean isDryRun();

    /**
     * Read-only provider used for client/server dry-run previews without modifying any inventory.
     */
    static IConsumableProvider readOnlyPreview(Player player, boolean creativeMode) {
        return new IConsumableProvider() {
            @Override
            public int countAvailable(ConsumableRequirement requirement) {
                if (creativeMode) {
                    return Integer.MAX_VALUE;
                }
                if (player == null) {
                    return 0;
                }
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
            public ItemStack consume(ConsumableRequirement requirement, int desiredCount) {
                return ItemStack.EMPTY;
            }

            @Override
            public void returnItem(ItemStack stack) {
                // Dry-run: no-op
            }

            @Override
            public void recordDelta(ConsumedDelta delta) {
                // Dry-run: no-op
            }

            @Override
            public List<ConsumedDelta> recordedDeltas() {
                return List.of();
            }

            @Override
            public boolean isCreative() {
                return creativeMode;
            }

            @Override
            public boolean isDryRun() {
                return true;
            }
        };
    }

    static IConsumableProvider empty() {
        return readOnlyPreview(null, false);
    }
}
