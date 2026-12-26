package com.oritong.configbrush.compat.modded.mekanism;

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
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Native soft-compat adapter for Mekanism 1.21.1 (verified against Mekanism-1.21.x source).
 *
 * <p>Supports:
 * <ul>
 *   <li>6-side IO configuration ({@code ISideConfiguration} -> {@code TileComponentConfig} -> {@code ConfigInfo})</li>
 *   <li>Auto-eject toggles per {@code TransmissionType} ({@code ConfigInfo#isEjecting/setEjecting})</li>
 *   <li>Redstone control mode ({@code IRedstoneControl#getControlType/setControlType})</li>
 *   <li>Chemical/Gas dump mode ({@code dumpMode} / {@code getDumpMode/setDumpMode})</li>
 *   <li>Physical upgrades via {@code TileComponentUpgrade} (Speed, Energy, Filter, Chemical/Gas, Muffling,
 *       Anchor, Stone Generator) with strict anti-dupe deduction and exact physical undo extraction.</li>
 * </ul>
 */
public final class MekanismConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "mekanism");
    private static final String UPGRADE_PREFIX = "mek_upgrade";

    private static final String CLS_SIDE_CONFIG = "mekanism.common.tile.interfaces.ISideConfiguration";
    private static final String CLS_REDSTONE = "mekanism.common.tile.interfaces.IRedstoneControl";
    private static final String CLS_REDSTONE_ENUM = "mekanism.common.tile.interfaces.IRedstoneControl$RedstoneControl";
    private static final String CLS_TILE_MEK = "mekanism.common.tile.base.TileEntityMekanism";
    private static final String CLS_RELATIVE_SIDE = "mekanism.api.RelativeSide";
    private static final String CLS_DATA_TYPE = "mekanism.common.tile.component.config.DataType";
    private static final String CLS_TRANSMISSION = "mekanism.common.lib.transmitter.TransmissionType";
    private static final String CLS_UPGRADE = "mekanism.api.Upgrade";
    private static final String CLS_UPGRADE_UTILS = "mekanism.common.util.UpgradeUtils";

    private static final String KEY_SOURCE_DIR = "source_facing";
    private static final String KEY_SIDES = "sides";
    private static final String KEY_EJECT = "eject";
    private static final String KEY_REDSTONE = "redstone_mode";
    private static final String KEY_DUMP_MODE = "dump_mode";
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
        return ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)
            || ReflectiveBridge.isInstance(be, CLS_REDSTONE)
            || ReflectiveBridge.isInstance(be, CLS_TILE_MEK);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        Direction facing = getMekanismDirection(be, ctx);
        if (facing != null) {
            payload.putString(KEY_SOURCE_DIR, facing.getSerializedName());
        }

        // 1. Side IO & auto-eject
        if (ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
            Object configComp = ReflectiveBridge.invoke(be, "getConfig").orElse(null);
            if (configComp != null) {
                CompoundTag sidesTag = new CompoundTag();
                CompoundTag ejectTag = new CompoundTag();
                int configuredTypes = 0;
                Object transmissionsObj = ReflectiveBridge.invoke(configComp, "getTransmissions").orElse(null);
                if (transmissionsObj instanceof List<?> transmissions) {
                    for (Object tx : transmissions) {
                        if (!(tx instanceof Enum<?> txEnum)) continue;
                        Object info = ReflectiveBridge.invokeAny(configComp, "getConfig", tx).orElse(null);
                        if (info == null) continue;
                        configuredTypes++;

                        CompoundTag txSides = new CompoundTag();
                        Object[] relSides = ReflectiveBridge.findClass(CLS_RELATIVE_SIDE)
                            .map(Class::getEnumConstants).orElse(null);
                        if (relSides != null) {
                            for (Object rs : relSides) {
                                if (!(rs instanceof Enum<?> rsEnum)) continue;
                                Object dataType = ReflectiveBridge.invokeAny(info, "getDataType", rs).orElse(null);
                                if (dataType instanceof Enum<?> dtEnum) {
                                    txSides.putString(rsEnum.name(), dtEnum.name());
                                }
                            }
                        }
                        sidesTag.put(txEnum.name(), txSides);

                        if (ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(info, "canEject").orElse(false), false)) {
                            boolean ejecting = ReflectiveBridge.asBoolean(
                                ReflectiveBridge.invoke(info, "isEjecting").orElse(false), false);
                            ejectTag.putBoolean(txEnum.name(), ejecting);
                        }
                    }
                }
                if (!sidesTag.isEmpty()) {
                    payload.put(KEY_SIDES, sidesTag);
                    summary.put("io_types", String.valueOf(configuredTypes));
                }
                if (!ejectTag.isEmpty()) {
                    payload.put(KEY_EJECT, ejectTag);
                }
            }
        }

        // 2. Redstone control
        if (ReflectiveBridge.isInstance(be, CLS_REDSTONE)) {
            Object mode = ReflectiveBridge.invoke(be, "getControlType").orElse(null);
            if (mode instanceof Enum<?> e) {
                payload.putString(KEY_REDSTONE, e.name());
                summary.put("redstone", e.name());
            }
        }

        // 3. Dump mode (e.g. chemical/fluid machines with GasMode/dumping)
        Object dumpMode = readDumpMode(be);
        if (dumpMode instanceof Enum<?> e) {
            payload.putString(KEY_DUMP_MODE, e.name());
            summary.put("dump_mode", e.name());
        }

        // 4. Physical upgrades
        Map<ResourceLocation, Integer> upgrades = readInstalledUpgrades(be);
        List<ConsumableRequirement> consumables = List.of();
        if (!upgrades.isEmpty()) {
            payload.put(KEY_UPGRADES, UpgradeSyncHelper.saveCounts(upgrades));
            consumables = UpgradeSyncHelper.buildRequirements(UPGRADE_PREFIX, upgrades);
            int total = upgrades.values().stream().mapToInt(Integer::intValue).sum();
            summary.put("upgrades", String.valueOf(total));
        }

        if (payload.isEmpty() || (payload.size() == 1 && payload.contains(KEY_SOURCE_DIR))) {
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
            return ConfigDiff.incompatible("Not a configurable Mekanism machine");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        Direction sourceFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_DIR));
        Direction targetFacing = getMekanismDirection(be, ctx);

        if (payload.contains(KEY_SIDES) && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
            Object configComp = ReflectiveBridge.invoke(be, "getConfig").orElse(null);
            Class<?> txClass = ReflectiveBridge.findClass(CLS_TRANSMISSION).orElse(null);
            Class<?> rsClass = ReflectiveBridge.findClass(CLS_RELATIVE_SIDE).orElse(null);
            Class<?> dtClass = ReflectiveBridge.findClass(CLS_DATA_TYPE).orElse(null);
            if (configComp != null && txClass != null && rsClass != null && dtClass != null) {
                CompoundTag sidesTag = payload.getCompound(KEY_SIDES);
                for (String txName : sidesTag.getAllKeys()) {
                    Object tx = ReflectiveBridge.findEnumConstant(txClass, txName).orElse(null);
                    if (tx == null) continue;
                    Object info = ReflectiveBridge.invokeAny(configComp, "getConfig", tx).orElse(null);
                    if (info == null) continue;
                    CompoundTag txSides = sidesTag.getCompound(txName);
                    for (String rsName : txSides.getAllKeys()) {
                        Object srcRelSide = ReflectiveBridge.findEnumConstant(rsClass, rsName).orElse(null);
                        Object wantDt = ReflectiveBridge.findEnumConstant(dtClass, txSides.getString(rsName)).orElse(null);
                        if (srcRelSide == null || wantDt == null) continue;
                        Object targetRelSide = remapSide(srcRelSide, sourceFacing, targetFacing, options.relativeFacing());
                        if (targetRelSide == null) continue;
                        boolean enabled = ReflectiveBridge.asBoolean(
                            ReflectiveBridge.invokeAny(info, "isSideEnabled", targetRelSide).orElse(true), true);
                        boolean supported = ReflectiveBridge.asBoolean(
                            ReflectiveBridge.invokeAny(info, "supports", wantDt).orElse(false), false);
                        if (!enabled || !supported) continue;
                        Object curDt = ReflectiveBridge.invokeAny(info, "getDataType", targetRelSide).orElse(null);
                        if (curDt instanceof Enum<?> curEnum && wantDt instanceof Enum<?> wantEnum && curEnum != wantEnum) {
                            changes.add(new ConfigDiff.DiffEntry(
                                txName + "." + ((Enum<?>) targetRelSide).name(),
                                curEnum.name(),
                                wantEnum.name()
                            ));
                        }
                    }
                }
            }
        }

        if (payload.contains(KEY_EJECT) && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
            Object configComp = ReflectiveBridge.invoke(be, "getConfig").orElse(null);
            Class<?> txClass = ReflectiveBridge.findClass(CLS_TRANSMISSION).orElse(null);
            if (configComp != null && txClass != null) {
                CompoundTag ejectTag = payload.getCompound(KEY_EJECT);
                for (String txName : ejectTag.getAllKeys()) {
                    Object tx = ReflectiveBridge.findEnumConstant(txClass, txName).orElse(null);
                    if (tx == null) continue;
                    Object info = ReflectiveBridge.invokeAny(configComp, "getConfig", tx).orElse(null);
                    if (info == null) continue;
                    if (!ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(info, "canEject").orElse(false), false)) continue;
                    boolean want = ejectTag.getBoolean(txName);
                    boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(info, "isEjecting").orElse(false), false);
                    if (cur != want) {
                        changes.add(new ConfigDiff.DiffEntry("eject." + txName, String.valueOf(cur), String.valueOf(want)));
                    }
                }
            }
        }

        if (payload.contains(KEY_REDSTONE) && ReflectiveBridge.isInstance(be, CLS_REDSTONE)) {
            Object cur = ReflectiveBridge.invoke(be, "getControlType").orElse(null);
            String want = payload.getString(KEY_REDSTONE);
            if (cur instanceof Enum<?> curEnum && !curEnum.name().equalsIgnoreCase(want)) {
                changes.add(new ConfigDiff.DiffEntry("redstone", curEnum.name(), want));
            }
        }

        if (payload.contains(KEY_DUMP_MODE)) {
            Object cur = readDumpMode(be);
            String want = payload.getString(KEY_DUMP_MODE);
            if (cur instanceof Enum<?> curEnum && !curEnum.name().equalsIgnoreCase(want)) {
                changes.add(new ConfigDiff.DiffEntry("dump_mode", curEnum.name(), want));
            }
        }

        if (payload.contains(KEY_UPGRADES) && supportsUpgrades(be)) {
            Map<ResourceLocation, Integer> desired = filterSupportedUpgrades(be, UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES)));
            Map<ResourceLocation, Integer> current = readInstalledUpgrades(be);
            IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
            UpgradeSyncHelper.appendDiffAndMissing(
                UPGRADE_PREFIX,
                "upgrade",
                desired,
                current,
                options.applyConsumables(),
                preview,
                changes,
                missing
            );
        }

        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("Mekanism configuration already matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing Mekanism upgrades");
        }
        return ConfigDiff.compatible(changes, "Mekanism configuration ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return ApplyResult.incompatible("Not a configurable Mekanism machine");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        Direction sourceFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_DIR));
        Direction targetFacing = getMekanismDirection(be, ctx);

        // 1. Apply Side IO
        if (payload.contains(KEY_SIDES) && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
            Object configComp = ReflectiveBridge.invoke(be, "getConfig").orElse(null);
            Class<?> txClass = ReflectiveBridge.findClass(CLS_TRANSMISSION).orElse(null);
            Class<?> rsClass = ReflectiveBridge.findClass(CLS_RELATIVE_SIDE).orElse(null);
            Class<?> dtClass = ReflectiveBridge.findClass(CLS_DATA_TYPE).orElse(null);
            if (configComp != null && txClass != null && rsClass != null && dtClass != null) {
                CompoundTag sidesTag = payload.getCompound(KEY_SIDES);
                for (String txName : sidesTag.getAllKeys()) {
                    Object tx = ReflectiveBridge.findEnumConstant(txClass, txName).orElse(null);
                    if (tx == null) continue;
                    Object info = ReflectiveBridge.invokeAny(configComp, "getConfig", tx).orElse(null);
                    if (info == null) continue;
                    CompoundTag txSides = sidesTag.getCompound(txName);
                    for (String rsName : txSides.getAllKeys()) {
                        Object srcRelSide = ReflectiveBridge.findEnumConstant(rsClass, rsName).orElse(null);
                        Object wantDt = ReflectiveBridge.findEnumConstant(dtClass, txSides.getString(rsName)).orElse(null);
                        if (srcRelSide == null || wantDt == null) continue;
                        Object targetRelSide = remapSide(srcRelSide, sourceFacing, targetFacing, options.relativeFacing());
                        if (targetRelSide == null) continue;
                        boolean enabled = ReflectiveBridge.asBoolean(
                            ReflectiveBridge.invokeAny(info, "isSideEnabled", targetRelSide).orElse(true), true);
                        boolean supported = ReflectiveBridge.asBoolean(
                            ReflectiveBridge.invokeAny(info, "supports", wantDt).orElse(false), false);
                        if (!enabled || !supported) continue;
                        boolean changedSide = ReflectiveBridge.asBoolean(
                            ReflectiveBridge.invokeAny(info, "setDataType", wantDt, targetRelSide).orElse(false), false);
                        if (changedSide) {
                            ReflectiveBridge.invokeAny(configComp, "sideChanged", tx, targetRelSide);
                            modified = true;
                        }
                    }
                }
            }
        }

        // 2. Apply Auto-Eject
        if (payload.contains(KEY_EJECT) && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
            Object configComp = ReflectiveBridge.invoke(be, "getConfig").orElse(null);
            Class<?> txClass = ReflectiveBridge.findClass(CLS_TRANSMISSION).orElse(null);
            if (configComp != null && txClass != null) {
                CompoundTag ejectTag = payload.getCompound(KEY_EJECT);
                for (String txName : ejectTag.getAllKeys()) {
                    Object tx = ReflectiveBridge.findEnumConstant(txClass, txName).orElse(null);
                    if (tx == null) continue;
                    Object info = ReflectiveBridge.invokeAny(configComp, "getConfig", tx).orElse(null);
                    if (info == null) continue;
                    if (!ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(info, "canEject").orElse(false), false)) continue;
                    boolean want = ejectTag.getBoolean(txName);
                    boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(info, "isEjecting").orElse(false), false);
                    if (cur != want) {
                        ReflectiveBridge.invokeAny(info, "setEjecting", want);
                        modified = true;
                    }
                }
            }
        }

        // 3. Apply Redstone Control
        if (payload.contains(KEY_REDSTONE) && ReflectiveBridge.isInstance(be, CLS_REDSTONE)) {
            Class<?> rcClass = ReflectiveBridge.findClass(CLS_REDSTONE_ENUM).orElse(null);
            Object want = rcClass == null ? null : ReflectiveBridge.findEnumConstant(rcClass, payload.getString(KEY_REDSTONE)).orElse(null);
            if (want != null) {
                boolean supported = ReflectiveBridge.asBoolean(
                    ReflectiveBridge.invokeAny(be, "supportsMode", want).orElse(true), true);
                Object cur = ReflectiveBridge.invoke(be, "getControlType").orElse(null);
                if (supported && cur != want) {
                    ReflectiveBridge.invokeAny(be, "setControlType", want);
                    modified = true;
                }
            }
        }

        // 4. Apply Dump Mode
        if (payload.contains(KEY_DUMP_MODE)) {
            if (writeDumpMode(be, payload.getString(KEY_DUMP_MODE))) {
                modified = true;
            }
        }

        // 5. Apply Physical Upgrades (anti-dupe!)
        if (options.applyConsumables() && !options.dryRun() && payload.contains(KEY_UPGRADES) && supportsUpgrades(be)) {
            Map<ResourceLocation, Integer> desired = filterSupportedUpgrades(be, UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES)));
            Map<ResourceLocation, Integer> current = readInstalledUpgrades(be);
            Object upgradeComp = ReflectiveBridge.invoke(be, "getComponent").orElse(null);
            if (upgradeComp != null) {
                boolean upgChanged = UpgradeSyncHelper.syncUpgrades(
                    UPGRADE_PREFIX,
                    desired,
                    current,
                    consumables,
                    (itemId, stack) -> insertUpgrade(upgradeComp, itemId, stack),
                    (itemId, maxCount) -> extractUpgradeDirect(be, upgradeComp, itemId, maxCount),
                    missing
                );
                if (upgChanged) {
                    modified = true;
                }
            }
        }

        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("Mekanism configuration unchanged");
        }
        ReflectiveBridge.invoke(be, "markForSave");
        ReflectiveBridge.invoke(be, "sendUpdatePacket");
        markDirtyAndSync(ctx);

        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied Mekanism config (missing upgrades)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied Mekanism configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supportsUpgrades(be)) {
            return List.of();
        }
        Object upgradeComp = ReflectiveBridge.invoke(be, "getComponent").orElse(null);
        if (upgradeComp == null) {
            return List.of();
        }
        List<ItemStack> extracted = UpgradeSyncHelper.extractForUndo(
            UPGRADE_PREFIX,
            deltas,
            (itemId, maxCount) -> extractUpgradeDirect(be, upgradeComp, itemId, maxCount)
        );
        if (!extracted.isEmpty()) {
            ReflectiveBridge.invoke(be, "markForSave");
            ReflectiveBridge.invoke(be, "sendUpdatePacket");
            markDirtyAndSync(ctx);
        }
        return extracted;
    }

    private static @Nullable Direction getMekanismDirection(BlockEntity be, BrushContext ctx) {
        Object dir = ReflectiveBridge.invoke(be, "getDirection").orElse(null);
        if (dir instanceof Direction d) {
            return d;
        }
        return ctx.targetHorizontalFacing().orElse(null);
    }

    private static @Nullable Object remapSide(
        Object srcRelSide,
        @Nullable Direction sourceFacing,
        @Nullable Direction targetFacing,
        boolean relativeFacing
    ) {
        if (relativeFacing || sourceFacing == null || targetFacing == null || sourceFacing == targetFacing) {
            return srcRelSide;
        }
        Object worldDirObj = ReflectiveBridge.invokeAny(srcRelSide, "getDirection", sourceFacing).orElse(null);
        if (!(worldDirObj instanceof Direction worldDir)) {
            return srcRelSide;
        }
        return ReflectiveBridge.invokeStatic(
            CLS_RELATIVE_SIDE,
            "fromDirections",
            new Class<?>[]{Direction.class, Direction.class},
            targetFacing,
            worldDir
        ).orElse(srcRelSide);
    }

    private static boolean supportsUpgrades(BlockEntity be) {
        if (!ReflectiveBridge.isInstance(be, CLS_TILE_MEK)) {
            return false;
        }
        return ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "supportsUpgrades").orElse(false), false);
    }

    private static Map<ResourceLocation, Integer> readInstalledUpgrades(BlockEntity be) {
        Map<ResourceLocation, Integer> result = new LinkedHashMap<>();
        if (!supportsUpgrades(be)) {
            return result;
        }
        Object upgradeComp = ReflectiveBridge.invoke(be, "getComponent").orElse(null);
        if (upgradeComp == null) {
            return result;
        }
        Object installedObj = ReflectiveBridge.invoke(upgradeComp, "getInstalledTypes").orElse(null);
        if (!(installedObj instanceof Set<?> installed)) {
            return result;
        }
        for (Object upgrade : installed) {
            int count = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(upgradeComp, "getUpgrades", upgrade).orElse(0), 0);
            ResourceLocation itemId = getUpgradeItemId(upgrade);
            if (itemId != null && count > 0) {
                result.put(itemId, count);
            }
        }
        return result;
    }

    private static Map<ResourceLocation, Integer> filterSupportedUpgrades(BlockEntity be, Map<ResourceLocation, Integer> desired) {
        Map<ResourceLocation, Integer> filtered = new LinkedHashMap<>();
        Object upgradeComp = ReflectiveBridge.invoke(be, "getComponent").orElse(null);
        if (upgradeComp == null) {
            return filtered;
        }
        for (Map.Entry<ResourceLocation, Integer> entry : desired.entrySet()) {
            Object upgrade = findUpgradeByItemId(entry.getKey());
            if (upgrade == null) continue;
            boolean supported = ReflectiveBridge.asBoolean(
                ReflectiveBridge.invokeAny(upgradeComp, "supports", upgrade).orElse(false), false);
            if (supported) {
                int max = ReflectiveBridge.asInt(ReflectiveBridge.invoke(upgrade, "getMax").orElse(8), 8);
                filtered.put(entry.getKey(), Math.min(entry.getValue(), Math.max(1, max)));
            }
        }
        return filtered;
    }

    private static int insertUpgrade(Object upgradeComp, ResourceLocation itemId, ItemStack stack) {
        Object upgrade = findUpgradeByItemId(itemId);
        if (upgrade == null) {
            return 0;
        }
        return ReflectiveBridge.asInt(
            ReflectiveBridge.invokeAny(upgradeComp, "addUpgrades", upgrade, stack.getCount()).orElse(0), 0);
    }

    /**
     * Removes up to {@code maxCount} upgrades from {@code TileComponentUpgrade.upgrades}
     * and returns the extracted {@link ItemStack} via {@code UpgradeUtils.getStack}.
     */
    @SuppressWarnings("unchecked")
    private static ItemStack extractUpgradeDirect(BlockEntity be, Object upgradeComp, ResourceLocation itemId, int maxCount) {
        if (maxCount <= 0) {
            return ItemStack.EMPTY;
        }
        Object upgrade = findUpgradeByItemId(itemId);
        if (upgrade == null) {
            return ItemStack.EMPTY;
        }
        Object mapObj = ReflectiveBridge.getField(upgradeComp, "upgrades").orElse(null);
        if (!(mapObj instanceof Map<?, ?> rawMap)) {
            return ItemStack.EMPTY;
        }
        Map<Object, Integer> upgradesMap = (Map<Object, Integer>) rawMap;
        int installed = upgradesMap.getOrDefault(upgrade, 0);
        if (installed <= 0) {
            return ItemStack.EMPTY;
        }
        int take = Math.min(installed, maxCount);
        if (take == installed) {
            upgradesMap.remove(upgrade);
        } else {
            upgradesMap.put(upgrade, installed - take);
        }
        ReflectiveBridge.invokeAny(be, "recalculateUpgrades", upgrade);
        Object stackObj = findUpgradeStack(upgrade, take);
        return stackObj instanceof ItemStack s ? s : ReflectiveBridge.stackFromId(itemId, take);
    }

    private static @Nullable ResourceLocation getUpgradeItemId(Object upgrade) {
        Class<?> utilsCls = ReflectiveBridge.findClass(CLS_UPGRADE_UTILS).orElse(null);
        Class<?> upgCls = ReflectiveBridge.findClass(CLS_UPGRADE).orElse(null);
        if (utilsCls == null || upgCls == null) {
            return null;
        }
        Optional<Method> getItem = ReflectiveBridge.findMethod(utilsCls, "getItem", upgCls);
        if (getItem.isEmpty()) {
            return null;
        }
        Object holderObj = ReflectiveBridge.invokeMethod(getItem.get(), null, upgrade).orElse(null);
        if (holderObj instanceof Holder<?> holder && holder.value() instanceof Item item) {
            return BuiltInRegistries.ITEM.getKey(item);
        }
        return null;
    }

    private static @Nullable Object findUpgradeByItemId(ResourceLocation itemId) {
        Class<?> upgCls = ReflectiveBridge.findClass(CLS_UPGRADE).orElse(null);
        if (upgCls == null || !upgCls.isEnum()) {
            return null;
        }
        for (Object constant : upgCls.getEnumConstants()) {
            ResourceLocation id = getUpgradeItemId(constant);
            if (itemId.equals(id)) {
                return constant;
            }
        }
        return null;
    }

    private static @Nullable Object findUpgradeStack(Object upgrade, int count) {
        Class<?> utilsCls = ReflectiveBridge.findClass(CLS_UPGRADE_UTILS).orElse(null);
        Class<?> upgCls = ReflectiveBridge.findClass(CLS_UPGRADE).orElse(null);
        if (utilsCls == null || upgCls == null) {
            return null;
        }
        Optional<Method> method = ReflectiveBridge.findMethod(utilsCls, "getStack", upgCls, int.class);
        return method.flatMap(m -> ReflectiveBridge.invokeMethod(m, null, upgrade, count)).orElse(null);
    }

    private static @Nullable Object readDumpMode(BlockEntity be) {
        Optional<Object> viaGetter = ReflectiveBridge.invoke(be, "getDumpMode");
        if (viaGetter.isPresent()) {
            return viaGetter.get();
        }
        return ReflectiveBridge.getField(be, "dumping").orElse(null);
    }

    private static boolean writeDumpMode(BlockEntity be, String modeName) {
        Object cur = readDumpMode(be);
        if (!(cur instanceof Enum<?> curEnum)) {
            return false;
        }
        Object target = ReflectiveBridge.findEnumConstant(curEnum.getDeclaringClass(), modeName).orElse(null);
        if (target == null || target == cur) {
            return false;
        }
        ReflectiveBridge.invokeAny(be, "setDumpMode", target);
        if (readDumpMode(be) == target) {
            return true;
        }
        return ReflectiveBridge.setField(be, "dumping", target);
    }
}
