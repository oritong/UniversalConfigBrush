package com.oritong.configbrush.compat.vanilla;

import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Vanilla 1.21 {@link CrafterBlockEntity} adapter.
 * Captures and applies only the 9-slot disabled bitmask without touching stored items.
 */
public final class CrafterConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ConfigBrushMod.id("vanilla_crafter");
    private static final String KEY_SLOT_MASK = "slot_mask";
    private static final String KEY_DISABLED_SLOTS = "disabled_slots";
    private static final int SLOT_COUNT = CrafterBlockEntity.CONTAINER_SIZE;
    private static final int ALL_SLOTS_MASK = (1 << SLOT_COUNT) - 1;

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return PRIORITY_VANILLA;
    }

    @Override
    public boolean supports(BrushContext ctx) {
        return ctx.blockEntity() instanceof CrafterBlockEntity;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        if (!(ctx.blockEntity() instanceof CrafterBlockEntity crafter)) {
            return Optional.empty();
        }
        return Optional.of(snapshot(ctx, crafter));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data) || !(ctx.blockEntity() instanceof CrafterBlockEntity crafter)) {
            return ConfigDiff.incompatible("Incompatible config for Crafter");
        }
        CompoundTag payload = data.virtualPayload();
        if (!payload.contains(KEY_SLOT_MASK) && !payload.contains(KEY_DISABLED_SLOTS)) {
            return ConfigDiff.incompatible("Missing Crafter slot mask");
        }

        int targetMask = extractMask(payload);
        int currentMask = readMask(crafter);
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        int blockedByItems = 0;

        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            boolean currentlyDisabled = isBitSet(currentMask, slot);
            boolean targetDisabled = isBitSet(targetMask, slot);
            if (currentlyDisabled == targetDisabled) {
                continue;
            }
            if (targetDisabled && !crafter.getItem(slot).isEmpty()) {
                blockedByItems++;
                continue;
            }
            changes.add(new ConfigDiff.DiffEntry(
                "slot_" + (slot + 1),
                currentlyDisabled ? "locked" : "open",
                targetDisabled ? "locked" : "open"
            ));
        }

        if (changes.isEmpty()) {
            if (blockedByItems > 0) {
                return ConfigDiff.noChange(blockedByItems + " slot(s) occupied, skipped");
            }
            return ConfigDiff.noChange("Crafter slot mask unchanged");
        }

        String summary = changes.size() + " slot(s) updated"
            + (blockedByItems > 0 ? " (" + blockedByItems + " occupied skipped)" : "");
        return ConfigDiff.compatible(changes, summary);
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data) || !(ctx.blockEntity() instanceof CrafterBlockEntity crafter)) {
            return ApplyResult.incompatible("Incompatible config for Crafter");
        }
        CompoundTag payload = data.virtualPayload();
        if (!payload.contains(KEY_SLOT_MASK) && !payload.contains(KEY_DISABLED_SLOTS)) {
            return ApplyResult.incompatible("Missing Crafter slot mask");
        }

        int targetMask = extractMask(payload);
        int currentMask = readMask(crafter);
        if (targetMask == currentMask) {
            return ApplyResult.noChange("Crafter slot mask unchanged");
        }

        BrushConfigData previous = snapshot(ctx, crafter);
        int modifiedCount = 0;
        int blockedByItems = 0;

        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            boolean currentlyDisabled = isBitSet(currentMask, slot);
            boolean targetDisabled = isBitSet(targetMask, slot);
            if (currentlyDisabled == targetDisabled) {
                continue;
            }
            if (targetDisabled && !crafter.getItem(slot).isEmpty()) {
                // Vanilla CrafterBlockEntity#setSlotState refuses to lock non-empty slots.
                blockedByItems++;
                continue;
            }
            // CrafterBlockEntity#setSlotState takes `enabled` (true = open, false = locked).
            crafter.setSlotState(slot, !targetDisabled);
            modifiedCount++;
        }

        if (modifiedCount == 0) {
            return ApplyResult.noChange(
                blockedByItems > 0
                    ? "Target slots contain items and cannot be locked"
                    : "Crafter slot mask unchanged"
            );
        }

        markDirtyAndSync(ctx);
        String msg = formatLabel(readMask(crafter))
            + (blockedByItems > 0 ? " (" + blockedByItems + " occupied skipped)" : "");
        return ApplyResult.success(previous, msg);
    }

    private BrushConfigData snapshot(BrushContext ctx, CrafterBlockEntity crafter) {
        int mask = readMask(crafter);
        int lockedCount = Integer.bitCount(mask);

        CompoundTag payload = new CompoundTag();
        payload.putInt(KEY_SLOT_MASK, mask);
        List<Integer> disabledSlots = new ArrayList<>(lockedCount);
        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            if (isBitSet(mask, slot)) {
                disabledSlots.add(slot);
            }
        }
        payload.putIntArray(KEY_DISABLED_SLOTS, disabledSlots);

        Map<String, String> summary = new LinkedHashMap<>();
        summary.put(KEY_SLOT_MASK, String.format("0x%03X", mask));
        summary.put("locked_count", String.valueOf(lockedCount));

        return new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            formatLabel(mask),
            payload,
            List.of(),
            summary
        );
    }

    private static int readMask(CrafterBlockEntity crafter) {
        int mask = 0;
        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            if (crafter.isSlotDisabled(slot)) {
                mask |= (1 << slot);
            }
        }
        return mask;
    }

    private static int extractMask(CompoundTag payload) {
        if (payload.contains(KEY_SLOT_MASK)) {
            return payload.getInt(KEY_SLOT_MASK) & ALL_SLOTS_MASK;
        }
        int mask = 0;
        for (int slot : payload.getIntArray(KEY_DISABLED_SLOTS)) {
            if (slot >= 0 && slot < SLOT_COUNT) {
                mask |= (1 << slot);
            }
        }
        return mask;
    }

    private static boolean isBitSet(int mask, int slot) {
        return (mask & (1 << slot)) != 0;
    }

    private static String formatLabel(int mask) {
        int locked = Integer.bitCount(mask);
        return locked == 0 ? "Crafter · Open" : "Crafter · " + locked + " locked";
    }
}
