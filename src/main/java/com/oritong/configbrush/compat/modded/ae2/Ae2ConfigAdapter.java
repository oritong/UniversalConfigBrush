package com.oritong.configbrush.compat.modded.ae2;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import com.oritong.configbrush.compat.modded.util.UpgradeSyncHelper;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Native soft-compat adapter for Applied Energistics 2 (1.21.1, verified against Applied-Energistics-2-1.21.1 source).
 *
 * <p>Supports BOTH full-block machines (Pattern Provider, Interface, etc.) AND cable bus parts
 * (Import/Export/Storage Bus, Part Interface, Part Pattern Provider resolved via {@code IPartHost#getPart(clickedFace)}):
 * <ul>
 *   <li>Virtual settings via {@code IConfigurableObject#getConfigManager().exportSettings()/importSettings()}</li>
 *   <li>Virtual ghost filter configs via {@code IConfigInvHost#getConfig()} ({@code GenericStackInv}/{@code ConfigInventory})</li>
 *   <li>Priority via {@code IPriorityHost#getPriority()/setPriority()}</li>
 *   <li>Physical upgrade cards via {@code IUpgradeableObject#getUpgrades()} ({@code IUpgradeInventory}) with real
 *       consumption and strict anti-dupe physical extraction on undo.</li>
 * </ul>
 */
public final class Ae2ConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "ae2");
    private static final String UPGRADE_PREFIX = "ae2_card";

    private static final String CLS_CONFIGURABLE = "appeng.api.util.IConfigurableObject";
    private static final String CLS_UPGRADEABLE = "appeng.api.upgrades.IUpgradeableObject";
    private static final String CLS_PART_HOST = "appeng.api.parts.IPartHost";
    private static final String CLS_CONFIG_INV_HOST = "appeng.helpers.IConfigInvHost";
    private static final String CLS_PRIORITY_HOST = "appeng.helpers.IPriorityHost";

    private static final String KEY_SETTINGS = "settings";
    private static final String KEY_PRIORITY = "priority";
    private static final String KEY_CONFIG_INV = "config_inv";
    private static final String KEY_UPGRADES = "upgrades";

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return PRIORITY_NATIVE_MOD;
    }

    @Override
    public boolean supports(BrushContext ctx) {
        Object target = resolveTarget(ctx);
        if (target == null) {
            return false;
        }
        return ReflectiveBridge.isInstance(target, CLS_CONFIGURABLE)
            || ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)
            || ReflectiveBridge.isInstance(target, CLS_CONFIG_INV_HOST);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        Object target = resolveTarget(ctx);
        if (target == null) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        // 1. IConfigManager settings (blocking mode, redstone mode, fuzzy mode, scheduling mode, etc.)
        Map<String, String> settings = readSettings(target);
        if (!settings.isEmpty()) {
            CompoundTag settingsTag = new CompoundTag();
            settings.forEach(settingsTag::putString);
            payload.put(KEY_SETTINGS, settingsTag);
            summary.put("settings", String.valueOf(settings.size()));
        }

        // 2. Priority
        if (ReflectiveBridge.isInstance(target, CLS_PRIORITY_HOST)) {
            int priority = ReflectiveBridge.asInt(ReflectiveBridge.invoke(target, "getPriority").orElse(0), 0);
            payload.putInt(KEY_PRIORITY, priority);
            summary.put("priority", String.valueOf(priority));
        }

        // 3. ConfigInventory / GenericStackInv ghost filter keys (pure virtual!)
        CompoundTag configInvTag = writeConfigInv(target, ctx.level().registryAccess());
        if (configInvTag != null && !configInvTag.isEmpty()) {
            payload.put(KEY_CONFIG_INV, configInvTag);
            summary.put("filters", "configured");
        }

        // 4. Physical upgrade cards
        Map<ResourceLocation, Integer> upgrades = readUpgrades(target);
        List<ConsumableRequirement> consumables = List.of();
        if (!upgrades.isEmpty()) {
            payload.put(KEY_UPGRADES, UpgradeSyncHelper.saveCounts(upgrades));
            consumables = UpgradeSyncHelper.buildRequirements(UPGRADE_PREFIX, upgrades);
            int total = upgrades.values().stream().mapToInt(Integer::intValue).sum();
            summary.put("cards", String.valueOf(total));
        }

        if (payload.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            consumables,
            summary
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        Object target = resolveTarget(ctx);
        if (target == null) {
            return ConfigDiff.incompatible("Not a configurable AE2 block or cable part");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        if (payload.contains(KEY_SETTINGS) && ReflectiveBridge.isInstance(target, CLS_CONFIGURABLE)) {
            Map<String, String> current = readSettings(target);
            CompoundTag desiredTag = payload.getCompound(KEY_SETTINGS);
            for (String key : new TreeSet<>(desiredTag.getAllKeys())) {
                if (!current.containsKey(key)) continue;
                String want = desiredTag.getString(key);
                String have = current.get(key);
                if (!want.equals(have)) {
                    changes.add(new ConfigDiff.DiffEntry("setting." + key, have, want));
                }
            }
        }

        if (payload.contains(KEY_PRIORITY) && ReflectiveBridge.isInstance(target, CLS_PRIORITY_HOST)) {
            int cur = ReflectiveBridge.asInt(ReflectiveBridge.invoke(target, "getPriority").orElse(0), 0);
            int want = payload.getInt(KEY_PRIORITY);
            if (cur != want) {
                changes.add(new ConfigDiff.DiffEntry("priority", String.valueOf(cur), String.valueOf(want)));
            }
        }

        if (payload.contains(KEY_CONFIG_INV) && ReflectiveBridge.isInstance(target, CLS_CONFIG_INV_HOST)) {
            CompoundTag curInv = writeConfigInv(target, ctx.level().registryAccess());
            CompoundTag wantInv = payload.getCompound(KEY_CONFIG_INV);
            if (curInv != null && !curInv.equals(wantInv)) {
                changes.add(new ConfigDiff.DiffEntry("config_filter", "current", "blueprint"));
            }
        }

        if (payload.contains(KEY_UPGRADES) && ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)) {
            Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES));
            Map<ResourceLocation, Integer> current = readUpgrades(target);
            IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
            UpgradeSyncHelper.appendDiffAndMissing(
                UPGRADE_PREFIX,
                "card",
                desired,
                current,
                options.applyConsumables(),
                preview,
                changes,
                missing
            );
        }

        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("AE2 configuration already matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing AE2 upgrade cards");
        }
        return ConfigDiff.compatible(changes, "AE2 configuration ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        Object target = resolveTarget(ctx);
        if (target == null) {
            return ApplyResult.incompatible("Not a configurable AE2 block or cable part");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        // 1. Settings
        if (payload.contains(KEY_SETTINGS) && ReflectiveBridge.isInstance(target, CLS_CONFIGURABLE)) {
            Object mgr = ReflectiveBridge.invoke(target, "getConfigManager").orElse(null);
            if (mgr != null) {
                CompoundTag tag = payload.getCompound(KEY_SETTINGS);
                Map<String, String> importMap = new LinkedHashMap<>();
                for (String key : tag.getAllKeys()) {
                    importMap.put(key, tag.getString(key));
                }
                if (!importMap.isEmpty()
                    && ReflectiveBridge.asBoolean(ReflectiveBridge.invokeAny(mgr, "importSettings", importMap).orElse(false), false)) {
                    modified = true;
                }
            }
        }

        // 2. Priority
        if (payload.contains(KEY_PRIORITY) && ReflectiveBridge.isInstance(target, CLS_PRIORITY_HOST)) {
            int cur = ReflectiveBridge.asInt(ReflectiveBridge.invoke(target, "getPriority").orElse(0), 0);
            int want = payload.getInt(KEY_PRIORITY);
            if (cur != want) {
                ReflectiveBridge.invokeAny(target, "setPriority", want);
                modified = true;
            }
        }

        // 3. ConfigInventory ghost filters (pure virtual)
        if (payload.contains(KEY_CONFIG_INV) && ReflectiveBridge.isInstance(target, CLS_CONFIG_INV_HOST)) {
            if (readConfigInv(target, payload.getCompound(KEY_CONFIG_INV), ctx.level().registryAccess())) {
                modified = true;
            }
        }

        // 4. Physical upgrade cards
        if (options.applyConsumables() && !options.dryRun() && payload.contains(KEY_UPGRADES) && ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)) {
            Object upgradeInv = ReflectiveBridge.invoke(target, "getUpgrades").orElse(null);
            if (upgradeInv != null) {
                Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES));
                Map<ResourceLocation, Integer> current = readUpgrades(target);
                boolean cardChanged = UpgradeSyncHelper.syncUpgrades(
                    UPGRADE_PREFIX,
                    desired,
                    current,
                    consumables,
                    (itemId, stack) -> insertCard(upgradeInv, stack),
                    (itemId, maxCount) -> extractCard(upgradeInv, itemId, maxCount),
                    missing
                );
                if (cardChanged) {
                    modified = true;
                }
            }
        }

        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("AE2 configuration unchanged");
        }
        saveAe2Target(ctx, target);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied AE2 config (missing cards)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied AE2 configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        Object target = resolveTarget(ctx);
        if (target == null || !ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)) {
            return List.of();
        }
        Object upgradeInv = ReflectiveBridge.invoke(target, "getUpgrades").orElse(null);
        if (upgradeInv == null) {
            return List.of();
        }
        List<ItemStack> extracted = UpgradeSyncHelper.extractForUndo(
            UPGRADE_PREFIX,
            deltas,
            (itemId, maxCount) -> extractCard(upgradeInv, itemId, maxCount)
        );
        if (!extracted.isEmpty()) {
            saveAe2Target(ctx, target);
        }
        return extracted;
    }

    /**
     * Resolves either a cable bus part (via {@code IPartHost#getPart(clickedFace)}) or the BlockEntity itself.
     */
    private static @Nullable Object resolveTarget(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return null;
        }
        if (ReflectiveBridge.isInstance(be, CLS_PART_HOST)) {
            Direction face = ctx.clickedFace();
            if (face != null) {
                Object part = ReflectiveBridge.invokeAny(be, "getPart", face).orElse(null);
                if (part != null && isConfigurableTarget(part)) {
                    return part;
                }
            }
            Object center = ReflectiveBridge.invoke(be, "getPart", new Class<?>[]{Direction.class}, new Object[]{null}).orElse(null);
            if (center != null && isConfigurableTarget(center)) {
                return center;
            }
        }
        return isConfigurableTarget(be) ? be : null;
    }

    private static boolean isConfigurableTarget(Object obj) {
        return ReflectiveBridge.isInstance(obj, CLS_CONFIGURABLE)
            || ReflectiveBridge.isInstance(obj, CLS_UPGRADEABLE)
            || ReflectiveBridge.isInstance(obj, CLS_CONFIG_INV_HOST);
    }

    private static Map<String, String> readSettings(Object target) {
        Map<String, String> out = new LinkedHashMap<>();
        if (!ReflectiveBridge.isInstance(target, CLS_CONFIGURABLE)) {
            return out;
        }
        Object mgr = ReflectiveBridge.invoke(target, "getConfigManager").orElse(null);
        if (mgr == null) {
            return out;
        }
        Object exported = ReflectiveBridge.invoke(mgr, "exportSettings").orElse(null);
        if (exported instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String k && entry.getValue() instanceof String v) {
                    out.put(k, v);
                }
            }
        }
        return out;
    }

    private static @Nullable CompoundTag writeConfigInv(Object target, HolderLookup.Provider registries) {
        if (!ReflectiveBridge.isInstance(target, CLS_CONFIG_INV_HOST)) {
            return null;
        }
        Object configInv = ReflectiveBridge.invoke(target, "getConfig").orElse(null);
        if (configInv == null) {
            return null;
        }
        CompoundTag wrapper = new CompoundTag();
        ReflectiveBridge.invoke(
            configInv,
            "writeToChildTag",
            new Class<?>[]{CompoundTag.class, String.class, HolderLookup.Provider.class},
            wrapper,
            "config",
            registries
        );
        return wrapper.contains("config", Tag.TAG_COMPOUND) || wrapper.contains("config", Tag.TAG_LIST) ? wrapper : new CompoundTag();
    }

    private static boolean readConfigInv(Object target, CompoundTag wrapper, HolderLookup.Provider registries) {
        if (!ReflectiveBridge.isInstance(target, CLS_CONFIG_INV_HOST)) {
            return false;
        }
        Object configInv = ReflectiveBridge.invoke(target, "getConfig").orElse(null);
        if (configInv == null) {
            return false;
        }
        CompoundTag before = writeConfigInv(target, registries);
        ReflectiveBridge.invoke(
            configInv,
            "readFromChildTag",
            new Class<?>[]{CompoundTag.class, String.class, HolderLookup.Provider.class},
            wrapper,
            "config",
            registries
        );
        CompoundTag after = writeConfigInv(target, registries);
        return before == null ? after != null : !before.equals(after);
    }

    private static Map<ResourceLocation, Integer> readUpgrades(Object target) {
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        if (!ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)) {
            return counts;
        }
        Object inv = ReflectiveBridge.invoke(target, "getUpgrades").orElse(null);
        if (inv == null) {
            return counts;
        }
        int size = ReflectiveBridge.asInt(ReflectiveBridge.invoke(inv, "size").orElse(0), 0);
        for (int i = 0; i < size; i++) {
            Object stackObj = ReflectiveBridge.invokeAny(inv, "getStackInSlot", i).orElse(null);
            if (stackObj instanceof ItemStack stack && !stack.isEmpty()) {
                ResourceLocation id = ReflectiveBridge.itemId(stack);
                if (id != null) {
                    counts.merge(id, stack.getCount(), Integer::sum);
                }
            }
        }
        return counts;
    }

    private static int insertCard(Object upgradeInv, ItemStack stack) {
        if (stack.isEmpty()) {
            return 0;
        }
        int original = stack.getCount();
        int remaining = original;
        int size = ReflectiveBridge.asInt(ReflectiveBridge.invoke(upgradeInv, "size").orElse(0), 0);
        for (int i = 0; i < size && remaining > 0; i++) {
            Object existingObj = ReflectiveBridge.invokeAny(upgradeInv, "getStackInSlot", i).orElse(null);
            if (!(existingObj instanceof ItemStack existing) || !existing.isEmpty()) {
                continue;
            }
            ItemStack single = stack.copyWithCount(1);
            boolean valid = ReflectiveBridge.asBoolean(
                ReflectiveBridge.invokeAny(upgradeInv, "isItemValid", i, single).orElse(false), false);
            if (!valid) {
                continue;
            }
            ReflectiveBridge.invokeAny(upgradeInv, "setItemDirect", i, single);
            remaining--;
        }
        return original - remaining;
    }

    /**
     * Removes up to {@code maxCount} matching upgrade cards from {@code IUpgradeInventory},
     * clearing each slot immediately via {@code setItemDirect(i, ItemStack.EMPTY)}.
     */
    private static ItemStack extractCard(Object upgradeInv, ResourceLocation itemId, int maxCount) {
        if (maxCount <= 0) {
            return ItemStack.EMPTY;
        }
        int size = ReflectiveBridge.asInt(ReflectiveBridge.invoke(upgradeInv, "size").orElse(0), 0);
        ItemStack accumulator = ItemStack.EMPTY;
        int needed = maxCount;
        for (int i = 0; i < size && needed > 0; i++) {
            Object stackObj = ReflectiveBridge.invokeAny(upgradeInv, "getStackInSlot", i).orElse(null);
            if (!(stackObj instanceof ItemStack stack) || stack.isEmpty()) {
                continue;
            }
            if (!itemId.equals(ReflectiveBridge.itemId(stack))) {
                continue;
            }
            int take = Math.min(needed, stack.getCount());
            ItemStack removed = stack.copyWithCount(take);
            if (take >= stack.getCount()) {
                ReflectiveBridge.invokeAny(upgradeInv, "setItemDirect", i, ItemStack.EMPTY);
            } else {
                ItemStack left = stack.copyWithCount(stack.getCount() - take);
                ReflectiveBridge.invokeAny(upgradeInv, "setItemDirect", i, left);
            }
            if (accumulator.isEmpty()) {
                accumulator = removed;
            } else {
                accumulator.grow(removed.getCount());
            }
            needed -= take;
        }
        return accumulator;
    }

    private void saveAe2Target(BrushContext ctx, Object target) {
        ReflectiveBridge.invoke(target, "saveChanges");
        if (ctx.blockEntity() != null && ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_PART_HOST)) {
            ReflectiveBridge.invoke(ctx.blockEntity(), "markForUpdate");
        }
        markDirtyAndSync(ctx);
    }
}
