package com.oritong.configbrush.compat.modded.sophisticatedstorage;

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
import java.util.Set;

/**
 * Dedicated soft-compat adapter for Sophisticated Storage 1.21.1.
 *
 * <p>Targets {@code StorageBlockEntity} (chests, barrels, shulker boxes, limited barrels) via
 * {@code StorageWrapper}:
 * <ul>
 *   <li>Virtual: remembered slots ({@code MemorySettingsCategory}), slot locks, sort/filter rules
 *       from {@code SettingsHandler}. Never copies real stored inventory items.</li>
 *   <li>Physical consumables: upgrades (Stack, Compacting, Void, Filter, Magnet, Pickup, Hopper,
 *       etc.) via {@link UpgradeSyncHelper} with real extraction on undo.</li>
 * </ul>
 */
public final class SophisticatedStorageAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "sophisticatedstorage");
    private static final String UPGRADE_PREFIX = "ss_upgrade";

    private static final String CLS_STORAGE_BE = "net.p3pp3rf1y.sophisticatedstorage.block.StorageBlockEntity";
    private static final String CLS_MEMORY_CAT = "net.p3pp3rf1y.sophisticatedcore.settings.memory.MemorySettingsCategory";

    private static final String KEY_SETTINGS = "settings_nbt";
    private static final String KEY_MEMORY = "memory_nbt";
    private static final String KEY_UPGRADES = "upgrades";

    private static final Set<String> SAFE_SETTINGS_KEYS = Set.of(
        "memory", "item_display", "no_sort", "main", "slot_locks", "locked"
    );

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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_STORAGE_BE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        Object wrapper = ReflectiveBridge.invoke(be, "getStorageWrapper").orElse(null);
        if (wrapper == null) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        // 1. SettingsHandler (always snapshot even when empty so undo can clear memory/locks cleanly)
        Object settingsHandler = ReflectiveBridge.invoke(wrapper, "getSettingsHandler").orElse(null);
        if (settingsHandler != null) {
            CompoundTag filtered = readSafeSettings(settingsHandler);
            payload.put(KEY_SETTINGS, filtered);
            if (!filtered.isEmpty()) {
                summary.put("settings", String.valueOf(filtered.size()));
            }
            CompoundTag memTag = readMemoryTag(settingsHandler);
            if (memTag != null) {
                payload.put(KEY_MEMORY, memTag);
                if (!memTag.isEmpty()) {
                    summary.put("memory", "configured");
                }
            }
        }

        // 2. Physical upgrades via UpgradeHandler (never stored inventory!)
        Object upgradeHandler = ReflectiveBridge.invoke(wrapper, "getUpgradeHandler").orElse(null);
        List<ConsumableRequirement> consumables = List.of();
        if (upgradeHandler != null) {
            Map<ResourceLocation, Integer> upgrades = readUpgrades(upgradeHandler);
            payload.put(KEY_UPGRADES, UpgradeSyncHelper.saveCounts(upgrades));
            if (!upgrades.isEmpty()) {
                consumables = UpgradeSyncHelper.buildRequirements(UPGRADE_PREFIX, upgrades);
                int total = upgrades.values().stream().mapToInt(Integer::intValue).sum();
                summary.put("upgrades", String.valueOf(total));
            }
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
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Sophisticated Storage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a Sophisticated Storage block");
        }
        Object wrapper = ReflectiveBridge.invoke(be, "getStorageWrapper").orElse(null);
        if (wrapper == null) {
            return ConfigDiff.incompatible("Storage wrapper unavailable");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
        boolean comparedAny = false;

        Object settingsHandler = ReflectiveBridge.invoke(wrapper, "getSettingsHandler").orElse(null);
        if (settingsHandler != null) {
            if (payload.contains(KEY_SETTINGS, Tag.TAG_COMPOUND)) {
                comparedAny = true;
                CompoundTag curSettings = readSafeSettings(settingsHandler);
                CompoundTag wantSettings = payload.getCompound(KEY_SETTINGS);
                if (!curSettings.equals(wantSettings)) {
                    changes.add(new ConfigDiff.DiffEntry("storage_settings", "current", "blueprint"));
                }
            }
            if (payload.contains(KEY_MEMORY, Tag.TAG_COMPOUND)) {
                CompoundTag curMem = readMemoryTag(settingsHandler);
                if (curMem != null) {
                    comparedAny = true;
                    CompoundTag wantMem = payload.getCompound(KEY_MEMORY);
                    if (!curMem.equals(wantMem)) {
                        changes.add(new ConfigDiff.DiffEntry("memory_slots", curMem.isEmpty() ? "empty" : "configured", wantMem.isEmpty() ? "empty" : "blueprint"));
                    }
                }
            }
        }
        if (payload.contains(KEY_UPGRADES, Tag.TAG_COMPOUND)) {
            Object upgradeHandler = ReflectiveBridge.invoke(wrapper, "getUpgradeHandler").orElse(null);
            if (upgradeHandler != null) {
                comparedAny = true;
                UpgradeSyncHelper.appendDiffAndMissing(
                    UPGRADE_PREFIX, "upgrade",
                    UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES)),
                    readUpgrades(upgradeHandler),
                    options.applyConsumables(), preview, changes, missing
                );
            }
        }

        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.incompatible("Sophisticated Storage target has no matching config fields");
        }
        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("Sophisticated Storage config matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing Sophisticated Storage upgrades");
        }
        return ConfigDiff.compatible(changes, "Storage ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Sophisticated Storage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a Sophisticated Storage block");
        }
        Object wrapper = ReflectiveBridge.invoke(be, "getStorageWrapper").orElse(null);
        if (wrapper == null) {
            return ApplyResult.incompatible("Storage wrapper unavailable");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        Object settingsHandler = ReflectiveBridge.invoke(wrapper, "getSettingsHandler").orElse(null);
        if (settingsHandler != null) {
            if (payload.contains(KEY_SETTINGS, Tag.TAG_COMPOUND)) {
                Object rawObj = ReflectiveBridge.invoke(settingsHandler, "getNbt").orElse(null);
                if (rawObj instanceof CompoundTag targetTag) {
                    comparedAny = true;
                    CompoundTag want = payload.getCompound(KEY_SETTINGS);
                    boolean settingsChanged = false;
                    for (String key : SAFE_SETTINGS_KEYS) {
                        if (want.contains(key)) {
                            Tag val = want.get(key);
                            if (val != null && (!targetTag.contains(key) || !targetTag.get(key).equals(val))) {
                                targetTag.put(key, val.copy());
                                settingsChanged = true;
                            }
                        } else if (targetTag.contains(key)) {
                            targetTag.remove(key);
                            settingsChanged = true;
                        }
                    }
                    if (settingsChanged) {
                        ReflectiveBridge.invoke(settingsHandler, "reloadFrom", new Class<?>[]{CompoundTag.class}, targetTag);
                        modified = true;
                    }
                }
            }
            if (payload.contains(KEY_MEMORY, Tag.TAG_COMPOUND)) {
                Object memCat = getMemoryCategory(settingsHandler);
                if (memCat != null) {
                    comparedAny = true;
                    CompoundTag curMem = readMemoryTag(settingsHandler);
                    CompoundTag wantMem = payload.getCompound(KEY_MEMORY);
                    if (curMem == null || !curMem.equals(wantMem)) {
                        if (wantMem.isEmpty()) {
                            // Clear memory category completely (critical for undo back to clean chest)
                            ReflectiveBridge.invoke(memCat, "unselectAllSlots");
                            ReflectiveBridge.invoke(memCat, "reset");
                            ReflectiveBridge.invokeAny(memCat, "deserialize", new CompoundTag());
                            Object rawObj = ReflectiveBridge.invoke(settingsHandler, "getNbt").orElse(null);
                            if (rawObj instanceof CompoundTag targetTag && targetTag.contains("memory")) {
                                targetTag.remove("memory");
                                ReflectiveBridge.invoke(settingsHandler, "reloadFrom", new Class<?>[]{CompoundTag.class}, targetTag);
                            }
                        } else {
                            ReflectiveBridge.invokeAny(memCat, "deserialize", wantMem.copy());
                        }
                        modified = true;
                    }
                }
            }
        }

        if (payload.contains(KEY_UPGRADES, Tag.TAG_COMPOUND)) {
            Object upgradeHandler = ReflectiveBridge.invoke(wrapper, "getUpgradeHandler").orElse(null);
            if (upgradeHandler != null) {
                comparedAny = true;
                if (options.applyConsumables() && !options.dryRun()) {
                    Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES));
                    Map<ResourceLocation, Integer> current = readUpgrades(upgradeHandler);
                    if (UpgradeSyncHelper.syncUpgrades(
                        UPGRADE_PREFIX,
                        desired,
                        current,
                        consumables,
                        (id, stack) -> insertUpgrade(upgradeHandler, stack),
                        (id, max) -> extractUpgrade(upgradeHandler, id, max),
                        missing
                    )) {
                        modified = true;
                    }
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) {
            return ApplyResult.incompatible("Sophisticated Storage target has no matching config fields");
        }
        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("Sophisticated Storage unchanged");
        }
        ReflectiveBridge.invoke(wrapper, "onContentsNbtUpdated");
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied storage config (missing upgrades)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied Sophisticated Storage config");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return List.of();
        }
        Object wrapper = ReflectiveBridge.invoke(be, "getStorageWrapper").orElse(null);
        Object upgradeHandler = wrapper != null ? ReflectiveBridge.invoke(wrapper, "getUpgradeHandler").orElse(null) : null;
        if (upgradeHandler == null) {
            return List.of();
        }
        List<ItemStack> extracted = UpgradeSyncHelper.extractForUndo(
            UPGRADE_PREFIX,
            deltas,
            (id, max) -> extractUpgrade(upgradeHandler, id, max)
        );
        if (!extracted.isEmpty()) {
            ReflectiveBridge.invoke(wrapper, "onContentsNbtUpdated");
            markDirtyAndSync(ctx);
        }
        return extracted;
    }

    private static CompoundTag readSafeSettings(Object settingsHandler) {
        CompoundTag filtered = new CompoundTag();
        Object rawSettings = ReflectiveBridge.invoke(settingsHandler, "getNbt").orElse(null);
        if (rawSettings instanceof CompoundTag settingsTag) {
            for (String key : SAFE_SETTINGS_KEYS) {
                if (settingsTag.contains(key)) {
                    Tag val = settingsTag.get(key);
                    if (val != null) filtered.put(key, val.copy());
                }
            }
        }
        return filtered;
    }

    private static @Nullable Object getMemoryCategory(Object settingsHandler) {
        Class<?> memClass = ReflectiveBridge.findClass(CLS_MEMORY_CAT).orElse(null);
        if (memClass == null) return null;
        return ReflectiveBridge.invoke(
            settingsHandler, "getTypeCategory", new Class<?>[]{Class.class}, memClass
        ).orElse(null);
    }

    private static @Nullable CompoundTag readMemoryTag(Object settingsHandler) {
        Object memCat = getMemoryCategory(settingsHandler);
        if (memCat == null) return null;
        Object memTagObj = ReflectiveBridge.invoke(memCat, "serialize").orElse(null);
        return memTagObj instanceof CompoundTag memTag ? memTag.copy() : new CompoundTag();
    }

    private static Map<ResourceLocation, Integer> readUpgrades(@Nullable Object upgradeHandler) {
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        if (upgradeHandler == null) {
            return counts;
        }
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(upgradeHandler, "getSlots").orElse(0), 0);
        for (int i = 0; i < slots; i++) {
            Object stackObj = ReflectiveBridge.invokeAny(upgradeHandler, "getStackInSlot", i).orElse(null);
            if (stackObj instanceof ItemStack stack && !stack.isEmpty()) {
                ResourceLocation id = ReflectiveBridge.itemId(stack);
                if (id != null) {
                    counts.merge(id, stack.getCount(), Integer::sum);
                }
            }
        }
        return counts;
    }

    private static int insertUpgrade(Object handler, ItemStack stack) {
        if (stack.isEmpty()) return 0;
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(handler, "getSlots").orElse(0), 0);
        int original = stack.getCount();
        ItemStack remaining = stack.copy();
        for (int i = 0; i < slots && !remaining.isEmpty(); i++) {
            Object res = ReflectiveBridge.invoke(
                handler, "insertItem", new Class<?>[]{int.class, ItemStack.class, boolean.class}, i, remaining, false
            ).orElse(null);
            if (res instanceof ItemStack left) {
                remaining = left;
            }
        }
        return original - remaining.getCount();
    }

    private static ItemStack extractUpgrade(Object handler, ResourceLocation itemId, int maxCount) {
        if (maxCount <= 0) return ItemStack.EMPTY;
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(handler, "getSlots").orElse(0), 0);
        ItemStack acc = ItemStack.EMPTY;
        int needed = maxCount;
        for (int i = 0; i < slots && needed > 0; i++) {
            Object stackObj = ReflectiveBridge.invokeAny(handler, "getStackInSlot", i).orElse(null);
            if (!(stackObj instanceof ItemStack stack) || stack.isEmpty() || !itemId.equals(ReflectiveBridge.itemId(stack))) {
                continue;
            }
            Object extObj = ReflectiveBridge.invoke(
                handler, "extractItem", new Class<?>[]{int.class, int.class, boolean.class}, i, Math.min(needed, stack.getCount()), false
            ).orElse(ItemStack.EMPTY);
            if (extObj instanceof ItemStack ext && !ext.isEmpty()) {
                if (acc.isEmpty()) {
                    acc = ext.copy();
                } else {
                    acc.grow(ext.getCount());
                }
                needed -= ext.getCount();
            }
        }
        return acc;
    }
}
