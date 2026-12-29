package com.oritong.configbrush.compat.modded.rs2;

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
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Native soft-compat adapter for Refined Storage 1 (1.20.1, {@code NetworkNodeBlockEntity#getNode()})
 * and Refined Storage 2 (1.21.1, {@code com.refinedmods.refinedstorage}).
 *
 * <p>Supports Exporter, Importer, External Storage, Interface, Destructor, Constructor, and Detector:
 * <ul>
 *   <li>Virtual (RS1 1.12.x): {@code NetworkNode#writeConfiguration(CompoundTag)} /
 *       {@code readConfiguration(CompoundTag)} + {@code markDirty()}.</li>
 *   <li>Virtual (RS2 2.0.x): short NBT keys ({@code fm}, {@code rf}, {@code rm}, {@code sm}, {@code am},
 *       {@code pr}, {@code flt}, {@code reg}, {@code mod}, {@code vis}) plus legacy long keys.
 *       Pure virtual, never copies physical inventories.</li>
 *   <li>Physical consumables (anti-dupe, real extraction on undo): upgrade cards via
 *       {@code UpgradeItemHandler} ({@link IItemHandler} on RS1 {@code NetworkNode#getUpgrades()})
 *       or {@code UpgradeContainer} ({@link Container} on RS2).</li>
 * </ul>
 */
public final class RefinedStorage2Adapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "refinedstorage");
    private static final String UPGRADE_PREFIX = "rs2_upgrade";

    private static final String PKG_RS = "com.refinedmods.refinedstorage.";
    private static final Set<String> WHITELISTED_CONFIG_KEYS = Set.of(
        // RS2 2.0.9 short NBT keys (fm=fuzzy, rf=resource filter, rm=redstone mode, sm=scheduling mode, etc.)
        "fm", "rf", "rm", "sm", "am", "pr", "flt", "reg", "mod", "vis",
        // Legacy / alternate RS2 keys
        "rs:redstone_mode",
        "rs:priority",
        "rs:filter_mode",
        "rs:fuzzy_mode",
        "rs:scheduling_mode",
        "rs:access_mode",
        "rs:visible_in_grid",
        "rs:export_resources",
        "rs:import_resources",
        "rs:filter",
        "RedstoneMode", "redstoneMode",
        "Priority", "priority",
        "FilterMode", "filterMode",
        "FuzzyMode", "fuzzyMode",
        "AccessType", "accessMode",
        "SchedulingMode", "schedulingMode",
        "Filter"
    );

    private static final Set<String> RS1_FORBIDDEN_CONFIG_KEYS = Set.of(
        "Inventory", "Upgrades", "Disks", "Items", "Fluids", "ExportItems", "ImportItems"
    );

    private static final String KEY_SETTINGS = "settings";
    private static final String KEY_RS1_NODE_CONFIG = "rs1_node_config";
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
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return false;
        }
        String name = be.getClass().getName();
        return name.startsWith(PKG_RS)
            && (name.contains("Importer")
                || name.contains("Exporter")
                || name.contains("ExternalStorage")
                || name.contains("Interface")
                || name.contains("Destructor")
                || name.contains("Constructor")
                || name.contains("Detector"));
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        // 1. RS1 (1.12.x on 1.20.1): NetworkNode#writeConfiguration(CompoundTag)
        Object rs1Node = getRs1Node(be);
        if (rs1Node != null) {
            CompoundTag nodeCfg = readRs1NodeConfig(rs1Node);
            if (!nodeCfg.isEmpty()) {
                payload.put(KEY_RS1_NODE_CONFIG, nodeCfg);
                summary.put("settings", String.valueOf(nodeCfg.size()));
            }
        }

        // 2. RS2 (2.0.x): whitelisted BE NBT keys
        if (!payload.contains(KEY_RS1_NODE_CONFIG)) {
            CompoundTag settings = new CompoundTag();
            ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
                for (String key : WHITELISTED_CONFIG_KEYS) {
                    if (full.contains(key)) {
                        Tag tag = full.get(key);
                        if (tag != null) settings.put(key, tag.copy());
                    }
                }
            });
            if (!settings.isEmpty()) {
                payload.put(KEY_SETTINGS, settings);
                summary.put("settings", String.valueOf(settings.size()));
            }
        }

        // 3. Physical upgrades (RS1 IItemHandler on node, or RS2 Container on BE)
        List<ConsumableRequirement> consumables = List.of();
        if (findUpgradeHandler(be) != null) {
            Map<ResourceLocation, Integer> upgrades = readUpgrades(be);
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
            return ConfigDiff.incompatible("Incompatible Refined Storage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a configurable Refined Storage block");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        boolean comparedAny = false;

        if (payload.contains(KEY_RS1_NODE_CONFIG, Tag.TAG_COMPOUND)) {
            Object rs1Node = getRs1Node(be);
            if (rs1Node != null) {
                CompoundTag wantCfg = payload.getCompound(KEY_RS1_NODE_CONFIG);
                CompoundTag curCfg = readRs1NodeConfig(rs1Node);
                for (String key : wantCfg.getAllKeys()) {
                    if (RS1_FORBIDDEN_CONFIG_KEYS.contains(key) || !curCfg.contains(key)) continue;
                    comparedAny = true;
                    Tag curVal = curCfg.get(key);
                    Tag wantVal = wantCfg.get(key);
                    if (curVal == null || !curVal.equals(wantVal)) {
                        changes.add(new ConfigDiff.DiffEntry(key, "current", "blueprint"));
                    }
                }
            }
        }

        if (payload.contains(KEY_SETTINGS, Tag.TAG_COMPOUND)) {
            CompoundTag wantSettings = payload.getCompound(KEY_SETTINGS);
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : wantSettings.getAllKeys()) {
                if (!WHITELISTED_CONFIG_KEYS.contains(key) || !curFull.contains(key)) continue;
                comparedAny = true;
                if (!curFull.get(key).equals(wantSettings.get(key))) {
                    changes.add(new ConfigDiff.DiffEntry(key, "current", "blueprint"));
                }
            }
        }

        if (payload.contains(KEY_UPGRADES, Tag.TAG_COMPOUND)) {
            Object upgHandler = findUpgradeHandler(be);
            if (upgHandler != null) {
                comparedAny = true;
                Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES));
                Map<ResourceLocation, Integer> current = readUpgrades(be);
                IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
                UpgradeSyncHelper.appendDiffAndMissing(
                    UPGRADE_PREFIX, "upgrade", desired, current, options.applyConsumables(), preview, changes, missing
                );
            }
        }

        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.incompatible("RS target has no matching config fields");
        }
        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("RS configuration already matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing RS upgrade cards");
        }
        return ConfigDiff.compatible(changes, "RS configuration ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Refined Storage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a configurable Refined Storage block");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        Object rs1Node = getRs1Node(be);

        if (payload.contains(KEY_RS1_NODE_CONFIG, Tag.TAG_COMPOUND) && rs1Node != null) {
            CompoundTag wantCfg = payload.getCompound(KEY_RS1_NODE_CONFIG);
            CompoundTag curCfg = readRs1NodeConfig(rs1Node);
            CompoundTag merged = curCfg.copy();
            boolean nodeChanged = false;
            for (String key : wantCfg.getAllKeys()) {
                if (RS1_FORBIDDEN_CONFIG_KEYS.contains(key) || !curCfg.contains(key)) continue;
                comparedAny = true;
                Tag wantVal = wantCfg.get(key);
                Tag curVal = curCfg.get(key);
                if (wantVal != null && (curVal == null || !curVal.equals(wantVal))) {
                    merged.put(key, wantVal.copy());
                    nodeChanged = true;
                }
            }
            if (nodeChanged) {
                writeRs1NodeConfig(rs1Node, merged);
                modified = true;
            }
        }

        if (payload.contains(KEY_SETTINGS, Tag.TAG_COMPOUND)) {
            CompoundTag patch = new CompoundTag();
            CompoundTag want = payload.getCompound(KEY_SETTINGS);
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : want.getAllKeys()) {
                if (WHITELISTED_CONFIG_KEYS.contains(key) && curFull.contains(key)) {
                    comparedAny = true;
                    Tag wantVal = want.get(key);
                    if (wantVal != null && !curFull.get(key).equals(wantVal)) {
                        patch.put(key, wantVal.copy());
                    }
                }
            }
            if (!patch.isEmpty()) {
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
                modified = true;
            }
        }

        if (payload.contains(KEY_UPGRADES, Tag.TAG_COMPOUND)) {
            Object upgHandler = findUpgradeHandler(be);
            if (upgHandler != null) {
                comparedAny = true;
                if (options.applyConsumables() && !options.dryRun()) {
                    Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES));
                    Map<ResourceLocation, Integer> current = readUpgrades(be);
                    if (UpgradeSyncHelper.syncUpgrades(
                        UPGRADE_PREFIX,
                        desired,
                        current,
                        consumables,
                        (itemId, stack) -> insertUpgrade(upgHandler, stack),
                        (itemId, maxCount) -> extractUpgrade(upgHandler, itemId, maxCount),
                        missing
                    )) {
                        if (rs1Node != null) {
                            ReflectiveBridge.invoke(rs1Node, "markDirty");
                        }
                        modified = true;
                    }
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) {
            return ApplyResult.incompatible("RS target has no matching config fields");
        }
        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("RS configuration unchanged");
        }
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied RS config (missing upgrades)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied RS configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return List.of();
        }
        Object upgHandler = findUpgradeHandler(be);
        if (upgHandler == null) {
            return List.of();
        }
        List<ItemStack> extracted = UpgradeSyncHelper.extractForUndo(
            UPGRADE_PREFIX,
            deltas,
            (itemId, maxCount) -> extractUpgrade(upgHandler, itemId, maxCount)
        );
        if (!extracted.isEmpty()) {
            Object rs1Node = getRs1Node(be);
            if (rs1Node != null) {
                ReflectiveBridge.invoke(rs1Node, "markDirty");
            }
            markDirtyAndSync(ctx);
        }
        return extracted;
    }

    private static @Nullable Object getRs1Node(BlockEntity be) {
        return ReflectiveBridge.invoke(be, "getNode").orElse(null);
    }

    private static CompoundTag readRs1NodeConfig(Object node) {
        CompoundTag out = new CompoundTag();
        Optional<Object> ret = ReflectiveBridge.invoke(
            node, "writeConfiguration", new Class<?>[]{CompoundTag.class}, out
        );
        CompoundTag raw = (ret.isPresent() && ret.get() instanceof CompoundTag c) ? c : out;
        CompoundTag clean = new CompoundTag();
        for (String key : raw.getAllKeys()) {
            if (RS1_FORBIDDEN_CONFIG_KEYS.contains(key)) {
                continue;
            }
            Tag val = raw.get(key);
            if (val != null) {
                clean.put(key, val.copy());
            }
        }
        return clean;
    }

    private static void writeRs1NodeConfig(Object node, CompoundTag cfg) {
        ReflectiveBridge.invoke(node, "readConfiguration", new Class<?>[]{CompoundTag.class}, cfg);
        ReflectiveBridge.invoke(node, "markDirty");
    }

    private static @Nullable Object findUpgradeHandler(BlockEntity be) {
        Object onBe = findUpgradeHandlerOn(be);
        if (onBe != null) {
            return onBe;
        }
        Object rs1Node = getRs1Node(be);
        if (rs1Node != null) {
            return findUpgradeHandlerOn(rs1Node);
        }
        return null;
    }

    private static @Nullable Object findUpgradeHandlerOn(Object target) {
        Object found = ReflectiveBridge.invoke(target, "getUpgradeContainer")
            .or(() -> ReflectiveBridge.invoke(target, "getUpgrades"))
            .or(() -> ReflectiveBridge.getField(target, "upgradeContainer"))
            .or(() -> ReflectiveBridge.getField(target, "upgrades"))
            .orElse(null);
        if (isSupportedHandler(found)) {
            return found;
        }
        Class<?> cursor = target.getClass();
        while (cursor != null && cursor != Object.class && cursor != BlockEntity.class) {
            for (Field f : cursor.getDeclaredFields()) {
                String fname = f.getName().toLowerCase(Locale.ROOT);
                if (!fname.contains("upgrade") && !f.getType().getSimpleName().toLowerCase(Locale.ROOT).contains("upgrade")) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object val = f.get(target);
                    if (isSupportedHandler(val)) {
                        return val;
                    }
                } catch (Throwable ignored) {
                }
            }
            cursor = cursor.getSuperclass();
        }
        return null;
    }

    private static boolean isSupportedHandler(@Nullable Object obj) {
        return obj instanceof Container || obj instanceof IItemHandler;
    }

    private static Map<ResourceLocation, Integer> readUpgrades(BlockEntity be) {
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        Object handler = findUpgradeHandler(be);
        if (handler instanceof Container container) {
            for (int i = 0; i < container.getContainerSize(); i++) {
                ItemStack stack = container.getItem(i);
                if (!stack.isEmpty()) {
                    ResourceLocation id = ReflectiveBridge.itemId(stack);
                    if (id != null) {
                        counts.merge(id, stack.getCount(), Integer::sum);
                    }
                }
            }
        } else if (handler instanceof IItemHandler itemHandler) {
            for (int i = 0; i < itemHandler.getSlots(); i++) {
                ItemStack stack = itemHandler.getStackInSlot(i);
                if (!stack.isEmpty()) {
                    ResourceLocation id = ReflectiveBridge.itemId(stack);
                    if (id != null) {
                        counts.merge(id, stack.getCount(), Integer::sum);
                    }
                }
            }
        }
        return counts;
    }

    private static int insertUpgrade(Object handler, ItemStack stack) {
        if (stack.isEmpty()) {
            return 0;
        }
        if (handler instanceof Container container) {
            int remaining = stack.getCount();
            for (int i = 0; i < container.getContainerSize() && remaining > 0; i++) {
                ItemStack existing = container.getItem(i);
                if (existing.isEmpty() && container.canPlaceItem(i, stack)) {
                    int add = Math.min(remaining, Math.min(container.getMaxStackSize(), stack.getMaxStackSize()));
                    container.setItem(i, stack.copyWithCount(add));
                    remaining -= add;
                }
            }
            return stack.getCount() - remaining;
        }
        if (handler instanceof IItemHandler itemHandler) {
            int original = stack.getCount();
            ItemStack remaining = stack.copy();
            for (int i = 0; i < itemHandler.getSlots() && !remaining.isEmpty(); i++) {
                remaining = itemHandler.insertItem(i, remaining, false);
            }
            return original - remaining.getCount();
        }
        return 0;
    }

    private static ItemStack extractUpgrade(Object handler, ResourceLocation itemId, int maxCount) {
        if (maxCount <= 0) {
            return ItemStack.EMPTY;
        }
        int needed = maxCount;
        ItemStack acc = ItemStack.EMPTY;
        if (handler instanceof Container container) {
            for (int i = 0; i < container.getContainerSize() && needed > 0; i++) {
                ItemStack stack = container.getItem(i);
                if (stack.isEmpty() || !itemId.equals(ReflectiveBridge.itemId(stack))) continue;
                int take = Math.min(needed, stack.getCount());
                ItemStack removed = container.removeItem(i, take);
                if (!removed.isEmpty()) {
                    if (acc.isEmpty()) acc = removed;
                    else acc.grow(removed.getCount());
                    needed -= removed.getCount();
                }
            }
            return acc;
        }
        if (handler instanceof IItemHandler itemHandler) {
            for (int i = 0; i < itemHandler.getSlots() && needed > 0; i++) {
                ItemStack stack = itemHandler.getStackInSlot(i);
                if (stack.isEmpty() || !itemId.equals(ReflectiveBridge.itemId(stack))) continue;
                int take = Math.min(needed, stack.getCount());
                ItemStack removed = itemHandler.extractItem(i, take, false);
                if (!removed.isEmpty()) {
                    if (acc.isEmpty()) acc = removed.copy();
                    else acc.grow(removed.getCount());
                    needed -= removed.getCount();
                }
            }
            return acc;
        }
        return ItemStack.EMPTY;
    }
}
