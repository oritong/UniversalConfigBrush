package com.oritong.configbrush.compat.modded.util;

import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConsumableProvider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Shared anti-dupe helper for syncing physical upgrade cards/modules/addons between a
 * {@link com.oritong.configbrush.api.BrushConfigData} blueprint and a target machine.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Only the net positive delta (desired - current) is consumed from the player.</li>
 *   <li>Excess or replaced upgrades removed from a target machine are physically returned.</li>
 *   <li>Undo extracts ONLY what is still physically present inside the target machine.</li>
 * </ul>
 */
public final class UpgradeSyncHelper {
    private UpgradeSyncHelper() {
    }

    @FunctionalInterface
    public interface UpgradeInserter {
        /**
         * Inserts up to {@code stack.getCount()} items into the target machine.
         * Returns the exact number actually accepted/inserted.
         */
        int insert(ResourceLocation itemId, ItemStack stack);
    }

    @FunctionalInterface
    public interface UpgradeExtractor {
        /**
         * Physically removes up to {@code maxCount} items of {@code itemId} from the machine.
         * Returns the real removed ItemStack (or {@link ItemStack#EMPTY} if none remain).
         */
        ItemStack extract(ResourceLocation itemId, int maxCount);
    }

    public static String encodeSlotKey(String prefix, ResourceLocation itemId) {
        return prefix + ":" + itemId;
    }

    @Nullable
    public static ResourceLocation decodeItemId(String prefix, String slotKey) {
        String fullPrefix = prefix + ":";
        if (slotKey == null || !slotKey.startsWith(fullPrefix)) {
            return null;
        }
        return ResourceLocation.tryParse(slotKey.substring(fullPrefix.length()));
    }

    public static CompoundTag saveCounts(Map<ResourceLocation, Integer> counts) {
        CompoundTag tag = new CompoundTag();
        for (Map.Entry<ResourceLocation, Integer> entry : counts.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && entry.getValue() > 0) {
                tag.putInt(entry.getKey().toString(), entry.getValue());
            }
        }
        return tag;
    }

    public static Map<ResourceLocation, Integer> loadCounts(CompoundTag tag) {
        Map<ResourceLocation, Integer> out = new LinkedHashMap<>();
        if (tag == null) {
            return out;
        }
        for (String key : tag.getAllKeys()) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            int count = tag.getInt(key);
            if (id != null && count > 0) {
                out.put(id, count);
            }
        }
        return out;
    }

    public static List<ConsumableRequirement> buildRequirements(
        String slotPrefix,
        Map<ResourceLocation, Integer> counts
    ) {
        List<ConsumableRequirement> requirements = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Integer> entry : counts.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && entry.getValue() > 0) {
                requirements.add(new ConsumableRequirement(
                    encodeSlotKey(slotPrefix, entry.getKey()),
                    entry.getKey(),
                    false,
                    entry.getValue(),
                    null,
                    true
                ));
            }
        }
        return requirements;
    }

    public static void appendDiffAndMissing(
        String slotPrefix,
        String labelPrefix,
        Map<ResourceLocation, Integer> desired,
        Map<ResourceLocation, Integer> current,
        boolean applyConsumables,
        IConsumableProvider previewProvider,
        List<ConfigDiff.DiffEntry> changes,
        List<ConfigDiff.MissingConsumable> missing
    ) {
        TreeSet<String> allKeys = new TreeSet<>();
        for (ResourceLocation id : desired.keySet()) allKeys.add(id.toString());
        for (ResourceLocation id : current.keySet()) allKeys.add(id.toString());

        for (String key : allKeys) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id == null) continue;
            int want = desired.getOrDefault(id, 0);
            int have = current.getOrDefault(id, 0);
            if (want == have) continue;

            changes.add(new ConfigDiff.DiffEntry(labelPrefix + "." + id.getPath(), String.valueOf(have), String.valueOf(want)));
            if (applyConsumables && want > have) {
                int needed = want - have;
                ConsumableRequirement req = new ConsumableRequirement(
                    encodeSlotKey(slotPrefix, id),
                    id,
                    false,
                    needed,
                    null,
                    true
                );
                int available = previewProvider.countAvailable(req);
                if (available < needed) {
                    missing.add(new ConfigDiff.MissingConsumable(req, available, needed));
                }
            }
        }
    }

    /**
     * Synchronizes upgrades between {@code current} and {@code desired}.
     *
     * @return true if at least one upgrade count physically changed.
     */
    public static boolean syncUpgrades(
        String slotPrefix,
        Map<ResourceLocation, Integer> desired,
        Map<ResourceLocation, Integer> current,
        IConsumableProvider provider,
        UpgradeInserter inserter,
        UpgradeExtractor extractor,
        List<ConfigDiff.MissingConsumable> missingOut
    ) {
        boolean changed = false;
        TreeSet<String> allKeys = new TreeSet<>();
        for (ResourceLocation id : desired.keySet()) allKeys.add(id.toString());
        for (ResourceLocation id : current.keySet()) allKeys.add(id.toString());

        // Pass 1: Remove excess upgrades first (frees slots if machine has capped upgrade slots).
        for (String key : allKeys) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id == null) continue;
            int want = desired.getOrDefault(id, 0);
            int have = current.getOrDefault(id, 0);
            if (have > want) {
                int toRemove = have - want;
                ItemStack extracted = extractor.extract(id, toRemove);
                if (extracted != null && !extracted.isEmpty()) {
                    provider.returnItem(extracted);
                    provider.recordDelta(new ConsumedDelta(
                        encodeSlotKey(slotPrefix, id),
                        ItemStack.EMPTY,
                        extracted
                    ));
                    changed = true;
                }
            }
        }

        // Pass 2: Consume and insert missing upgrades.
        for (String key : allKeys) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id == null) continue;
            int want = desired.getOrDefault(id, 0);
            int have = current.getOrDefault(id, 0);
            if (want > have) {
                int needed = want - have;
                String slotKey = encodeSlotKey(slotPrefix, id);
                ConsumableRequirement req = new ConsumableRequirement(slotKey, id, false, needed, null, true);
                int availableBefore = provider.countAvailable(req);
                ItemStack taken = provider.consume(req, needed);
                int insertedCount = 0;
                if (taken != null && !taken.isEmpty()) {
                    ItemStack toInsert = taken.copy();
                    insertedCount = Math.max(0, Math.min(toInsert.getCount(), inserter.insert(id, toInsert)));
                    if (insertedCount > 0) {
                        provider.recordDelta(ConsumedDelta.inserted(slotKey, toInsert.copyWithCount(insertedCount)));
                        changed = true;
                    }
                    int remainder = taken.getCount() - insertedCount;
                    if (remainder > 0) {
                        provider.returnItem(taken.copyWithCount(remainder));
                    }
                }
                if (insertedCount < needed) {
                    int reportedAvailable = Math.min(availableBefore, insertedCount);
                    missingOut.add(new ConfigDiff.MissingConsumable(req, reportedAvailable, needed));
                }
            }
        }
        return changed;
    }

    /**
     * Extracts consumables recorded in {@code deltas} during undo using {@code extractor}.
     */
    public static List<ItemStack> extractForUndo(
        String slotPrefix,
        List<ConsumedDelta> deltas,
        UpgradeExtractor extractor
    ) {
        List<ItemStack> extracted = new ArrayList<>();
        if (deltas == null || deltas.isEmpty()) {
            return extracted;
        }
        for (ConsumedDelta delta : deltas) {
            if (!delta.hasInsertedItem()) {
                continue;
            }
            ResourceLocation id = decodeItemId(slotPrefix, delta.slotKey());
            if (id == null) {
                continue;
            }
            int count = delta.removedFromPlayer().getCount();
            if (count <= 0) {
                continue;
            }
            ItemStack removed = extractor.extract(id, count);
            if (removed != null && !removed.isEmpty()) {
                extracted.add(removed);
            }
        }
        return extracted;
    }

    /**
     * Convenience helper for single-item upgrade/module slots (e.g., MI redstone/overdrive/casing).
     * Handles replace + return old + consume new + anti-dupe delta recording.
     */
    public static boolean syncSingleSlot(
        String slotKey,
        @Nullable ResourceLocation desiredId,
        ItemStack currentStack,
        IConsumableProvider provider,
        java.util.function.Consumer<ItemStack> slotSetter,
        List<ConfigDiff.MissingConsumable> missingOut
    ) {
        ResourceLocation currentId = ReflectiveBridge.itemId(currentStack);
        if (desiredId == null && currentId == null) {
            return false;
        }
        if (desiredId != null && desiredId.equals(currentId)) {
            return false;
        }
        if (desiredId == null) {
            if (!currentStack.isEmpty()) {
                ItemStack old = currentStack.copy();
                slotSetter.accept(ItemStack.EMPTY);
                provider.returnItem(old);
                provider.recordDelta(new ConsumedDelta(slotKey, ItemStack.EMPTY, old));
                return true;
            }
            return false;
        }
        ConsumableRequirement req = new ConsumableRequirement(slotKey, desiredId, false, 1, null, true);
        int available = provider.countAvailable(req);
        ItemStack taken = provider.consume(req, 1);
        if (taken == null || taken.isEmpty()) {
            missingOut.add(new ConfigDiff.MissingConsumable(req, available, 1));
            return false;
        }
        ItemStack single = taken.copyWithCount(1);
        ItemStack old = currentStack.isEmpty() ? ItemStack.EMPTY : currentStack.copy();
        slotSetter.accept(single);
        if (!old.isEmpty()) {
            provider.returnItem(old);
        }
        provider.recordDelta(new ConsumedDelta(slotKey, single, old));
        if (taken.getCount() > 1) {
            provider.returnItem(taken.copyWithCount(taken.getCount() - 1));
        }
        return true;
    }
}
