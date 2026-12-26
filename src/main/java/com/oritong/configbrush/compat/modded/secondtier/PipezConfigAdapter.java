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
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Soft-compat adapter for Pipez 1.21.1 ({@code de.maxhenkel.pipez.blocks.tileentity.PipeLogicTileEntity}).
 * Supports redstone mode, distribution mode, ghost item/tag filter list, and physical upgrade deduction/undo.
 */
public final class PipezConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "pipez");
    private static final String UPGRADE_SLOT = "pipez_upgrade";
    private static final String CLS_PIPE_LOGIC = "de.maxhenkel.pipez.blocks.tileentity.PipeLogicTileEntity";

    private static final Set<String> SAFE_KEYS = Set.of(
        "RedstoneMode", "Distribution", "FilterMode", "Filters", "Whitelist", "Invert"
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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_PIPE_LOGIC);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();

        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();
        List<ConsumableRequirement> consumables = new ArrayList<>();

        Direction side = ctx.clickedFace();
        if (side != null) {
            payload.putString("source_side", side.getSerializedName());
        }

        CompoundTag settings = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
            for (String key : SAFE_KEYS) {
                if (full.contains(key)) settings.put(key, full.get(key).copy());
            }
            if (side != null && full.contains("Side" + side.ordinal(), Tag.TAG_COMPOUND)) {
                CompoundTag sideTag = full.getCompound("Side" + side.ordinal());
                CompoundTag cleanSide = new CompoundTag();
                for (String key : SAFE_KEYS) {
                    if (sideTag.contains(key)) cleanSide.put(key, sideTag.get(key).copy());
                }
                if (!cleanSide.isEmpty()) settings.put("clicked_side_cfg", cleanSide);
            }
        });
        if (!settings.isEmpty()) {
            payload.put("settings", settings);
            summary.put("filters", "configured");
        }

        if (side != null) {
            Object upgObj = ReflectiveBridge.invokeAny(be, "getUpgradeItem", side).orElse(null);
            if (upgObj instanceof ItemStack upg && !upg.isEmpty()) {
                ResourceLocation id = ReflectiveBridge.itemId(upg);
                if (id != null) {
                    payload.putString("upgrade_item", id.toString());
                    consumables.add(new ConsumableRequirement(UPGRADE_SLOT, id, false, 1, null, true));
                    summary.put("upgrade", id.getPath());
                }
            }
        }

        if (payload.isEmpty() || (payload.size() == 1 && payload.contains("source_side"))) {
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible Pipez target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not a Pipez pipe");
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        CompoundTag payload = data.virtualPayload();
        boolean comparedAny = false;

        if (payload.contains("settings")) {
            comparedAny = true;
            changes.add(new ConfigDiff.DiffEntry("pipez_config", "current", "blueprint"));
        }
        if (payload.contains("upgrade_item") && ctx.clickedFace() != null) {
            comparedAny = true;
            if (options.applyConsumables()) {
                ResourceLocation wantId = ResourceLocation.tryParse(payload.getString("upgrade_item"));
                ItemStack cur = ReflectiveBridge.invokeAny(be, "getUpgradeItem", ctx.clickedFace()).orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                ResourceLocation curId = ReflectiveBridge.itemId(cur);
                if (wantId != null && !wantId.equals(curId)) {
                    changes.add(new ConfigDiff.DiffEntry("upgrade", curId == null ? "none" : curId.getPath(), wantId.getPath()));
                    ConsumableRequirement req = new ConsumableRequirement(UPGRADE_SLOT, wantId, false, 1, null, true);
                    int avail = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode()).countAvailable(req);
                    if (avail < 1) missing.add(new ConfigDiff.MissingConsumable(req, avail, 1));
                }
            }
        }
        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) return ConfigDiff.incompatible("Pipez target has no matching config fields");
        if (changes.isEmpty() && missing.isEmpty()) return ConfigDiff.noChange("Pipez configuration matches");
        if (!missing.isEmpty()) return ConfigDiff.partial(changes, missing, "Missing Pipez upgrade");
        return ConfigDiff.compatible(changes, "Pipez configuration ready");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible Pipez target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not a Pipez pipe");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        if (payload.contains("settings")) {
            CompoundTag settings = payload.getCompound("settings");
            CompoundTag patch = new CompoundTag();
            for (String key : SAFE_KEYS) {
                if (settings.contains(key)) patch.put(key, settings.get(key).copy());
            }
            if (settings.contains("clicked_side_cfg", Tag.TAG_COMPOUND) && ctx.clickedFace() != null) {
                patch.put("Side" + ctx.clickedFace().ordinal(), settings.getCompound("clicked_side_cfg").copy());
            }
            if (!patch.isEmpty()) {
                comparedAny = true;
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
                modified = true;
            }
        }

        if (payload.contains("upgrade_item") && ctx.clickedFace() != null) {
            comparedAny = true;
            if (options.applyConsumables() && !options.dryRun()) {
                Direction side = ctx.clickedFace();
                ResourceLocation wantId = ResourceLocation.tryParse(payload.getString("upgrade_item"));
                ItemStack cur = ReflectiveBridge.invokeAny(be, "getUpgradeItem", side).orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                if (UpgradeSyncHelper.syncSingleSlot(
                    UPGRADE_SLOT, wantId, cur, consumables,
                    stack -> ReflectiveBridge.invokeAny(be, "setUpgradeItem", side, stack),
                    missing
                )) {
                    modified = true;
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) return ApplyResult.incompatible("Pipez target has no matching config fields");
        if (!modified && missing.isEmpty()) return ApplyResult.noChange("Pipez configuration unchanged");
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied Pipez config (missing upgrade)");
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied Pipez configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        Direction side = ctx.clickedFace();
        if (be == null || side == null || !supports(ctx) || deltas == null) return List.of();
        List<ItemStack> out = new ArrayList<>();
        for (ConsumedDelta delta : deltas) {
            if (!UPGRADE_SLOT.equals(delta.slotKey()) || !delta.hasInsertedItem()) continue;
            ItemStack cur = ReflectiveBridge.invokeAny(be, "getUpgradeItem", side).orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
            ResourceLocation wantId = ReflectiveBridge.itemId(delta.removedFromPlayer());
            if (!cur.isEmpty() && wantId != null && wantId.equals(ReflectiveBridge.itemId(cur))) {
                out.add(cur.copy());
                ReflectiveBridge.invokeAny(be, "setUpgradeItem", side, ItemStack.EMPTY);
            }
        }
        if (!out.isEmpty()) markDirtyAndSync(ctx);
        return out;
    }
}
