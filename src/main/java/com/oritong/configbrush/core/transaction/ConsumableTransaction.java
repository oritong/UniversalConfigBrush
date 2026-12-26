package com.oritong.configbrush.core.transaction;

import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConsumableProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Anti-dupe consumable transaction bound to a single block application.
 * <ul>
 *   <li>Survival mode extracts real {@link ItemStack}s from the {@link InventoryBackend}.</li>
 *   <li>Creative mode synthesizes stacks via {@link ConsumableRequirement#createCreativeStack}
 *       without touching the inventory and marks the transaction creative so undo never refunds them.</li>
 *   <li>If the adapter fails or throws, {@link #rollback()} safely returns extracted items.</li>
 * </ul>
 */
public final class ConsumableTransaction implements IConsumableProvider {
    private final InventoryBackend backend;
    private final boolean creativeMode;
    private final boolean dryRun;
    private final List<ItemStack> extractedForRollback = new ArrayList<>();
    private final List<ConsumedDelta> deltas = new ArrayList<>();
    private boolean committed = false;
    private boolean rolledBack = false;

    public ConsumableTransaction(InventoryBackend backend, boolean creativeMode, boolean dryRun) {
        this.backend = Objects.requireNonNull(backend, "backend must not be null");
        this.creativeMode = creativeMode;
        this.dryRun = dryRun;
    }

    public static ConsumableTransaction forPlayer(ServerPlayer player, boolean creativeMode, boolean dryRun) {
        return new ConsumableTransaction(new InventoryBackend.PlayerInventoryBackend(player), creativeMode, dryRun);
    }

    @Override
    public int countAvailable(ConsumableRequirement requirement) {
        if (requirement == null) {
            return 0;
        }
        if (creativeMode) {
            return Integer.MAX_VALUE;
        }
        return backend.countMatching(requirement);
    }

    @Override
    public ItemStack consume(ConsumableRequirement requirement, int desiredCount) {
        if (dryRun || requirement == null || desiredCount <= 0) {
            return ItemStack.EMPTY;
        }
        if (creativeMode) {
            return requirement.createCreativeStack(desiredCount);
        }
        ItemStack extracted = backend.extractMatching(requirement, desiredCount);
        if (!extracted.isEmpty()) {
            extractedForRollback.add(extracted.copy());
        }
        return extracted;
    }

    @Override
    public void returnItem(ItemStack stack) {
        if (dryRun || creativeMode || stack == null || stack.isEmpty()) {
            return;
        }
        deductFromRollbackPool(stack);
        backend.insertOrDrop(stack.copy());
    }

    private void deductFromRollbackPool(ItemStack returned) {
        int remaining = returned.getCount();
        for (int i = extractedForRollback.size() - 1; i >= 0 && remaining > 0; i--) {
            ItemStack tracked = extractedForRollback.get(i);
            if (!ItemStack.isSameItemSameComponents(tracked, returned)) {
                continue;
            }
            int take = Math.min(remaining, tracked.getCount());
            tracked.shrink(take);
            remaining -= take;
            if (tracked.isEmpty()) {
                extractedForRollback.remove(i);
            }
        }
    }

    @Override
    public void recordDelta(ConsumedDelta delta) {
        if (dryRun || delta == null) {
            return;
        }
        deltas.add(delta);
    }

    @Override
    public List<ConsumedDelta> recordedDeltas() {
        return List.copyOf(deltas);
    }

    @Override
    public boolean isCreative() {
        return creativeMode;
    }

    @Override
    public boolean isDryRun() {
        return dryRun;
    }

    public void commit() {
        if (rolledBack) {
            return;
        }
        committed = true;
        extractedForRollback.clear();
    }

    public void rollback() {
        if (committed || rolledBack) {
            return;
        }
        rolledBack = true;
        if (!dryRun && !creativeMode) {
            for (ItemStack extracted : extractedForRollback) {
                if (!extracted.isEmpty()) {
                    backend.insertOrDrop(extracted.copy());
                }
            }
        }
        extractedForRollback.clear();
        deltas.clear();
    }
}
