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
 * Soft-compat adapter for Modular Routers 1.21.1 ({@code me.desht.modularrouters.block.tile.ModularRouterBlockEntity}).
 * Supports redstone mode, eco mode, and physical upgrade consumable deduction + strict anti-dupe undo extraction.
 * (Does NOT copy the router's buffer item slot!)
 */
public final class ModularRoutersConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "modularrouters");
    private static final String UPGRADE_PREFIX = "mr_upgrade";
    private static final String CLS_ROUTER = "me.desht.modularrouters.block.tile.ModularRouterBlockEntity";
    private static final Set<String> SAFE_KEYS = Set.of("Redstone", "EcoMode", "EnergyDirection");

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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_ROUTER);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        Object rs = ReflectiveBridge.invoke(be, "getRedstoneBehaviour").orElse(null);
        if (rs instanceof Enum<?> e) {
            payload.putString("redstone", e.name());
            summary.put("redstone", e.name());
        }
        Object eco = ReflectiveBridge.invoke(be, "getEcoMode").orElse(null);
        if (eco instanceof Boolean b) {
            payload.putBoolean("eco_mode", b);
            summary.put("eco", String.valueOf(b));
        }

        CompoundTag extra = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
            for (String key : SAFE_KEYS) {
                if (full.contains(key)) extra.put(key, full.get(key).copy());
            }
        });
        if (!extra.isEmpty()) payload.put("extra", extra);

        IItemHandler upgradeHandler = findHandler(be, "getUpgrades");
        List<ConsumableRequirement> consumables = List.of();
        if (upgradeHandler != null) {
            Map<ResourceLocation, Integer> upgrades = readItemHandlerCounts(upgradeHandler);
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible Modular Router target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not a Modular Router");
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        boolean comparedAny = false;

        if (payload.contains("redstone")) {
            Object cur = ReflectiveBridge.invoke(be, "getRedstoneBehaviour").orElse(null);
            if (cur instanceof Enum<?> e) {
                comparedAny = true;
                if (!e.name().equalsIgnoreCase(payload.getString("redstone"))) {
                    changes.add(new ConfigDiff.DiffEntry("redstone", e.name(), payload.getString("redstone")));
                }
            }
        }
        if (payload.contains("eco_mode")) {
            comparedAny = true;
            boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getEcoMode").orElse(false), false);
            boolean want = payload.getBoolean("eco_mode");
            if (cur != want) changes.add(new ConfigDiff.DiffEntry("eco_mode", String.valueOf(cur), String.valueOf(want)));
        }
        if (payload.contains("upgrades") && findHandler(be, "getUpgrades") != null) {
            comparedAny = true;
            Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound("upgrades"));
            Map<ResourceLocation, Integer> current = readItemHandlerCounts(findHandler(be, "getUpgrades"));
            UpgradeSyncHelper.appendDiffAndMissing(
                UPGRADE_PREFIX, "upgrade", desired, current, options.applyConsumables(),
                IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode()), changes, missing
            );
        }
        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) return ConfigDiff.incompatible("Modular Router target has no matching config fields");
        if (changes.isEmpty() && missing.isEmpty()) return ConfigDiff.noChange("Modular Router matches");
        if (!missing.isEmpty()) return ConfigDiff.partial(changes, missing, "Missing Modular Router upgrades");
        return ConfigDiff.compatible(changes, "Modular Router ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible Modular Router target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not a Modular Router");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        if (payload.contains("redstone")) {
            Object cur = ReflectiveBridge.invoke(be, "getRedstoneBehaviour").orElse(null);
            if (cur instanceof Enum<?> e) {
                comparedAny = true;
                Object want = ReflectiveBridge.findEnumConstant(e.getDeclaringClass(), payload.getString("redstone")).orElse(null);
                if (want != null && want != cur) {
                    ReflectiveBridge.invokeAny(be, "setRedstoneBehaviour", want);
                    modified = true;
                }
            }
        }
        if (payload.contains("eco_mode")) {
            comparedAny = true;
            boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getEcoMode").orElse(false), false);
            boolean want = payload.getBoolean("eco_mode");
            if (cur != want) {
                ReflectiveBridge.invokeAny(be, "setEcoMode", want);
                modified = true;
            }
        }
        if (payload.contains("upgrades")) {
            IItemHandler handler = findHandler(be, "getUpgrades");
            if (handler != null) {
                comparedAny = true;
                if (options.applyConsumables() && !options.dryRun()) {
                    Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound("upgrades"));
                    Map<ResourceLocation, Integer> current = readItemHandlerCounts(handler);
                    if (UpgradeSyncHelper.syncUpgrades(
                        UPGRADE_PREFIX, desired, current, consumables,
                        (id, stack) -> insertHandler(handler, stack),
                        (id, max) -> extractHandler(handler, id, max),
                        missing
                    )) {
                        modified = true;
                    }
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) return ApplyResult.incompatible("Modular Router target has no matching config fields");
        if (!modified && missing.isEmpty()) return ApplyResult.noChange("Modular Router unchanged");
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied Modular Router config (missing upgrades)");
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied Modular Router configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return List.of();
        IItemHandler handler = findHandler(be, "getUpgrades");
        if (handler == null) return List.of();
        List<ItemStack> out = UpgradeSyncHelper.extractForUndo(
            UPGRADE_PREFIX, deltas, (id, max) -> extractHandler(handler, id, max)
        );
        if (!out.isEmpty()) markDirtyAndSync(ctx);
        return out;
    }

    private static IItemHandler findHandler(BlockEntity be, String getter) {
        Object obj = ReflectiveBridge.invoke(be, getter).orElse(null);
        return obj instanceof IItemHandler h ? h : null;
    }

    private static Map<ResourceLocation, Integer> readItemHandlerCounts(IItemHandler handler) {
        Map<ResourceLocation, Integer> map = new LinkedHashMap<>();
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
