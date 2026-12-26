package com.oritong.configbrush.compat.modded.laserio;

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
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Dedicated soft-compat adapter for LaserIO 1.21.1 ({@code LaserNodeBE}).
 *
 * <p>Syncs per-side node card channel, transfer mode, priority, redstone, and ghost filter rules
 * (counts stripped to 1). Physical cards (Item, Fluid, Energy, Chemical, Redstone) are deducted
 * via {@link UpgradeSyncHelper} and physically extracted during undo.
 */
public final class LaserIoAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "laserio");
    private static final String CARD_PREFIX = "laserio_card";
    private static final String CLS_LASER_NODE = "com.direwolf20.laserio.common.blockentities.LaserNodeBE";

    private static final String KEY_SIDE = "side";
    private static final String KEY_CARDS = "cards";

    private static final Set<String> SAFE_CARD_KEYS = Set.of(
        "mode", "channel", "redstoneMode", "redstoneChannel", "priority", "extractAmt", "exact",
        "roundRobin", "regulate", "sneaky", "ticks", "filter", "overclockers", "energyMode",
        "limit", "limitType", "transferType"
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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_LASER_NODE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        Direction side = ctx.clickedFace() != null ? ctx.clickedFace() : Direction.NORTH;
        Object handler = getNodeSideInventory(be, side);
        if (handler == null) {
            return Optional.empty();
        }
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(handler, "getSlots").orElse(0), 0);
        if (slots <= 0) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_SIDE, side.getSerializedName());
        ListTag cardList = new ListTag();
        Map<ResourceLocation, Integer> cardCounts = new LinkedHashMap<>();

        for (int i = 0; i < slots; i++) {
            Object stackObj = ReflectiveBridge.invokeAny(handler, "getStackInSlot", i).orElse(null);
            if (!(stackObj instanceof ItemStack stack) || stack.isEmpty()) {
                continue;
            }
            ResourceLocation cardId = ReflectiveBridge.itemId(stack);
            if (cardId == null) continue;
            CompoundTag entry = new CompoundTag();
            entry.putInt("slot", i);
            entry.putString("card_id", cardId.toString());
            CompoundTag safeMeta = extractSafeCardConfig(stack);
            if (!safeMeta.isEmpty()) {
                entry.put("config", safeMeta);
            }
            cardList.add(entry);
            cardCounts.merge(cardId, 1, Integer::sum);
        }

        if (cardList.isEmpty()) {
            return Optional.empty();
        }
        payload.put(KEY_CARDS, cardList);
        List<ConsumableRequirement> consumables = UpgradeSyncHelper.buildRequirements(CARD_PREFIX, cardCounts);
        Map<String, String> summary = new LinkedHashMap<>();
        summary.put("side", side.getSerializedName());
        summary.put("cards", String.valueOf(cardList.size()));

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
            return ConfigDiff.incompatible("Incompatible LaserIO target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a LaserIO node");
        }
        CompoundTag payload = data.virtualPayload();
        if (!payload.contains(KEY_CARDS, Tag.TAG_LIST)) {
            return ConfigDiff.incompatible("LaserIO blueprint has no card configuration");
        }
        Direction side = ctx.clickedFace() != null ? ctx.clickedFace() : ReflectiveBridge.parseDirection(payload.getString(KEY_SIDE));
        if (side == null) side = Direction.NORTH;
        Object handler = getNodeSideInventory(be, side);
        if (handler == null) {
            return ConfigDiff.incompatible("LaserIO node side inventory unavailable");
        }

        Map<ResourceLocation, Integer> desired = readDesiredCardCounts(payload);
        Map<ResourceLocation, Integer> current = readCurrentCardCounts(handler);
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());

        UpgradeSyncHelper.appendDiffAndMissing(
            CARD_PREFIX, "card", desired, current, options.applyConsumables(), preview, changes, missing
        );
        if (payload.contains(KEY_CARDS, Tag.TAG_LIST)) {
            changes.add(new ConfigDiff.DiffEntry("card_settings." + side.getSerializedName(), "current", "blueprint"));
        }

        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("LaserIO node side matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing LaserIO cards");
        }
        return ConfigDiff.compatible(changes, "LaserIO node ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible LaserIO target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a LaserIO node");
        }
        CompoundTag payload = data.virtualPayload();
        if (!payload.contains(KEY_CARDS, Tag.TAG_LIST)) {
            return ApplyResult.incompatible("LaserIO blueprint has no card configuration");
        }
        Direction side = ctx.clickedFace() != null ? ctx.clickedFace() : ReflectiveBridge.parseDirection(payload.getString(KEY_SIDE));
        if (side == null) side = Direction.NORTH;
        Object handler = getNodeSideInventory(be, side);
        if (handler == null) {
            return ApplyResult.incompatible("LaserIO node side inventory unavailable");
        }

        BrushConfigData previous = capture(ctx).orElse(null);
        boolean modified = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        // 1. Sync physical cards if consumables enabled
        if (options.applyConsumables() && !options.dryRun() && payload.contains(KEY_CARDS, Tag.TAG_LIST)) {
            Map<ResourceLocation, Integer> desired = readDesiredCardCounts(payload);
            Map<ResourceLocation, Integer> current = readCurrentCardCounts(handler);
            if (UpgradeSyncHelper.syncUpgrades(
                CARD_PREFIX,
                desired,
                current,
                consumables,
                (id, stack) -> insertCard(handler, stack),
                (id, max) -> extractCard(handler, id, max),
                missing
            )) {
                modified = true;
            }
        }

        // 2. Apply safe virtual card rules (channel, redstone, priority, ghost filter) onto matching cards
        if (payload.contains(KEY_CARDS, Tag.TAG_LIST)) {
            ListTag cards = payload.getList(KEY_CARDS, Tag.TAG_COMPOUND);
            int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(handler, "getSlots").orElse(0), 0);
            for (int i = 0; i < cards.size(); i++) {
                CompoundTag entry = cards.getCompound(i);
                int slot = entry.getInt("slot");
                if (slot < 0 || slot >= slots || !entry.contains("config", Tag.TAG_COMPOUND)) continue;
                Object stackObj = ReflectiveBridge.invokeAny(handler, "getStackInSlot", slot).orElse(null);
                if (!(stackObj instanceof ItemStack installed) || installed.isEmpty()) continue;
                ResourceLocation wantId = ResourceLocation.tryParse(entry.getString("card_id"));
                if (wantId == null || !wantId.equals(ReflectiveBridge.itemId(installed))) continue;
                if (applySafeCardConfig(installed, entry.getCompound("config"))) {
                    ReflectiveBridge.invoke(handler, "setStackInSlot", new Class<?>[]{int.class, ItemStack.class}, slot, installed);
                    modified = true;
                }
            }
        }

        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("LaserIO node side unchanged");
        }
        ReflectiveBridge.invoke(be, "markDirtyClient");
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied LaserIO config (missing cards)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied LaserIO node configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return List.of();
        }
        Direction side = ctx.clickedFace() != null ? ctx.clickedFace() : Direction.NORTH;
        Object handler = getNodeSideInventory(be, side);
        if (handler == null) {
            return List.of();
        }
        List<ItemStack> extracted = UpgradeSyncHelper.extractForUndo(
            CARD_PREFIX,
            deltas,
            (id, max) -> extractCard(handler, id, max)
        );
        if (!extracted.isEmpty()) {
            ReflectiveBridge.invoke(be, "markDirtyClient");
            markDirtyAndSync(ctx);
        }
        return extracted;
    }

    private static @Nullable Object getNodeSideInventory(BlockEntity be, Direction side) {
        Object viaGetter = ReflectiveBridge.invoke(be, "getNodeSide", new Class<?>[]{Direction.class}, side).orElse(null);
        if (viaGetter != null) {
            Object handler = ReflectiveBridge.getField(viaGetter, "laserCardHandler").orElse(null);
            if (handler != null) return handler;
        }
        Object mapObj = ReflectiveBridge.invoke(be, "getNodeSideInventory", new Class<?>[]{Direction.class}, side).orElse(null);
        if (mapObj != null) return mapObj;
        return ReflectiveBridge.invokeAny(be, "getInventoryForSide", side).orElse(null);
    }

    private static CompoundTag extractSafeCardConfig(ItemStack card) {
        CompoundTag out = new CompoundTag();
        CustomData customData = card.get(DataComponents.CUSTOM_DATA);
        if (customData == null) {
            return out;
        }
        CompoundTag tag = customData.copyTag();
        for (String key : SAFE_CARD_KEYS) {
            if (tag.contains(key)) {
                Tag val = tag.get(key);
                if (val != null) {
                    out.put(key, val.copy());
                }
            }
        }
        return out;
    }

    private static boolean applySafeCardConfig(ItemStack card, CompoundTag config) {
        CustomData existing = card.get(DataComponents.CUSTOM_DATA);
        CompoundTag merged = existing != null ? existing.copyTag() : new CompoundTag();
        boolean changed = false;
        for (String key : config.getAllKeys()) {
            if (!SAFE_CARD_KEYS.contains(key)) continue;
            Tag val = config.get(key);
            if (val != null && (!merged.contains(key) || !merged.get(key).equals(val))) {
                merged.put(key, val.copy());
                changed = true;
            }
        }
        if (changed) {
            card.set(DataComponents.CUSTOM_DATA, CustomData.of(merged));
        }
        return changed;
    }

    private static Map<ResourceLocation, Integer> readDesiredCardCounts(CompoundTag payload) {
        Map<ResourceLocation, Integer> map = new LinkedHashMap<>();
        if (!payload.contains(KEY_CARDS, Tag.TAG_LIST)) return map;
        ListTag list = payload.getList(KEY_CARDS, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            ResourceLocation id = ResourceLocation.tryParse(list.getCompound(i).getString("card_id"));
            if (id != null) {
                map.merge(id, 1, Integer::sum);
            }
        }
        return map;
    }

    private static Map<ResourceLocation, Integer> readCurrentCardCounts(Object handler) {
        Map<ResourceLocation, Integer> map = new LinkedHashMap<>();
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(handler, "getSlots").orElse(0), 0);
        for (int i = 0; i < slots; i++) {
            Object stackObj = ReflectiveBridge.invokeAny(handler, "getStackInSlot", i).orElse(null);
            if (stackObj instanceof ItemStack stack && !stack.isEmpty()) {
                ResourceLocation id = ReflectiveBridge.itemId(stack);
                if (id != null) {
                    map.merge(id, stack.getCount(), Integer::sum);
                }
            }
        }
        return map;
    }

    private static int insertCard(Object handler, ItemStack stack) {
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

    private static ItemStack extractCard(Object handler, ResourceLocation itemId, int maxCount) {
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
