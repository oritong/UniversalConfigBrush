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
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;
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
 * Dedicated soft-compat adapter for LaserIO 1.21.1 ({@code LaserNodeBE}).
 *
 * <p>Discovers per-side {@code IItemHandler} across LaserIO 1.9.x ({@code nodeSideCaches} /
 * {@code getNodeSide(byte)} / reflective 6-side handler scan) and syncs both typed 1.21.1
 * {@code laserio:*} {@link DataComponentPatch} virtual settings (strictly excluding physical
 * sub-item containers like overclockers/filters) and legacy {@code CUSTOM_DATA} fallback.
 * Physical cards are deducted via {@link UpgradeSyncHelper} and extracted on undo.
 */
public final class LaserIoAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "laserio");
    private static final String CARD_PREFIX = "laserio_card";
    private static final String CLS_LASER_NODE = "com.direwolf20.laserio.common.blockentities.LaserNodeBE";

    private static final String KEY_SIDE = "side";
    private static final String KEY_CARDS = "cards";
    private static final String KEY_COMPONENTS = "components";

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
        HolderLookup.Provider registries = ctx.level().registryAccess();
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
            Tag compTag = encodeSafeCardComponents(stack, registries);
            if (compTag != null) {
                entry.put(KEY_COMPONENTS, compTag);
            }
            CompoundTag safeMeta = extractSafeCardConfig(stack);
            if (!safeMeta.isEmpty()) {
                entry.put("config", safeMeta);
            }
            cardList.add(entry);
            cardCounts.merge(cardId, stack.getCount(), Integer::sum);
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

        HolderLookup.Provider registries = ctx.level().registryAccess();
        Map<ResourceLocation, Integer> desired = readDesiredCardCounts(payload);
        Map<ResourceLocation, Integer> current = readCurrentCardCounts(handler);
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());

        UpgradeSyncHelper.appendDiffAndMissing(
            CARD_PREFIX, "card", desired, current, options.applyConsumables(), preview, changes, missing
        );
        if (hasCardSettingsDiff(handler, payload.getList(KEY_CARDS, Tag.TAG_COMPOUND), registries)) {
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

        HolderLookup.Provider registries = ctx.level().registryAccess();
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

        // 2. Apply safe virtual card rules (1.21.1 typed DataComponents + legacy CUSTOM_DATA) onto matching cards
        if (payload.contains(KEY_CARDS, Tag.TAG_LIST)) {
            ListTag cards = payload.getList(KEY_CARDS, Tag.TAG_COMPOUND);
            int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(handler, "getSlots").orElse(0), 0);
            for (int i = 0; i < cards.size(); i++) {
                CompoundTag entry = cards.getCompound(i);
                int slot = entry.getInt("slot");
                if (slot < 0 || slot >= slots) continue;
                Object stackObj = ReflectiveBridge.invokeAny(handler, "getStackInSlot", slot).orElse(null);
                if (!(stackObj instanceof ItemStack installed) || installed.isEmpty()) continue;
                ResourceLocation wantId = ResourceLocation.tryParse(entry.getString("card_id"));
                if (wantId == null || !wantId.equals(ReflectiveBridge.itemId(installed))) continue;

                boolean cardChanged = false;
                if (entry.contains(KEY_COMPONENTS)) {
                    if (applySafeCardComponents(installed, entry.get(KEY_COMPONENTS), registries)) {
                        cardChanged = true;
                    }
                }
                if (entry.contains("config", Tag.TAG_COMPOUND)) {
                    if (applySafeCardConfig(installed, entry.getCompound("config"))) {
                        cardChanged = true;
                    }
                }
                if (cardChanged) {
                    ReflectiveBridge.invoke(handler, "setStackInSlot", new Class<?>[]{int.class, ItemStack.class}, slot, installed);
                    modified = true;
                }
            }
        }

        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("LaserIO node side unchanged");
        }
        ReflectiveBridge.invoke(be, "updateThisNode");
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
            ReflectiveBridge.invoke(be, "updateThisNode");
            ReflectiveBridge.invoke(be, "markDirtyClient");
            markDirtyAndSync(ctx);
        }
        return extracted;
    }

    private static @Nullable Object getNodeSideInventory(BlockEntity be, Direction side) {
        // 1. Direct method lookups (Direction or byte index)
        Object viaDir = ReflectiveBridge.invoke(be, "getNodeSide", new Class<?>[]{Direction.class}, side).orElse(null);
        Object handler = extractHandlerFromSideObj(viaDir);
        if (handler != null) return handler;

        Object viaByte = ReflectiveBridge.invoke(be, "getNodeSide", new Class<?>[]{byte.class}, (byte) side.ordinal()).orElse(null);
        handler = extractHandlerFromSideObj(viaByte);
        if (handler != null) return handler;

        Object viaDirectInv = ReflectiveBridge.invoke(be, "getNodeSideInventory", new Class<?>[]{Direction.class}, side)
            .or(() -> ReflectiveBridge.invokeAny(be, "getInventoryForSide", side))
            .or(() -> ReflectiveBridge.invoke(be, "getItemHandler", new Class<?>[]{Direction.class}, side))
            .orElse(null);
        if (viaDirectInv != null && isItemHandler(viaDirectInv)) {
            return viaDirectInv;
        }

        // 2. Named fields on LaserNodeBE (LaserIO 1.9.x uses nodeSideCaches[6] -> laserHandler)
        int idx = side.ordinal();
        for (String fieldName : new String[]{"nodeSideCaches", "nodeSides", "sideHandlers", "inventories"}) {
            Object raw = ReflectiveBridge.getField(be, fieldName).orElse(null);
            Object resolved = resolveFromSixSideContainer(raw, side, idx);
            if (resolved != null) return resolved;
        }

        // 3. Generic superclass scan for any 6-side array/List/Map holding IItemHandler or wrapper
        Class<?> cursor = be.getClass();
        while (cursor != null && cursor != Object.class && cursor != BlockEntity.class) {
            for (Field f : cursor.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object raw = f.get(be);
                    Object resolved = resolveFromSixSideContainer(raw, side, idx);
                    if (resolved != null) return resolved;
                } catch (Throwable ignored) {
                }
            }
            cursor = cursor.getSuperclass();
        }
        return null;
    }

    private static @Nullable Object resolveFromSixSideContainer(@Nullable Object raw, Direction side, int idx) {
        if (raw == null) return null;
        if (raw instanceof Object[] arr && arr.length == 6) {
            return extractHandlerFromSideObj(arr[idx]);
        }
        if (raw instanceof List<?> list && list.size() == 6) {
            return extractHandlerFromSideObj(list.get(idx));
        }
        if (raw instanceof Map<?, ?> map && map.containsKey(side)) {
            return extractHandlerFromSideObj(map.get(side));
        }
        return null;
    }

    private static @Nullable Object extractHandlerFromSideObj(@Nullable Object sideObj) {
        if (sideObj == null) return null;
        if (isItemHandler(sideObj)) return sideObj;
        for (String fieldName : new String[]{"laserHandler", "laserCardHandler", "handler", "inventory"}) {
            Object h = ReflectiveBridge.getField(sideObj, fieldName).orElse(null);
            if (h != null && isItemHandler(h)) {
                return h;
            }
        }
        Class<?> cursor = sideObj.getClass();
        while (cursor != null && cursor != Object.class) {
            for (Field f : cursor.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object v = f.get(sideObj);
                    if (v != null && isItemHandler(v)) {
                        return v;
                    }
                } catch (Throwable ignored) {
                }
            }
            cursor = cursor.getSuperclass();
        }
        return null;
    }

    private static boolean isItemHandler(Object obj) {
        return obj instanceof IItemHandler
            || (ReflectiveBridge.findMethod(obj.getClass(), "getSlots").isPresent()
                && ReflectiveBridge.findMethod(obj.getClass(), "getStackInSlot", int.class).isPresent());
    }

    private static boolean isSafeLaserIoComponent(ResourceLocation compId) {
        if (!"laserio".equals(compId.getNamespace())) {
            return false;
        }
        String path = compId.getPath().toLowerCase(Locale.ROOT);
        // Anti-dupe: never copy sub-item containers (filter item holder, overclocker holder, etc.)
        return !path.contains("container")
            && !path.contains("inventory")
            && !path.contains("handler")
            && !path.contains("overclocker")
            && !path.contains("contents")
            && !path.contains("holder")
            && !path.contains("items");
    }

    @SuppressWarnings("unchecked")
    private static <T> void putComponent(DataComponentPatch.Builder builder, DataComponentType<T> type, Object value) {
        builder.set(type, (T) value);
    }

    private static DataComponentPatch extractSafeComponentPatch(ItemStack card) {
        DataComponentPatch.Builder builder = DataComponentPatch.builder();
        for (Map.Entry<DataComponentType<?>, Optional<?>> entry : card.getComponentsPatch().entrySet()) {
            ResourceLocation key = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(entry.getKey());
            if (key == null || !isSafeLaserIoComponent(key)) continue;
            Optional<?> val = entry.getValue();
            if (val.isPresent()) {
                putComponent(builder, entry.getKey(), val.get());
            }
        }
        return builder.build();
    }

    private static @Nullable Tag encodeSafeCardComponents(ItemStack card, HolderLookup.Provider registries) {
        DataComponentPatch patch = extractSafeComponentPatch(card);
        if (patch.isEmpty()) {
            return null;
        }
        return DataComponentPatch.CODEC
            .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), patch)
            .result()
            .orElse(null);
    }

    private static boolean applySafeCardComponents(ItemStack card, @Nullable Tag rawTag, HolderLookup.Provider registries) {
        if (rawTag == null) return false;
        DataComponentPatch wantPatch = DataComponentPatch.CODEC
            .parse(registries.createSerializationContext(NbtOps.INSTANCE), rawTag)
            .result()
            .orElse(null);
        if (wantPatch == null) return false;
        DataComponentPatch curPatch = extractSafeComponentPatch(card);
        if (curPatch.equals(wantPatch)) {
            return false;
        }
        // Remove existing safe laserio components before applying so defaults/undo restore cleanly
        for (Map.Entry<DataComponentType<?>, Optional<?>> entry : curPatch.entrySet()) {
            card.remove(entry.getKey());
        }
        card.applyComponents(wantPatch);
        return true;
    }

    private static boolean hasCardSettingsDiff(Object handler, ListTag cards, HolderLookup.Provider registries) {
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(handler, "getSlots").orElse(0), 0);
        for (int i = 0; i < cards.size(); i++) {
            CompoundTag entry = cards.getCompound(i);
            int slot = entry.getInt("slot");
            if (slot < 0 || slot >= slots) continue;
            Object stackObj = ReflectiveBridge.invokeAny(handler, "getStackInSlot", slot).orElse(null);
            if (!(stackObj instanceof ItemStack installed) || installed.isEmpty()) {
                if (entry.contains(KEY_COMPONENTS) || entry.contains("config", Tag.TAG_COMPOUND)) {
                    return true;
                }
                continue;
            }
            if (entry.contains(KEY_COMPONENTS)) {
                Tag curTag = encodeSafeCardComponents(installed, registries);
                Tag wantTag = entry.get(KEY_COMPONENTS);
                if (curTag == null || !curTag.equals(wantTag)) {
                    return true;
                }
            }
            if (entry.contains("config", Tag.TAG_COMPOUND)) {
                if (!extractSafeCardConfig(installed).equals(entry.getCompound("config"))) {
                    return true;
                }
            }
        }
        return false;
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
