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
import com.oritong.configbrush.compat.modded.commonlib.TitaniumBaseAdapter;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import com.oritong.configbrush.compat.modded.util.UpgradeSyncHelper;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Dedicated soft-compat adapter for Industrial Foregoing 1.21.
 *
 * <p>Bridges the verified {@code com.buuz135.industrial.api.IMachineSettings} API directly
 * (never simulating right-click on {@code MachineSettingCopier}):
 * <ul>
 *   <li>{@code IMachineSettings#saveSettings(Player, CompoundTag)} /
 *       {@code IMachineSettings#loadSettings(Player, CompoundTag)} with {@code player = null}
 *       and {@code MACHINE_ADDONS} stripped so addons are handled exclusively by
 *       {@link UpgradeSyncHelper}.</li>
 *   <li>Sided IO ({@code SIDENESS_INVENTORY}, {@code SIDENESS_TANK}) using Titanium 1.21's real
 *       {@code FacingUtil.Sideness} ({@code FRONT/BACK/LEFT/RIGHT/TOP/BOTTOM}) and
 *       {@code IFacingComponent.FaceMode}, plus explicit rebuild of both inventory and tank
 *       capabilities (working around IF 1.21's missing tank capability rebuild).</li>
 *   <li>All machine-specific settings serialized by IF subclasses ({@code REDSTONE_MODE},
 *       {@code FILTER}, {@code WA_showingArea}, {@code WA_spawnParticles}, {@code MC_drops},
 *       {@code MC_exactCopy}, {@code PS_locked/PS_filter}, {@code DC_locked/DC_filter},
 *       {@code BR_locked/BR_filter}, {@code EE_extractEnchants}, {@code SelectedLevel},
 *       {@code DM_dye}, {@code FS_production/FS_seal}, {@code FL_miningDepth}, {@code OL_miningDepth},
 *       {@code MSWF_*}, {@code PB_OutputFilter}).</li>
 *   <li>Physical addons (Speed, Efficiency, Processing, Range tiers; distinct item IDs in IF 1.21)
 *       via {@code MachineTile#getAugmentInventory()} and {@code canAcceptAugment(ItemStack)},
 *       with anti-dupe extraction on undo.</li>
 * </ul>
 */
public final class IndustrialForegoingAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "industrialforegoing");
    private static final String ADDON_PREFIX = "if_addon";

    private static final String CLS_MACHINE_SETTINGS = "com.buuz135.industrial.api.IMachineSettings";
    private static final String CLS_IF_MACHINE = "com.buuz135.industrial.block.tile.IndustrialMachineTile";
    private static final String CLS_IF_AREA = "com.buuz135.industrial.block.tile.IndustrialAreaWorkingTile";

    // Exact IMachineSettings NBT keys verified against Industrial Foregoing 1.21 source
    public static final String IF_KEY_ADDONS = "MACHINE_ADDONS";
    public static final String IF_KEY_REDSTONE = "REDSTONE_MODE";
    public static final String IF_KEY_SIDE_INV = "SIDENESS_INVENTORY";
    public static final String IF_KEY_SIDE_TANK = "SIDENESS_TANK";
    public static final String IF_KEY_FILTER = "FILTER";

    private static final String KEY_SOURCE_FACING = "source_facing";
    private static final String KEY_SETTINGS = "if_settings";
    private static final String KEY_SIDE_INV = "side_inventory";
    private static final String KEY_SIDE_TANK = "side_tank";
    private static final String KEY_ADDONS = "addons";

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
        return ReflectiveBridge.isInstance(be, CLS_MACHINE_SETTINGS)
            || ReflectiveBridge.isInstance(be, CLS_IF_MACHINE)
            || ReflectiveBridge.isInstance(be, CLS_IF_AREA);
    }

    @Override
    public boolean isCompatibleNamespace(String targetNamespace, String sourceNamespace) {
        if (IConfigAdapter.super.isCompatibleNamespace(targetNamespace, sourceNamespace)) {
            return true;
        }
        return ("industrialforegoing".equals(targetNamespace) || "industrialforegoingsouls".equals(targetNamespace))
            && ("industrialforegoing".equals(sourceNamespace) || "industrialforegoingsouls".equals(sourceNamespace));
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        Direction facing = TitaniumBaseAdapter.resolveFacing(be, ctx);
        if (facing != null) {
            payload.putString(KEY_SOURCE_FACING, facing.getSerializedName());
        }

        // 1. Export real IMachineSettings tag (player is never touched by IF saveSettings impls)
        CompoundTag rawSettings = saveMachineSettings(be);
        CompoundTag sideInv = rawSettings.contains(IF_KEY_SIDE_INV, Tag.TAG_COMPOUND)
            ? rawSettings.getCompound(IF_KEY_SIDE_INV).copy()
            : TitaniumBaseAdapter.readComponentSides(be, "getMultiInventoryComponent", "getInventoryHandlers", true);
        CompoundTag sideTank = rawSettings.contains(IF_KEY_SIDE_TANK, Tag.TAG_COMPOUND)
            ? rawSettings.getCompound(IF_KEY_SIDE_TANK).copy()
            : TitaniumBaseAdapter.readComponentSides(be, "getMultiTankComponent", "getTanks", false);

        // Strip "augments" from inventory side map if present
        sideInv.remove("augments");

        if (!sideInv.isEmpty()) {
            payload.put(KEY_SIDE_INV, sideInv);
            summary.put("inv_sides", String.valueOf(sideInv.size()));
        }
        if (!sideTank.isEmpty()) {
            payload.put(KEY_SIDE_TANK, sideTank);
            summary.put("tank_sides", String.valueOf(sideTank.size()));
        }

        // Keep all other non-addon, non-side settings from IMachineSettings
        CompoundTag settingsOnly = sanitizeSettingsTag(rawSettings);
        if (!settingsOnly.isEmpty()) {
            payload.put(KEY_SETTINGS, settingsOnly);
            summary.put("settings", String.valueOf(settingsOnly.size()));
        }

        // 2. Physical addons (distinct item IDs per tier in IF 1.21).
        // Always record KEY_ADDONS (even empty {}) when the machine has an augment inventory so
        // copying a 0-addon source onto a target with addons removes the extra addons.
        List<ConsumableRequirement> consumables = List.of();
        if (getAddonInventory(be) != null) {
            Map<ResourceLocation, Integer> addons = readAddons(be);
            payload.put(KEY_ADDONS, UpgradeSyncHelper.saveCounts(addons));
            if (!addons.isEmpty()) {
                consumables = UpgradeSyncHelper.buildRequirements(ADDON_PREFIX, addons);
                int total = addons.values().stream().mapToInt(Integer::intValue).sum();
                summary.put("addons", String.valueOf(total));
            }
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
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Industrial Foregoing target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not an Industrial Foregoing machine");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        boolean comparedAny = false;

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = TitaniumBaseAdapter.resolveFacing(be, ctx);

        CompoundTag currentRaw = saveMachineSettings(be);
        CompoundTag curSideInv = currentRaw.contains(IF_KEY_SIDE_INV, Tag.TAG_COMPOUND)
            ? currentRaw.getCompound(IF_KEY_SIDE_INV)
            : TitaniumBaseAdapter.readComponentSides(be, "getMultiInventoryComponent", "getInventoryHandlers", true);
        CompoundTag curSideTank = currentRaw.contains(IF_KEY_SIDE_TANK, Tag.TAG_COMPOUND)
            ? currentRaw.getCompound(IF_KEY_SIDE_TANK)
            : TitaniumBaseAdapter.readComponentSides(be, "getMultiTankComponent", "getTanks", false);

        if (payload.contains(KEY_SIDE_INV, Tag.TAG_COMPOUND)) {
            comparedAny |= TitaniumBaseAdapter.appendSideDiffs(
                "item", payload.getCompound(KEY_SIDE_INV), curSideInv,
                srcFacing, tgtFacing, options.relativeFacing(), changes
            );
        }
        if (payload.contains(KEY_SIDE_TANK, Tag.TAG_COMPOUND)) {
            comparedAny |= TitaniumBaseAdapter.appendSideDiffs(
                "fluid", payload.getCompound(KEY_SIDE_TANK), curSideTank,
                srcFacing, tgtFacing, options.relativeFacing(), changes
            );
        }

        if (payload.contains(KEY_SETTINGS, Tag.TAG_COMPOUND)) {
            CompoundTag want = sanitizeSettingsTag(payload.getCompound(KEY_SETTINGS));
            CompoundTag cur = sanitizeSettingsTag(currentRaw);
            for (String key : want.getAllKeys()) {
                if (!cur.contains(key)) {
                    // Skip machine-specific keys that do not apply to this machine type.
                    continue;
                }
                comparedAny = true;
                Tag wantVal = want.get(key);
                Tag curVal = cur.get(key);
                if (IF_KEY_REDSTONE.equals(key) && wantVal instanceof CompoundTag wc && curVal instanceof CompoundTag cc) {
                    String wantAction = readRedstoneActionName(wc);
                    String curAction = readRedstoneActionName(cc);
                    if (!wantAction.isEmpty() && !wantAction.equals(curAction)) {
                        changes.add(new ConfigDiff.DiffEntry(key, curAction, wantAction));
                    }
                    continue;
                }
                if (wantVal != null && !wantVal.equals(curVal)) {
                    changes.add(new ConfigDiff.DiffEntry(key, formatSettingPreview(curVal), formatSettingPreview(wantVal)));
                }
            }
        }

        if (payload.contains(KEY_ADDONS, Tag.TAG_COMPOUND) && getAddonInventory(be) != null) {
            comparedAny = true;
            Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_ADDONS));
            Map<ResourceLocation, Integer> current = readAddons(be);
            IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
            UpgradeSyncHelper.appendDiffAndMissing(
                ADDON_PREFIX, "addon", desired, current, options.applyConsumables(), preview, changes, missing
            );
        }

        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.incompatible("Industrial Foregoing target has no matching config fields");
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
    public ApplyResult apply(
        BrushContext ctx,
        BrushConfigData data,
        ApplyOptions options,
        IConsumableProvider consumables
    ) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Industrial Foregoing target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not an Industrial Foregoing machine");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = TitaniumBaseAdapter.resolveFacing(be, ctx);

        // 1. Apply virtual settings + sided IO via real IMachineSettings#loadSettings(null, tag).
        // Seed applyTag with target's current saveSettings (minus MACHINE_ADDONS) so IF subclasses
        // that read keys unconditionally (e.g. WA_spawnParticles, WA_showingArea, SelectedLevel,
        // PB_OutputFilter) never reset uncopied fields to default values.
        CompoundTag currentRaw = saveMachineSettings(be);
        CompoundTag applyTag = currentRaw.copy();
        applyTag.remove(IF_KEY_ADDONS);

        boolean virtualChanged = false;
        if (payload.contains(KEY_SETTINGS, Tag.TAG_COMPOUND)) {
            CompoundTag want = sanitizeSettingsTag(payload.getCompound(KEY_SETTINGS));
            for (String key : want.getAllKeys()) {
                if (!currentRaw.contains(key)) {
                    continue;
                }
                comparedAny = true;
                Tag wantVal = want.get(key);
                Tag curVal = currentRaw.get(key);
                if (IF_KEY_REDSTONE.equals(key) && wantVal instanceof CompoundTag wc && curVal instanceof CompoundTag cc) {
                    String wantAction = readRedstoneActionName(wc);
                    String curAction = readRedstoneActionName(cc);
                    if (!wantAction.isEmpty() && !wantAction.equals(curAction)) {
                        CompoundTag mergedRedstone = cc.copy();
                        mergedRedstone.getCompound("redstoneManager").putString("Name", wantAction);
                        applyTag.put(IF_KEY_REDSTONE, mergedRedstone);
                        virtualChanged = true;
                    }
                    continue;
                }
                if (wantVal != null && !wantVal.equals(curVal)) {
                    applyTag.put(key, wantVal.copy());
                    virtualChanged = true;
                }
            }
        }

        if (payload.contains(KEY_SIDE_INV, Tag.TAG_COMPOUND)) {
            CompoundTag mappedInv = TitaniumBaseAdapter.remapSidesTag(
                payload.getCompound(KEY_SIDE_INV), srcFacing, tgtFacing, options.relativeFacing()
            );
            CompoundTag curInv = currentRaw.contains(IF_KEY_SIDE_INV, Tag.TAG_COMPOUND)
                ? currentRaw.getCompound(IF_KEY_SIDE_INV).copy()
                : new CompoundTag();
            if (hasCommonSideHandler(curInv, mappedInv)) {
                comparedAny = true;
            }
            if (mergeExistingSides(curInv, mappedInv)) {
                applyTag.put(IF_KEY_SIDE_INV, curInv);
                virtualChanged = true;
            }
        }

        if (payload.contains(KEY_SIDE_TANK, Tag.TAG_COMPOUND)) {
            CompoundTag mappedTank = TitaniumBaseAdapter.remapSidesTag(
                payload.getCompound(KEY_SIDE_TANK), srcFacing, tgtFacing, options.relativeFacing()
            );
            CompoundTag curTank = currentRaw.contains(IF_KEY_SIDE_TANK, Tag.TAG_COMPOUND)
                ? currentRaw.getCompound(IF_KEY_SIDE_TANK).copy()
                : new CompoundTag();
            if (hasCommonSideHandler(curTank, mappedTank)) {
                comparedAny = true;
            }
            if (mergeExistingSides(curTank, mappedTank)) {
                applyTag.put(IF_KEY_SIDE_TANK, curTank);
                virtualChanged = true;
            }
        }

        if (virtualChanged) {
            applyTag.remove(IF_KEY_ADDONS);
            loadMachineSettings(be, applyTag);
            modified = true;
        }

        // 2. Physical addons via UpgradeSyncHelper (Pass 1 extracts excess/old tier before Pass 2 inserts new tier)
        if (payload.contains(KEY_ADDONS, Tag.TAG_COMPOUND)) {
            Object inv = getAddonInventory(be);
            if (inv != null) {
                comparedAny = true;
                if (options.applyConsumables() && !options.dryRun()) {
                    Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_ADDONS));
                    Map<ResourceLocation, Integer> current = readAddons(be);
                    if (UpgradeSyncHelper.syncUpgrades(
                        ADDON_PREFIX,
                        desired,
                        current,
                        consumables,
                        (id, stack) -> insertAddon(be, inv, stack),
                        (id, max) -> extractAddon(inv, id, max),
                        missing
                    )) {
                        modified = true;
                    }
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) {
            return ApplyResult.incompatible("Industrial Foregoing target has no matching config fields");
        }
        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("Industrial Foregoing config unchanged");
        }
        TitaniumBaseAdapter.syncTitaniumTile(be, ctx);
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
            TitaniumBaseAdapter.syncTitaniumTile(be, ctx);
        }
        return extracted;
    }

    /**
     * Strips {@code MACHINE_ADDONS} and side-IO maps so {@link #KEY_SETTINGS} holds only pure
     * virtual settings suitable for diffing and merging.
     */
    public static CompoundTag sanitizeSettingsTag(CompoundTag raw) {
        CompoundTag clean = new CompoundTag();
        if (raw == null) {
            return clean;
        }
        for (String key : raw.getAllKeys()) {
            if (IF_KEY_ADDONS.equals(key) || IF_KEY_SIDE_INV.equals(key) || IF_KEY_SIDE_TANK.equals(key)) {
                continue;
            }
            Tag tag = raw.get(key);
            if (tag != null) {
                clean.put(key, tag.copy());
            }
        }
        return clean;
    }

    private static boolean hasCommonSideHandler(CompoundTag targetSides, CompoundTag desiredSides) {
        for (String handlerName : desiredSides.getAllKeys()) {
            if (targetSides.contains(handlerName, Tag.TAG_COMPOUND)
                && desiredSides.contains(handlerName, Tag.TAG_COMPOUND)) {
                return true;
            }
        }
        return false;
    }

    private static boolean mergeExistingSides(CompoundTag targetSides, CompoundTag desiredSides) {
        boolean changed = false;
        for (String handlerName : desiredSides.getAllKeys()) {
            if (!targetSides.contains(handlerName, Tag.TAG_COMPOUND)
                || !desiredSides.contains(handlerName, Tag.TAG_COMPOUND)) {
                continue;
            }
            CompoundTag tgtMap = targetSides.getCompound(handlerName);
            CompoundTag wantMap = desiredSides.getCompound(handlerName);
            for (String sideName : wantMap.getAllKeys()) {
                if (!tgtMap.contains(sideName, Tag.TAG_STRING)) {
                    continue;
                }
                String wantMode = wantMap.getString(sideName);
                String curMode = tgtMap.getString(sideName);
                if (!curMode.equals(wantMode)) {
                    tgtMap.putString(sideName, wantMode);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static String readRedstoneActionName(CompoundTag redstoneTag) {
        if (redstoneTag.contains("redstoneManager", Tag.TAG_COMPOUND)) {
            return redstoneTag.getCompound("redstoneManager").getString("Name");
        }
        return "";
    }

    private static String formatSettingPreview(@Nullable Tag tag) {
        if (tag == null) {
            return "unset";
        }
        if (tag instanceof CompoundTag c && c.contains("redstoneManager", Tag.TAG_COMPOUND)) {
            return c.getCompound("redstoneManager").getString("Name");
        }
        String text = tag.getAsString();
        return text.length() > 24 ? "configured" : text;
    }

    private static CompoundTag saveMachineSettings(BlockEntity be) {
        CompoundTag tag = new CompoundTag();
        ReflectiveBridge.invoke(
            be, "saveSettings", new Class<?>[]{Player.class, CompoundTag.class}, null, tag
        );
        return tag;
    }

    private static void loadMachineSettings(BlockEntity be, CompoundTag tag) {
        ReflectiveBridge.invoke(
            be, "loadSettings", new Class<?>[]{Player.class, CompoundTag.class}, null, tag
        );
    }

    @Nullable
    private static Object getAddonInventory(BlockEntity be) {
        Object comp = ReflectiveBridge.invoke(be, "getAugmentInventory").orElse(null);
        if (comp != null) {
            return comp;
        }
        return ReflectiveBridge.getField(be, "augmentInventory").orElse(null);
    }

    private static boolean canAcceptAddon(BlockEntity be, ItemStack stack) {
        Optional<Object> res = ReflectiveBridge.invoke(
            be, "canAcceptAugment", new Class<?>[]{ItemStack.class}, stack
        );
        return res.map(v -> ReflectiveBridge.asBoolean(v, false)).orElse(true);
    }

    private static Map<ResourceLocation, Integer> readAddons(BlockEntity be) {
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        Object inv = getAddonInventory(be);
        if (inv == null) {
            return counts;
        }
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(inv, "getSlots").orElse(0), 0);
        for (int i = 0; i < slots; i++) {
            Object stackObj = ReflectiveBridge.invoke(inv, "getStackInSlot", new Class<?>[]{int.class}, i).orElse(null);
            if (stackObj instanceof ItemStack stack && !stack.isEmpty()) {
                ResourceLocation id = ReflectiveBridge.itemId(stack);
                if (id != null) {
                    counts.merge(id, stack.getCount(), Integer::sum);
                }
            }
        }
        return counts;
    }

    private static int insertAddon(BlockEntity be, Object inv, ItemStack stack) {
        if (stack.isEmpty()) {
            return 0;
        }
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(inv, "getSlots").orElse(0), 0);
        int original = stack.getCount();
        ItemStack remaining = stack.copy();
        ResourceLocation itemId = ReflectiveBridge.itemId(stack);
        boolean isIfAddonItem = itemId != null
            && ("industrialforegoing".equals(itemId.getNamespace())
                || stack.getItem().getClass().getName().toLowerCase(java.util.Locale.ROOT).contains("addon"));

        for (int i = 0; i < slots && !remaining.isEmpty(); i++) {
            Object existingObj = ReflectiveBridge.invoke(inv, "getStackInSlot", new Class<?>[]{int.class}, i).orElse(null);
            if (existingObj instanceof ItemStack existing && !existing.isEmpty()) {
                continue;
            }
            ItemStack single = remaining.copyWithCount(1);
            boolean accepted = false;

            // 1. Standard path: canAcceptAugment + IItemHandler#insertItem
            if (canAcceptAddon(be, single)) {
                Object res = ReflectiveBridge.invoke(
                    inv, "insertItem", new Class<?>[]{int.class, ItemStack.class, boolean.class}, i, single, false
                ).orElse(null);
                if (res instanceof ItemStack left && left.isEmpty()) {
                    accepted = true;
                }
            }

            // 2. IF 3.5.x (1.20.1) fallback: addons created without onCraftedBy lack TitaniumAugment NBT,
            //    causing AugmentWrapper.isAugment() and InventoryComponent's input filter to reject them.
            if (!accepted && isIfAddonItem && (!single.hasTag() || !single.getTag().contains("TitaniumAugment"))) {
                ItemStack prepared = single.copy();
                try {
                    if (be.getLevel() != null) {
                        prepared.getItem().onCraftedBy(prepared, be.getLevel(), null);
                    }
                } catch (Throwable ignored) {
                }
                if (canAcceptAddon(be, prepared)) {
                    Object res = ReflectiveBridge.invoke(
                        inv, "insertItem", new Class<?>[]{int.class, ItemStack.class, boolean.class}, i, prepared, false
                    ).orElse(null);
                    if (res instanceof ItemStack left && left.isEmpty()) {
                        accepted = true;
                    }
                }
                // If still rejected (e.g. untagged raw addon stack matching source slot), place directly
                // into the empty augment slot as long as the same addon item isn't already installed.
                if (!accepted && !hasSameAddonInstalled(inv, slots, itemId)) {
                    if (inv instanceof net.minecraftforge.items.IItemHandlerModifiable modifiable) {
                        modifiable.setStackInSlot(i, single);
                        accepted = true;
                    } else if (ReflectiveBridge.findMethod(inv.getClass(), "setStackInSlot", int.class, ItemStack.class).isPresent()) {
                        ReflectiveBridge.invoke(
                            inv, "setStackInSlot", new Class<?>[]{int.class, ItemStack.class}, i, single
                        );
                        accepted = true;
                    }
                }
            }

            if (accepted) {
                remaining.shrink(1);
            }
        }
        return original - remaining.getCount();
    }

    private static boolean hasSameAddonInstalled(Object inv, int slots, @Nullable ResourceLocation itemId) {
        if (itemId == null) {
            return false;
        }
        for (int i = 0; i < slots; i++) {
            Object obj = ReflectiveBridge.invoke(inv, "getStackInSlot", new Class<?>[]{int.class}, i).orElse(null);
            if (obj instanceof ItemStack s && !s.isEmpty() && itemId.equals(ReflectiveBridge.itemId(s))) {
                return true;
            }
        }
        return false;
    }

    private static ItemStack extractAddon(Object inv, ResourceLocation itemId, int maxCount) {
        if (maxCount <= 0) {
            return ItemStack.EMPTY;
        }
        int slots = ReflectiveBridge.asInt(ReflectiveBridge.invoke(inv, "getSlots").orElse(0), 0);
        ItemStack acc = ItemStack.EMPTY;
        int needed = maxCount;
        for (int i = 0; i < slots && needed > 0; i++) {
            Object stackObj = ReflectiveBridge.invoke(inv, "getStackInSlot", new Class<?>[]{int.class}, i).orElse(null);
            if (!(stackObj instanceof ItemStack stack) || stack.isEmpty() || !itemId.equals(ReflectiveBridge.itemId(stack))) {
                continue;
            }
            int take = Math.min(needed, stack.getCount());
            Object extObj = ReflectiveBridge.invoke(
                inv, "extractItem", new Class<?>[]{int.class, int.class, boolean.class},
                i, take, false
            ).orElse(ItemStack.EMPTY);
            ItemStack ext = extObj instanceof ItemStack s ? s : ItemStack.EMPTY;
            if (ext.isEmpty()) {
                // Fallback for InventoryComponent with extract filter restrictions
                if (inv instanceof net.minecraftforge.items.IItemHandlerModifiable modifiable) {
                    ext = stack.copyWithCount(take);
                    ItemStack left = stack.getCount() > take ? stack.copyWithCount(stack.getCount() - take) : ItemStack.EMPTY;
                    modifiable.setStackInSlot(i, left);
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
