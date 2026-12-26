package com.oritong.configbrush.compat.modded.industrialforegoing;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
import com.oritong.configbrush.api.RelativeFacingUtil;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import com.oritong.configbrush.compat.modded.util.UpgradeSyncHelper;
import net.minecraft.core.Direction;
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
 * Dedicated soft-compat adapter for Industrial Foregoing 1.21.1.
 *
 * <p>Covers {@code IndustrialMachineTile}, {@code HydroponicBedTile}, {@code LaserDrillTile},
 * {@code LaserBaseTile}, brewery/fermenter/dissolution/mob machines. Mirrors the settings copied
 * by Industrial Foregoing's {@code machine_settings_copier}:
 * <ul>
 *   <li>Virtual: 6-side IO push/pull/disabled/enabled (with relative facing), redstone mode,
 *       show-area/range/filter flags.</li>
 *   <li>Physical consumables: Speed, Efficiency, Processing, and Range addons via
 *       {@link UpgradeSyncHelper} with real extraction on undo.</li>
 * </ul>
 */
public final class IndustrialForegoingAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "industrialforegoing");
    private static final String ADDON_PREFIX = "if_addon";

    private static final String CLS_IF_MACHINE = "com.buuz135.industrial.block.tile.IndustrialMachineTile";
    private static final String CLS_IF_AREA = "com.buuz135.industrial.block.tile.IndustrialAreaWorkingTile";
    private static final String PKG_IF_BLOCK = "com.buuz135.industrial.block.";

    private static final String KEY_SOURCE_FACING = "source_facing";
    private static final String KEY_SIDES = "side_modes";
    private static final String KEY_SAFE_NBT = "settings";
    private static final String KEY_ADDONS = "addons";

    private static final Set<String> SAFE_KEYS = Set.of(
        "redstoneMode", "redstoneControl", "showingArea", "showArea", "workArea", "range",
        "pointer", "filter", "isWhitelist", "whitelist", "ignoreNbt", "exact", "slot",
        "inputFluidTank", "miningDepth", "color", "workColor"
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
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return false;
        }
        return ReflectiveBridge.isInstance(be, CLS_IF_MACHINE)
            || ReflectiveBridge.isInstance(be, CLS_IF_AREA)
            || be.getClass().getName().startsWith(PKG_IF_BLOCK);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        Direction facing = resolveFacing(be, ctx);
        if (facing != null) {
            payload.putString(KEY_SOURCE_FACING, facing.getSerializedName());
        }

        // 1. Sided IO (defensive: some machines like breweries lack side config)
        CompoundTag sideModes = readSideModes(be);
        if (!sideModes.isEmpty()) {
            payload.put(KEY_SIDES, sideModes);
            summary.put("sides", String.valueOf(sideModes.size()));
        }

        // 2. Redstone / range / show-area / filter settings
        CompoundTag safeNbt = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
            for (String key : SAFE_KEYS) {
                if (!full.contains(key)) continue;
                Tag tag = full.get(key);
                // Never copy fluid tank contents from inputFluidTank if stored as FluidStack compound
                if (key.equals("inputFluidTank")) continue;
                if (tag != null) {
                    safeNbt.put(key, tag.copy());
                }
            }
        });
        if (!safeNbt.isEmpty()) {
            payload.put(KEY_SAFE_NBT, safeNbt);
            summary.put("settings", String.valueOf(safeNbt.size()));
        }

        // 3. Physical addons (Speed, Efficiency, Processing, Range)
        Map<ResourceLocation, Integer> addons = readAddons(be);
        List<ConsumableRequirement> consumables = List.of();
        if (!addons.isEmpty()) {
            payload.put(KEY_ADDONS, UpgradeSyncHelper.saveCounts(addons));
            consumables = UpgradeSyncHelper.buildRequirements(ADDON_PREFIX, addons);
            int total = addons.values().stream().mapToInt(Integer::intValue).sum();
            summary.put("addons", String.valueOf(total));
        }

        if (payload.isEmpty() || (payload.size() == 1 && payload.contains(KEY_SOURCE_FACING))) {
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
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return ConfigDiff.incompatible("Not an Industrial Foregoing machine");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = resolveFacing(be, ctx);

        if (payload.contains(KEY_SIDES, Tag.TAG_COMPOUND)) {
            CompoundTag wantSides = payload.getCompound(KEY_SIDES);
            CompoundTag curSides = readSideModes(be);
            if (!curSides.isEmpty()) {
                for (String handlerKey : wantSides.getAllKeys()) {
                    if (!curSides.contains(handlerKey, Tag.TAG_COMPOUND)) continue;
                    CompoundTag wantMap = wantSides.getCompound(handlerKey);
                    CompoundTag curMap = curSides.getCompound(handlerKey);
                    for (String dirKey : wantMap.getAllKeys()) {
                        Direction raw = ReflectiveBridge.parseDirection(dirKey);
                        if (raw == null) continue;
                        Direction mapped = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                        if (mapped == null) continue;
                        String wantMode = wantMap.getString(dirKey);
                        String curMode = curMap.getString(mapped.getSerializedName());
                        if (!curMode.isEmpty() && !curMode.equals(wantMode)) {
                            changes.add(new ConfigDiff.DiffEntry(handlerKey + "." + mapped.getSerializedName(), curMode, wantMode));
                        }
                    }
                }
            }
        }

        if (payload.contains(KEY_SAFE_NBT, Tag.TAG_COMPOUND)) {
            CompoundTag want = payload.getCompound(KEY_SAFE_NBT);
            CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : want.getAllKeys()) {
                if (!SAFE_KEYS.contains(key) || key.equals("inputFluidTank")) continue;
                if (!cur.contains(key) || !cur.get(key).equals(want.get(key))) {
                    changes.add(new ConfigDiff.DiffEntry(key, cur.contains(key) ? "current" : "unset", "blueprint"));
                }
            }
        }

        if (payload.contains(KEY_ADDONS, Tag.TAG_COMPOUND) && getAddonInventory(be) != null) {
            Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_ADDONS));
            Map<ResourceLocation, Integer> current = readAddons(be);
            IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
            UpgradeSyncHelper.appendDiffAndMissing(
                ADDON_PREFIX, "addon", desired, current, options.applyConsumables(), preview, changes, missing
            );
        }

        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("Industrial Foregoing config matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing Industrial Foregoing addons");
        }
        return ConfigDiff.compatible(changes, "Industrial Foregoing ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return ApplyResult.incompatible("Not an Industrial Foregoing machine");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = resolveFacing(be, ctx);

        // 1. Sided IO
        if (payload.contains(KEY_SIDES, Tag.TAG_COMPOUND)) {
            if (writeSideModes(be, payload.getCompound(KEY_SIDES), srcFacing, tgtFacing, options.relativeFacing())) {
                modified = true;
            }
        }

        // 2. Redstone / range / show-area / filter settings
        if (payload.contains(KEY_SAFE_NBT, Tag.TAG_COMPOUND)) {
            CompoundTag patch = new CompoundTag();
            CompoundTag want = payload.getCompound(KEY_SAFE_NBT);
            CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : want.getAllKeys()) {
                if (!SAFE_KEYS.contains(key) || key.equals("inputFluidTank")) continue;
                Tag val = want.get(key);
                if (val != null && (!cur.contains(key) || !cur.get(key).equals(val))) {
                    patch.put(key, val.copy());
                }
            }
            if (!patch.isEmpty()) {
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
                modified = true;
            }
        }

        // 3. Physical addons via UpgradeSyncHelper (anti-dupe)
        if (options.applyConsumables() && !options.dryRun() && payload.contains(KEY_ADDONS, Tag.TAG_COMPOUND)) {
            Object inv = getAddonInventory(be);
            if (inv != null) {
                Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_ADDONS));
                Map<ResourceLocation, Integer> current = readAddons(be);
                if (UpgradeSyncHelper.syncUpgrades(
                    ADDON_PREFIX,
                    desired,
                    current,
                    consumables,
                    (id, stack) -> insertAddon(inv, stack),
                    (id, max) -> extractAddon(inv, id, max),
                    missing
                )) {
                    modified = true;
                }
            }
        }

        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("Industrial Foregoing config unchanged");
        }
        ReflectiveBridge.invoke(be, "syncObject", new Class<?>[]{Object.class}, be);
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied IF config (missing addons)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied Industrial Foregoing configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return List.of();
        }
        Object inv = getAddonInventory(be);
        if (inv == null) {
            return List.of();
        }
        List<ItemStack> extracted = UpgradeSyncHelper.extractForUndo(
            ADDON_PREFIX,
            deltas,
            (id, max) -> extractAddon(inv, id, max)
        );
        if (!extracted.isEmpty()) {
            ReflectiveBridge.invoke(be, "syncObject", new Class<?>[]{Object.class}, be);
            markDirtyAndSync(ctx);
        }
        return extracted;
    }

    private static @Nullable Direction resolveFacing(BlockEntity be, BrushContext ctx) {
        Object dir = ReflectiveBridge.invoke(be, "getFacingDirection").orElse(null);
        if (dir instanceof Direction d) {
            return d;
        }
        return ctx.targetHorizontalFacing().orElse(null);
    }

    private static CompoundTag readSideModes(BlockEntity be) {
        CompoundTag out = new CompoundTag();
        Object handlersObj = ReflectiveBridge.getField(be, "sideConfig").orElse(null);
        if (handlersObj == null) {
            handlersObj = ReflectiveBridge.invoke(be, "getFacingHandler").orElse(null);
        }
        if (handlersObj instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Object handler = entry.getValue();
                if (handler == null) continue;
                Object modesObj = ReflectiveBridge.invoke(handler, "getFacingModes").orElse(null);
                if (modesObj instanceof Map<?, ?> modes) {
                    CompoundTag sideTag = new CompoundTag();
                    for (Map.Entry<?, ?> me : modes.entrySet()) {
                        if (me.getKey() instanceof Enum<?> sideEnum && me.getValue() instanceof Enum<?> modeEnum) {
                            sideTag.putString(sideEnum.name().toLowerCase(), modeEnum.name());
                        }
                    }
                    if (!sideTag.isEmpty()) {
                        out.put(String.valueOf(entry.getKey()), sideTag);
                    }
                }
            }
        }
        return out;
    }

    private static boolean writeSideModes(
        BlockEntity be,
        CompoundTag wantSides,
        @Nullable Direction srcFacing,
        @Nullable Direction tgtFacing,
        boolean relativeFacing
    ) {
        Object handlersObj = ReflectiveBridge.getField(be, "sideConfig").orElse(null);
        if (handlersObj == null) {
            handlersObj = ReflectiveBridge.invoke(be, "getFacingHandler").orElse(null);
        }
        if (!(handlersObj instanceof Map<?, ?> map)) {
            return false;
        }
        boolean changed = false;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            if (!wantSides.contains(key, Tag.TAG_COMPOUND)) continue;
            Object handler = entry.getValue();
            if (handler == null) continue;
            Object modesObj = ReflectiveBridge.invoke(handler, "getFacingModes").orElse(null);
            if (!(modesObj instanceof Map<?, ?> modes) || modes.isEmpty()) continue;

            CompoundTag sideTag = wantSides.getCompound(key);
            for (String dirKey : sideTag.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(dirKey);
                if (raw == null) continue;
                Direction target = relativeFacing ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                if (target == null) continue;
                String wantModeName = sideTag.getString(dirKey);
                for (Map.Entry<?, ?> me : modes.entrySet()) {
                    if (!(me.getKey() instanceof Enum<?> sideEnum) || !(me.getValue() instanceof Enum<?> curMode)) continue;
                    if (!sideEnum.name().equalsIgnoreCase(target.getSerializedName())) continue;
                    Object wantMode = ReflectiveBridge.findEnumConstant(curMode.getDeclaringClass(), wantModeName).orElse(null);
                    if (wantMode != null && wantMode != curMode) {
                        ReflectiveBridge.invokeAny(handler, "setFacingMode", sideEnum, wantMode);
                        changed = true;
                    }
                    break;
                }
            }
        }
        return changed;
    }

    private static @Nullable Object getAddonInventory(BlockEntity be) {
        Object comp = ReflectiveBridge.invoke(be, "getAugmentInventory").orElse(null);
        if (comp != null) {
            return comp;
        }
        return ReflectiveBridge.getField(be, "augmentInventory").orElse(null);
    }

    private static Map<ResourceLocation, Integer> readAddons(BlockEntity be) {
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        Object inv = getAddonInventory(be);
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

    private static int insertAddon(Object inv, ItemStack stack) {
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

    private static ItemStack extractAddon(Object inv, ResourceLocation itemId, int maxCount) {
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
}
