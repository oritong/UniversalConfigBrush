package com.oritong.configbrush.compat.modded.secondtier;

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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Soft-compat adapter for PneumaticCraft: Repressurized 1.21.1
 * ({@code me.desht.pneumaticcraft.common.block.entity.AbstractPneumaticCraftBlockEntity}).
 * Supports redstone behavior, whitelisted side/security/filter flags, and physical upgrade deduction + undo.
 */
public final class PneumaticCraftConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "pneumaticcraft");
    private static final String UPGRADE_PREFIX = "pnc_upgrade";
    private static final String CLS_PNC_BE = "me.desht.pneumaticcraft.common.block.entity.AbstractPneumaticCraftBlockEntity";
    private static final Set<String> SAFE_KEYS = Set.of(
        "Redstone", "redstoneMode", "RedstoneMode",
        "SideConfig", "sideConfig", "SideConfiguration", "sideConfiguration",
        "Filter", "whitelist", "matchMeta", "matchNBT"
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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_PNC_BE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        CompoundTag settings = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
            for (String key : SAFE_KEYS) {
                if (full.contains(key)) settings.put(key, full.get(key).copy());
            }
        });
        if (!settings.isEmpty()) {
            payload.put("settings", settings);
            summary.put("settings", String.valueOf(settings.size()));
        }

        List<ConsumableRequirement> consumables = List.of();
        if (getUpgradeHandler(be) != null) {
            Map<ResourceLocation, Integer> upgrades = readUpgrades(be);
            payload.put("upgrades", UpgradeSyncHelper.saveCounts(upgrades));
            if (!upgrades.isEmpty()) {
                consumables = UpgradeSyncHelper.buildRequirements(UPGRADE_PREFIX, upgrades);
                summary.put("upgrades", String.valueOf(upgrades.values().stream().mapToInt(Integer::intValue).sum()));
            }
        }

        if (payload.isEmpty()) return Optional.empty();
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible PneumaticCraft target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not a PneumaticCraft block");
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        boolean comparedAny = false;

        if (payload.contains("settings")) {
            CompoundTag settings = payload.getCompound("settings");
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : SAFE_KEYS) {
                if (settings.contains(key) && curFull.contains(key)) {
                    comparedAny = true;
                    if (!curFull.get(key).equals(settings.get(key))) {
                        changes.add(new ConfigDiff.DiffEntry(key, "current", "blueprint"));
                    }
                }
            }
        }
        if (payload.contains("upgrades") && getUpgradeHandler(be) != null) {
            comparedAny = true;
            UpgradeSyncHelper.appendDiffAndMissing(
                UPGRADE_PREFIX, "upgrade",
                UpgradeSyncHelper.loadCounts(payload.getCompound("upgrades")),
                readUpgrades(be),
                options.applyConsumables(),
                IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode()),
                changes, missing
            );
        }
        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) return ConfigDiff.incompatible("PneumaticCraft target has no matching config fields");
        if (changes.isEmpty() && missing.isEmpty()) return ConfigDiff.noChange("PneumaticCraft configuration matches");
        if (!missing.isEmpty()) return ConfigDiff.partial(changes, missing, "Missing PneumaticCraft upgrades");
        return ConfigDiff.compatible(changes, "PneumaticCraft configuration ready");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible PneumaticCraft target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not a PneumaticCraft block");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        if (payload.contains("settings")) {
            CompoundTag patch = new CompoundTag();
            CompoundTag settings = payload.getCompound("settings");
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : SAFE_KEYS) {
                if (settings.contains(key) && curFull.contains(key)) {
                    comparedAny = true;
                    if (!curFull.get(key).equals(settings.get(key))) {
                        patch.put(key, settings.get(key).copy());
                    }
                }
            }
            if (!patch.isEmpty()) {
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
                modified = true;
            }
        }
        if (payload.contains("upgrades")) {
            IItemHandler handler = getUpgradeHandler(be);
            if (handler != null) {
                comparedAny = true;
                if (options.applyConsumables() && !options.dryRun()) {
                    if (UpgradeSyncHelper.syncUpgrades(
                        UPGRADE_PREFIX,
                        UpgradeSyncHelper.loadCounts(payload.getCompound("upgrades")),
                        readUpgrades(be),
                        consumables,
                        (id, stack) -> insertHandler(handler, stack),
                        (id, max) -> extractHandler(handler, id, max),
                        missing
                    )) {
                        modified = true;
                    }
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) return ApplyResult.incompatible("PneumaticCraft target has no matching config fields");
        if (!modified && missing.isEmpty()) return ApplyResult.noChange("PneumaticCraft configuration unchanged");
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied PneumaticCraft config (missing upgrades)");
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied PneumaticCraft configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return List.of();
        IItemHandler handler = getUpgradeHandler(be);
        if (handler == null) return List.of();
        List<ItemStack> out = UpgradeSyncHelper.extractForUndo(
            UPGRADE_PREFIX, deltas, (id, max) -> extractHandler(handler, id, max)
        );
        if (!out.isEmpty()) markDirtyAndSync(ctx);
        return out;
    }

    private static IItemHandler getUpgradeHandler(BlockEntity be) {
        Object obj = ReflectiveBridge.invoke(be, "getUpgradeHandler").orElse(null);
        return obj instanceof IItemHandler h ? h : null;
    }

    private static Map<ResourceLocation, Integer> readUpgrades(BlockEntity be) {
        Map<ResourceLocation, Integer> map = new LinkedHashMap<>();
        IItemHandler handler = getUpgradeHandler(be);
        if (handler == null) return map;
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack s = handler.getStackInSlot(i);
            ResourceLocation id = ReflectiveBridge.itemId(s);
            if (id != null && !s.isEmpty()) map.merge(id, s.getCount(), Integer::sum);
        }
        return map;
    }

    private static int insertHandler(IItemHandler handler, ItemStack stack) {
        ItemStack remaining = stack.copy();
        for (int i = 0; i < handler.getSlots() && !remaining.isEmpty(); i++) {
            remaining = handler.insertItem(i, remaining, false);
        }
        return stack.getCount() - remaining.getCount();
    }

    private static ItemStack extractHandler(IItemHandler handler, ResourceLocation id, int maxCount) {
        int needed = maxCount;
        ItemStack acc = ItemStack.EMPTY;
        for (int i = 0; i < handler.getSlots() && needed > 0; i++) {
            ItemStack s = handler.getStackInSlot(i);
            if (s.isEmpty() || !id.equals(ReflectiveBridge.itemId(s))) continue;
            ItemStack removed = handler.extractItem(i, Math.min(needed, s.getCount()), false);
            if (!removed.isEmpty()) {
                if (acc.isEmpty()) acc = removed;
                else acc.grow(removed.getCount());
                needed -= removed.getCount();
            }
        }
        return acc;
    }
}
