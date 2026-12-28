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
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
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
 * Soft-compat adapter for Pipez 1.21.1 ({@code de.maxhenkel.pipez.blocks.tileentity.PipeLogicTileEntity}).
 * Supports physical upgrade deduction/undo AND syncs virtual redstone/distribution/filter
 * {@link DataComponentPatch} stored inside the upgrade {@link ItemStack} (as well as legacy
 * pipe-level NBT fallback).
 */
public final class PipezConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "pipez");
    private static final String UPGRADE_SLOT = "pipez_upgrade";
    private static final String CLS_PIPE_LOGIC = "de.maxhenkel.pipez.blocks.tileentity.PipeLogicTileEntity";
    private static final String KEY_UPGRADE_COMPONENTS = "upgrade_components";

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

        HolderLookup.Provider registries = ctx.level().registryAccess();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();
        List<ConsumableRequirement> consumables = new ArrayList<>();

        Direction side = ctx.clickedFace();
        if (side != null) {
            payload.putString("source_side", side.getSerializedName());
        }

        CompoundTag settings = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, registries).ifPresent(full -> {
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
                    Tag encodedComp = encodeUpgradeComponents(upg, registries);
                    payload.put(KEY_UPGRADE_COMPONENTS, encodedComp != null ? encodedComp : new CompoundTag());
                    if (encodedComp != null) {
                        summary.put("filters", "configured");
                    }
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
        HolderLookup.Provider registries = ctx.level().registryAccess();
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
            ResourceLocation wantId = ResourceLocation.tryParse(payload.getString("upgrade_item"));
            ItemStack cur = ReflectiveBridge.invokeAny(be, "getUpgradeItem", ctx.clickedFace()).orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
            ResourceLocation curId = ReflectiveBridge.itemId(cur);
            if (options.applyConsumables() && wantId != null && !wantId.equals(curId)) {
                changes.add(new ConfigDiff.DiffEntry("upgrade", curId == null ? "none" : curId.getPath(), wantId.getPath()));
                ConsumableRequirement req = new ConsumableRequirement(UPGRADE_SLOT, wantId, false, 1, null, true);
                int avail = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode()).countAvailable(req);
                if (avail < 1) missing.add(new ConfigDiff.MissingConsumable(req, avail, 1));
            }
            if (payload.contains(KEY_UPGRADE_COMPONENTS)) {
                Tag wantComp = payload.get(KEY_UPGRADE_COMPONENTS);
                Tag curComp = !cur.isEmpty() ? encodeUpgradeComponents(cur, registries) : null;
                boolean wantNonEmpty = wantComp != null && !(wantComp instanceof CompoundTag c && c.isEmpty());
                boolean curNonEmpty = curComp != null && !(curComp instanceof CompoundTag c && c.isEmpty());
                if (wantNonEmpty != curNonEmpty || (wantNonEmpty && !curComp.equals(wantComp))) {
                    changes.add(new ConfigDiff.DiffEntry("upgrade_config", curNonEmpty ? "current" : "default", wantNonEmpty ? "blueprint" : "default"));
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
        HolderLookup.Provider registries = ctx.level().registryAccess();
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
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, registries);
                modified = true;
            }
        }

        if (payload.contains("upgrade_item") && ctx.clickedFace() != null) {
            comparedAny = true;
            Direction side = ctx.clickedFace();
            ResourceLocation wantId = ResourceLocation.tryParse(payload.getString("upgrade_item"));
            if (options.applyConsumables() && !options.dryRun()) {
                ItemStack cur = ReflectiveBridge.invokeAny(be, "getUpgradeItem", side).orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                if (UpgradeSyncHelper.syncSingleSlot(
                    UPGRADE_SLOT, wantId, cur, consumables,
                    stack -> ReflectiveBridge.invokeAny(be, "setUpgradeItem", side, stack),
                    missing
                )) {
                    modified = true;
                }
            }
            // Apply virtual filter/redstone/distribution DataComponents onto the installed upgrade ItemStack
            if (!options.dryRun() && payload.contains(KEY_UPGRADE_COMPONENTS)) {
                ItemStack installed = ReflectiveBridge.invokeAny(be, "getUpgradeItem", side).orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                if (!installed.isEmpty() && wantId != null && wantId.equals(ReflectiveBridge.itemId(installed))) {
                    ItemStack updated = installed.copy();
                    if (applyUpgradeComponents(updated, payload.get(KEY_UPGRADE_COMPONENTS), registries)) {
                        ReflectiveBridge.invokeAny(be, "setUpgradeItem", side, updated);
                        modified = true;
                    }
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

    private static boolean isPipezConfigComponent(DataComponentType<?> type) {
        if (type == DataComponents.CUSTOM_DATA) {
            return true;
        }
        ResourceLocation key = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type);
        return key != null && "pipez".equals(key.getNamespace());
    }

    @SuppressWarnings("unchecked")
    private static <T> void putComponent(DataComponentPatch.Builder builder, DataComponentType<T> type, Object value) {
        builder.set(type, (T) value);
    }

    private static DataComponentPatch extractPipezPatch(ItemStack upgrade) {
        DataComponentPatch.Builder builder = DataComponentPatch.builder();
        for (Map.Entry<DataComponentType<?>, Optional<?>> entry : upgrade.getComponentsPatch().entrySet()) {
            if (!isPipezConfigComponent(entry.getKey())) continue;
            Optional<?> val = entry.getValue();
            if (val.isPresent()) {
                putComponent(builder, entry.getKey(), val.get());
            }
        }
        return builder.build();
    }

    private static @Nullable Tag encodeUpgradeComponents(ItemStack upgrade, HolderLookup.Provider registries) {
        DataComponentPatch patch = extractPipezPatch(upgrade);
        if (patch.isEmpty()) {
            return null;
        }
        return DataComponentPatch.CODEC
            .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), patch)
            .result()
            .orElse(null);
    }

    private static boolean applyUpgradeComponents(ItemStack upgrade, @Nullable Tag rawTag, HolderLookup.Provider registries) {
        DataComponentPatch curPatch = extractPipezPatch(upgrade);
        boolean wantEmpty = rawTag == null || (rawTag instanceof CompoundTag c && c.isEmpty());
        if (wantEmpty) {
            if (curPatch.isEmpty()) return false;
            for (Map.Entry<DataComponentType<?>, Optional<?>> entry : curPatch.entrySet()) {
                upgrade.remove(entry.getKey());
            }
            return true;
        }
        DataComponentPatch wantPatch = DataComponentPatch.CODEC
            .parse(registries.createSerializationContext(NbtOps.INSTANCE), rawTag)
            .result()
            .orElse(null);
        if (wantPatch == null || curPatch.equals(wantPatch)) {
            return false;
        }
        for (Map.Entry<DataComponentType<?>, Optional<?>> entry : curPatch.entrySet()) {
            upgrade.remove(entry.getKey());
        }
        upgrade.applyComponents(wantPatch);
        return true;
    }
}
