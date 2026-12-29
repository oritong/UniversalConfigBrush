package com.oritong.configbrush.compat.modded.productivebees;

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

/**
 * Dedicated soft-compat adapter for Productive Bees 1.21.1.
 *
 * <p>Targets Advanced Beehives and other Productive Bees upgradeable block entities
 * ({@code AdvancedBeehiveBlockEntity}, {@code UpgradeableBlockEntity}). Diffs installed upgrades
 * (Simulation, Speed, Productivity, Omega, Block, Comb, Anti-teleport, Range, Filter, Time, etc.),
 * deducts real items from player inventory via {@link IConsumableProvider}, and physically extracts
 * them during undo.
 */
public final class ProductiveBeesAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "productivebees");
    private static final String UPGRADE_PREFIX = "pb_upgrade";

    private static final String CLS_BEEHIVE = "cy.jdkdigital.productivebees.common.block.entity.AdvancedBeehiveBlockEntity";
    private static final String CLS_BEEHIVE_ABS = "cy.jdkdigital.productivebees.common.block.entity.AdvancedBeehiveBlockEntityAbstract";
    private static final String CLS_UPGRADEABLE = "cy.jdkdigital.productivelib.common.block.entity.IUpgradeableBlockEntity";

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
        return ReflectiveBridge.isInstance(be, CLS_BEEHIVE)
            || ReflectiveBridge.isInstance(be, CLS_BEEHIVE_ABS)
            || (be.getClass().getName().startsWith("cy.jdkdigital.productivebees.")
                && (ReflectiveBridge.isInstance(be, CLS_UPGRADEABLE) || getUpgradeHandler(be) != null));
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        Map<ResourceLocation, Integer> upgrades = readUpgrades(be);
        CompoundTag payload = new CompoundTag();
        payload.put(KEY_UPGRADES, UpgradeSyncHelper.saveCounts(upgrades));
        List<ConsumableRequirement> consumables = UpgradeSyncHelper.buildRequirements(UPGRADE_PREFIX, upgrades);
        Map<String, String> summary = new LinkedHashMap<>();
        int total = upgrades.values().stream().mapToInt(Integer::intValue).sum();
        summary.put("upgrades", String.valueOf(total));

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
            return ConfigDiff.incompatible("Incompatible Productive Bees target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null || getUpgradeHandler(be) == null) {
            return ConfigDiff.incompatible("Not an upgradeable Productive Bees block");
        }
        CompoundTag payload = data.virtualPayload();
        if (!payload.contains(KEY_UPGRADES, Tag.TAG_COMPOUND)) {
            return ConfigDiff.incompatible("Productive Bees blueprint has no upgrade data");
        }
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES));
        Map<ResourceLocation, Integer> current = readUpgrades(be);
        IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
        UpgradeSyncHelper.appendDiffAndMissing(
            UPGRADE_PREFIX, "upgrade", desired, current, options.applyConsumables(), preview, changes, missing
        );
        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("Hive upgrades already match");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing Productive Bees upgrades");
        }
        return ConfigDiff.compatible(changes, "Hive upgrades ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Productive Bees target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not an upgradeable Productive Bees block");
        }
        Object handler = getUpgradeHandler(be);
        if (handler == null) {
            return ApplyResult.incompatible("Upgrade handler unavailable");
        }
        CompoundTag payload = data.virtualPayload();
        if (!payload.contains(KEY_UPGRADES, Tag.TAG_COMPOUND)) {
            return ApplyResult.incompatible("Productive Bees blueprint has no upgrade data");
        }
        if (!options.applyConsumables() || options.dryRun()) {
            return ApplyResult.noChange("Consumables disabled; no virtual settings on hive");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES));
        Map<ResourceLocation, Integer> current = readUpgrades(be);
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        boolean modified = UpgradeSyncHelper.syncUpgrades(
            UPGRADE_PREFIX,
            desired,
            current,
            consumables,
            (id, stack) -> insertUpgrade(handler, stack),
            (id, max) -> extractUpgrade(handler, id, max),
            missing
        );
        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("Hive upgrades unchanged");
        }
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied hive upgrades (missing items)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied Productive Bees upgrades");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return List.of();
        }
        Object handler = getUpgradeHandler(be);
        if (handler == null) {
            return List.of();
        }
        List<ItemStack> extracted = UpgradeSyncHelper.extractForUndo(
            UPGRADE_PREFIX,
            deltas,
            (id, max) -> extractUpgrade(handler, id, max)
        );
        if (!extracted.isEmpty()) {
            markDirtyAndSync(ctx);
        }
        return extracted;
    }

    private static @Nullable Object getUpgradeHandler(BlockEntity be) {
        Object viaGetter = unwrapUpgradeHandler(ReflectiveBridge.invoke(be, "getUpgradeHandler").orElse(null));
        if (viaGetter != null) {
            return viaGetter;
        }
        return unwrapUpgradeHandler(ReflectiveBridge.getField(be, "upgradeHandler").orElse(null));
    }

    private static @Nullable Object unwrapUpgradeHandler(@Nullable Object candidate) {
        if (candidate == null) {
            return null;
        }
        if (candidate instanceof net.minecraftforge.common.util.LazyOptional<?> lo) {
            return lo.resolve().orElse(null);
        }
        return candidate;
    }

    private static Map<ResourceLocation, Integer> readUpgrades(BlockEntity be) {
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        Object handler = getUpgradeHandler(be);
        if (handler == null) {
            return counts;
        }
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(handler, "getSlots").orElse(0), 0);
        for (int i = 0; i < slots; i++) {
            Object stackObj = ReflectiveBridge.invokeAny(handler, "getStackInSlot", i).orElse(null);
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
            int take = Math.min(needed, stack.getCount());
            Object extObj = ReflectiveBridge.invoke(
                handler, "extractItem", new Class<?>[]{int.class, int.class, boolean.class}, i, take, false
            ).orElse(ItemStack.EMPTY);
            ItemStack ext = extObj instanceof ItemStack s ? s : ItemStack.EMPTY;
            if (ext.isEmpty()) {
                // Productive Bees InventoryHandlerHelper.UpgradeHandler blocks automation extractItem(int,int,boolean);
                // try its 4-arg overload (fromAutomation=false) first, then direct IItemHandlerModifiable#setStackInSlot.
                Object ext4 = ReflectiveBridge.invoke(
                    handler, "extractItem", new Class<?>[]{int.class, int.class, boolean.class, boolean.class},
                    i, take, false, false
                ).orElse(ItemStack.EMPTY);
                if (ext4 instanceof ItemStack s && !s.isEmpty()) {
                    ext = s;
                }
            }
            if (ext.isEmpty()) {
                ItemStack left = stack.getCount() > take ? stack.copyWithCount(stack.getCount() - take) : ItemStack.EMPTY;
                if (handler instanceof net.minecraftforge.items.IItemHandlerModifiable modifiable) {
                    ext = stack.copyWithCount(take);
                    modifiable.setStackInSlot(i, left);
                } else if (ReflectiveBridge.findMethod(handler.getClass(), "setStackInSlot", int.class, ItemStack.class).isPresent()) {
                    ext = stack.copyWithCount(take);
                    ReflectiveBridge.invoke(
                        handler, "setStackInSlot", new Class<?>[]{int.class, ItemStack.class}, i, left
                    );
                }
            }
            if (!ext.isEmpty()) {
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
