package com.oritong.configbrush.compat.modded.util;

import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.IConsumableProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared helper for 3-channel color frequency blocks (Ender Storage, DimStorage).
 *
 * <p>Anti-dupe rules:
 * <ul>
 *   <li>Only channels where {@code current != desired} cost 1 matching {@code minecraft:<color>_dye}.</li>
 *   <li>Every required dye uses {@code allowPartial = false} and is verified in full before
 *       consuming any dye, preventing partial frequency writes.</li>
 *   <li>Dyes are consumed into wool/channel coloring and are never refunded on undo.</li>
 * </ul>
 */
public final class ColorFrequencyHelper {
    private ColorFrequencyHelper() {
    }

    public static ResourceLocation dyeItemId(DyeColor color) {
        return ResourceLocation.withDefaultNamespace(color.getName() + "_dye");
    }

    public static String slotKey(String prefix, DyeColor color) {
        return prefix + ":" + color.getName();
    }

    /**
     * Computes aggregated dye counts required to change a 3-slot frequency from {@code current}
     * to {@code desired}. Slots that already match cost 0 dyes.
     */
    public static Map<DyeColor, Integer> computeDyeCost(DyeColor[] current, DyeColor[] desired) {
        Map<DyeColor, Integer> cost = new LinkedHashMap<>();
        int len = Math.min(current.length, desired.length);
        for (int i = 0; i < len; i++) {
            DyeColor cur = current[i];
            DyeColor want = desired[i];
            if (want != null && want != cur) {
                cost.merge(want, 1, Integer::sum);
            }
        }
        return cost;
    }

    public static List<ConsumableRequirement> buildRequirements(String slotPrefix, DyeColor[] desired) {
        Map<DyeColor, Integer> counts = new LinkedHashMap<>();
        for (DyeColor color : desired) {
            if (color != null) {
                counts.merge(color, 1, Integer::sum);
            }
        }
        List<ConsumableRequirement> reqs = new ArrayList<>();
        for (Map.Entry<DyeColor, Integer> entry : counts.entrySet()) {
            reqs.add(new ConsumableRequirement(
                slotKey(slotPrefix, entry.getKey()),
                dyeItemId(entry.getKey()),
                false,
                entry.getValue(),
                null,
                false
            ));
        }
        return reqs;
    }

    public static List<ConfigDiff.MissingConsumable> findMissingDyes(
        String slotPrefix,
        DyeColor[] current,
        DyeColor[] desired,
        IConsumableProvider provider
    ) {
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        if (provider.isCreative()) {
            return missing;
        }
        Map<DyeColor, Integer> cost = computeDyeCost(current, desired);
        for (Map.Entry<DyeColor, Integer> entry : cost.entrySet()) {
            int needed = entry.getValue();
            ConsumableRequirement req = new ConsumableRequirement(
                slotKey(slotPrefix, entry.getKey()),
                dyeItemId(entry.getKey()),
                false,
                needed,
                null,
                false
            );
            int available = provider.countAvailable(req);
            if (available < needed) {
                missing.add(new ConfigDiff.MissingConsumable(req, available, needed));
            }
        }
        return missing;
    }

    /**
     * Atomically verifies and consumes every dye required to transition from {@code current}
     * to {@code desired}. Returns {@code false} (and populates {@code missingOut}) without
     * consuming any dyes if even one color is short.
     */
    public static boolean consumeDyesAllOrNothing(
        String slotPrefix,
        DyeColor[] current,
        DyeColor[] desired,
        IConsumableProvider provider,
        List<ConfigDiff.MissingConsumable> missingOut
    ) {
        List<ConfigDiff.MissingConsumable> missing = findMissingDyes(slotPrefix, current, desired, provider);
        if (!missing.isEmpty()) {
            missingOut.addAll(missing);
            return false;
        }
        if (provider.isCreative() || provider.isDryRun()) {
            return true;
        }
        Map<DyeColor, Integer> cost = computeDyeCost(current, desired);
        List<ItemStack> consumed = new ArrayList<>();
        for (Map.Entry<DyeColor, Integer> entry : cost.entrySet()) {
            int needed = entry.getValue();
            ConsumableRequirement req = new ConsumableRequirement(
                slotKey(slotPrefix, entry.getKey()),
                dyeItemId(entry.getKey()),
                false,
                needed,
                null,
                false
            );
            ItemStack taken = provider.consume(req, needed);
            if (taken == null || taken.getCount() < needed) {
                if (taken != null && !taken.isEmpty()) {
                    provider.returnItem(taken);
                }
                for (ItemStack prev : consumed) {
                    provider.returnItem(prev);
                }
                int got = taken == null ? 0 : taken.getCount();
                missingOut.add(new ConfigDiff.MissingConsumable(req, got, needed));
                return false;
            }
            consumed.add(taken);
        }
        // Dyes are intentionally NOT recorded as extractable ConsumedDeltas so undo cannot dupe dyes.
        return true;
    }

    public static @Nullable DyeColor parseColor(@Nullable String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        return DyeColor.byName(name.toLowerCase(), null);
    }

    public static String formatTriplet(DyeColor[] colors) {
        if (colors == null || colors.length < 3) {
            return "unknown";
        }
        return colors[0].getName() + "/" + colors[1].getName() + "/" + colors[2].getName();
    }
}
