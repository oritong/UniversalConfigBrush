package com.oritong.configbrush.compat.modded.functionalstorage;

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
 * Dedicated soft-compat adapter for Functional Storage 1.21.1.
 *
 * <p>Targets {@code ControllableDrawerTile} and subclasses:
 * <ul>
 *   <li>Virtual: drawer lock state ({@code isLocked}/{@code setLocked}) and {@code DrawerOptions}
 *       display toggles (hide icon, hide count, hide upgrades, etc.).</li>
 *   <li>Physical consumables: storage &amp; utility upgrades (Void, Puller, Pusher, Collector,
 *       Redstone, Copper/Gold/Diamond/Netherite upgrades) via {@link UpgradeSyncHelper} with
 *       real extraction on undo.</li>
 * </ul>
 * Never copies stored drawer items.
 */
public final class FunctionalStorageAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "functionalstorage");
    private static final String UPGRADE_PREFIX = "fs_upgrade";

    private static final String CLS_DRAWER = "com.buuz135.functionalstorage.block.tile.ControllableDrawerTile";
    private static final String KEY_LOCKED = "locked";
    private static final String KEY_OPTIONS = "drawer_options";
    private static final String KEY_STORAGE_UPGRADES = "storage_upgrades";
    private static final String KEY_UTILITY_UPGRADES = "utility_upgrades";
    private static final String STORAGE_PREFIX = "fs_storage";
    private static final String UTILITY_PREFIX = "fs_utility";

    private static final Set<String> SAFE_OPTION_KEYS = Set.of(
        "isLocked", "locked", "drawerOptions", "showRender", "showAmount", "showIcon", "hideUpgrade"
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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_DRAWER);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();
        List<ConsumableRequirement> consumables = new ArrayList<>();

        // 1. Lock state
        Optional<Object> lockedOpt = ReflectiveBridge.invoke(be, "isLocked");
        if (lockedOpt.isPresent()) {
            boolean locked = ReflectiveBridge.asBoolean(lockedOpt.get(), false);
            payload.putBoolean(KEY_LOCKED, locked);
            summary.put("locked", String.valueOf(locked));
        }

        // 2. DrawerOptions (render toggles)
        Object drawerOptions = ReflectiveBridge.invoke(be, "getDrawerOptions").orElse(null);
        if (drawerOptions != null) {
            CompoundTag optTag = serializeDrawerOptions(drawerOptions, ctx.level().registryAccess());
            if (optTag != null && !optTag.isEmpty()) {
                payload.put(KEY_OPTIONS, optTag.copy());
                summary.put("options", "configured");
            }
        } else {
            CompoundTag fallback = new CompoundTag();
            ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
                for (String key : SAFE_OPTION_KEYS) {
                    if (full.contains(key)) {
                        fallback.put(key, full.get(key).copy());
                    }
                }
            });
            if (!fallback.isEmpty()) {
                payload.put(KEY_OPTIONS, fallback);
            }
        }

        // 3. Physical storage & utility upgrades
        int totalUpgrades = 0;
        Object storageInv = getStorageUpgrades(be);
        if (storageInv != null) {
            Map<ResourceLocation, Integer> storageUpgrades = readHandlerUpgrades(storageInv);
            payload.put(KEY_STORAGE_UPGRADES, UpgradeSyncHelper.saveCounts(storageUpgrades));
            if (!storageUpgrades.isEmpty()) {
                consumables.addAll(UpgradeSyncHelper.buildRequirements(STORAGE_PREFIX, storageUpgrades));
                totalUpgrades += storageUpgrades.values().stream().mapToInt(Integer::intValue).sum();
            }
        }
        Object utilityInv = getUtilityUpgrades(be);
        if (utilityInv != null) {
            Map<ResourceLocation, Integer> utilityUpgrades = readHandlerUpgrades(utilityInv);
            payload.put(KEY_UTILITY_UPGRADES, UpgradeSyncHelper.saveCounts(utilityUpgrades));
            if (!utilityUpgrades.isEmpty()) {
                consumables.addAll(UpgradeSyncHelper.buildRequirements(UTILITY_PREFIX, utilityUpgrades));
                totalUpgrades += utilityUpgrades.values().stream().mapToInt(Integer::intValue).sum();
            }
        }
        if (totalUpgrades > 0) {
            summary.put("upgrades", String.valueOf(totalUpgrades));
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
            return ConfigDiff.incompatible("Incompatible Functional Storage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a Functional Storage drawer");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
        boolean comparedAny = false;

        if (payload.contains(KEY_LOCKED)) {
            comparedAny = true;
            boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "isLocked").orElse(false), false);
            boolean want = payload.getBoolean(KEY_LOCKED);
            if (cur != want) {
                changes.add(new ConfigDiff.DiffEntry("locked", String.valueOf(cur), String.valueOf(want)));
            }
        }
        if (payload.contains(KEY_OPTIONS, Tag.TAG_COMPOUND)) {
            Object drawerOptions = ReflectiveBridge.invoke(be, "getDrawerOptions").orElse(null);
            if (drawerOptions != null) {
                comparedAny = true;
                CompoundTag curTag = serializeDrawerOptions(drawerOptions, ctx.level().registryAccess());
                if (curTag != null && !curTag.equals(payload.getCompound(KEY_OPTIONS))) {
                    changes.add(new ConfigDiff.DiffEntry("drawer_options", "current", "blueprint"));
                }
            }
        }
        if (payload.contains(KEY_STORAGE_UPGRADES, Tag.TAG_COMPOUND) && getStorageUpgrades(be) != null) {
            comparedAny = true;
            UpgradeSyncHelper.appendDiffAndMissing(
                STORAGE_PREFIX, "storage_upgrade",
                UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_STORAGE_UPGRADES)),
                readHandlerUpgrades(getStorageUpgrades(be)),
                options.applyConsumables(), preview, changes, missing
            );
        }
        if (payload.contains(KEY_UTILITY_UPGRADES, Tag.TAG_COMPOUND) && getUtilityUpgrades(be) != null) {
            comparedAny = true;
            UpgradeSyncHelper.appendDiffAndMissing(
                UTILITY_PREFIX, "utility_upgrade",
                UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UTILITY_UPGRADES)),
                readHandlerUpgrades(getUtilityUpgrades(be)),
                options.applyConsumables(), preview, changes, missing
            );
        }

        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.incompatible("Functional Storage target has no matching config fields");
        }
        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("Functional Storage drawer matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing Functional Storage upgrades");
        }
        return ConfigDiff.compatible(changes, "Drawer ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Functional Storage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a Functional Storage drawer");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        if (payload.contains(KEY_LOCKED)) {
            comparedAny = true;
            boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "isLocked").orElse(false), false);
            boolean want = payload.getBoolean(KEY_LOCKED);
            if (cur != want) {
                ReflectiveBridge.invokeAny(be, "setLocked", want);
                modified = true;
            }
        }
        if (payload.contains(KEY_OPTIONS, Tag.TAG_COMPOUND)) {
            Object drawerOptions = ReflectiveBridge.invoke(be, "getDrawerOptions").orElse(null);
            if (drawerOptions != null) {
                comparedAny = true;
                CompoundTag wantOpt = payload.getCompound(KEY_OPTIONS);
                if (deserializeDrawerOptions(drawerOptions, wantOpt.copy(), ctx.level().registryAccess())) {
                    modified = true;
                }
            }
        }
        Object storageInv = getStorageUpgrades(be);
        if (storageInv != null && payload.contains(KEY_STORAGE_UPGRADES, Tag.TAG_COMPOUND)) {
            comparedAny = true;
            if (options.applyConsumables() && !options.dryRun()) {
                if (UpgradeSyncHelper.syncUpgrades(
                    STORAGE_PREFIX,
                    UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_STORAGE_UPGRADES)),
                    readHandlerUpgrades(storageInv),
                    consumables,
                    (id, stack) -> insertItem(storageInv, stack),
                    (id, max) -> extractItem(storageInv, id, max),
                    missing
                )) {
                    modified = true;
                }
            }
        }
        Object utilityInv = getUtilityUpgrades(be);
        if (utilityInv != null && payload.contains(KEY_UTILITY_UPGRADES, Tag.TAG_COMPOUND)) {
            comparedAny = true;
            if (options.applyConsumables() && !options.dryRun()) {
                if (UpgradeSyncHelper.syncUpgrades(
                    UTILITY_PREFIX,
                    UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UTILITY_UPGRADES)),
                    readHandlerUpgrades(utilityInv),
                    consumables,
                    (id, stack) -> insertItem(utilityInv, stack),
                    (id, max) -> extractItem(utilityInv, id, max),
                    missing
                )) {
                    modified = true;
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) {
            return ApplyResult.incompatible("Functional Storage target has no matching config fields");
        }
        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("Functional Storage drawer unchanged");
        }
        ReflectiveBridge.invoke(be, "syncObject", new Class<?>[]{Object.class}, be);
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied drawer config (missing upgrades)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied Functional Storage drawer config");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return List.of();
        }
        List<ItemStack> out = new ArrayList<>();
        Object storageInv = getStorageUpgrades(be);
        if (storageInv != null) {
            out.addAll(UpgradeSyncHelper.extractForUndo(STORAGE_PREFIX, deltas, (id, max) -> extractItem(storageInv, id, max)));
        }
        Object utilityInv = getUtilityUpgrades(be);
        if (utilityInv != null) {
            out.addAll(UpgradeSyncHelper.extractForUndo(UTILITY_PREFIX, deltas, (id, max) -> extractItem(utilityInv, id, max)));
        }
        if (!out.isEmpty()) {
            ReflectiveBridge.invoke(be, "syncObject", new Class<?>[]{Object.class}, be);
            markDirtyAndSync(ctx);
        }
        return out;
    }

    private static @Nullable Object getStorageUpgrades(BlockEntity be) {
        return ReflectiveBridge.invoke(be, "getStorageUpgrades").orElse(null);
    }

    private static @Nullable Object getUtilityUpgrades(BlockEntity be) {
        return ReflectiveBridge.invoke(be, "getUtilityUpgrades").orElse(null);
    }

    private static Map<ResourceLocation, Integer> readHandlerUpgrades(@Nullable Object inv) {
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        if (inv == null) {
            return counts;
        }
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(inv, "getSlots").orElse(0), 0);
        for (int i = 0; i < slots; i++) {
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

    private static int insertItem(Object inv, ItemStack stack) {
        if (stack.isEmpty()) return 0;
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(inv, "getSlots").orElse(0), 0);
        int original = stack.getCount();
        ItemStack remaining = stack.copy();
        for (int i = 0; i < slots && !remaining.isEmpty(); i++) {
            Object res = ReflectiveBridge.invoke(
                inv, "insertItem", new Class<?>[]{int.class, ItemStack.class, boolean.class}, i, remaining, false
            ).orElse(null);
            if (res instanceof ItemStack left) {
                remaining = left;
            }
        }
        return original - remaining.getCount();
    }

    private static ItemStack extractItem(Object inv, ResourceLocation itemId, int maxCount) {
        if (maxCount <= 0) return ItemStack.EMPTY;
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(inv, "getSlots").orElse(0), 0);
        ItemStack acc = ItemStack.EMPTY;
        int needed = maxCount;
        for (int i = 0; i < slots && needed > 0; i++) {
            Object stackObj = ReflectiveBridge.invokeAny(inv, "getStackInSlot", i).orElse(null);
            if (!(stackObj instanceof ItemStack stack) || stack.isEmpty() || !itemId.equals(ReflectiveBridge.itemId(stack))) {
                continue;
            }
            Object extObj = ReflectiveBridge.invoke(
                inv, "extractItem", new Class<?>[]{int.class, int.class, boolean.class}, i, Math.min(needed, stack.getCount()), false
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

    private static @Nullable CompoundTag serializeDrawerOptions(
        Object drawerOptions,
        net.minecraft.core.RegistryAccess registries
    ) {
        Object res = ReflectiveBridge.invoke(drawerOptions, "serializeNBT").orElse(null);
        if (res instanceof CompoundTag tag) {
            return tag;
        }
        res = ReflectiveBridge.invoke(
            drawerOptions, "serializeNBT", new Class<?>[]{net.minecraft.core.RegistryAccess.class}, registries
        ).orElse(null);
        return res instanceof CompoundTag tag ? tag : null;
    }

    private static boolean deserializeDrawerOptions(
        Object drawerOptions,
        CompoundTag tag,
        net.minecraft.core.RegistryAccess registries
    ) {
        var m120 = ReflectiveBridge.findMethod(drawerOptions.getClass(), "deserializeNBT", CompoundTag.class);
        if (m120.isPresent()) {
            ReflectiveBridge.invokeMethod(m120.get(), drawerOptions, tag);
            return true;
        }
        var m121 = ReflectiveBridge.findMethod(
            drawerOptions.getClass(), "deserializeNBT", net.minecraft.core.RegistryAccess.class, CompoundTag.class
        );
        if (m121.isPresent()) {
            ReflectiveBridge.invokeMethod(m121.get(), drawerOptions, registries, tag);
            return true;
        }
        return false;
    }
}
