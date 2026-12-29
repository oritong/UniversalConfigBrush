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
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.capabilities.Capability;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Soft-compat adapter for Mekanism 1.21.1 and addons exposing {@code IConfigCardAccess}.
 *
 * <p>Bridges Mekanism's native {@code Capabilities.CONFIG_CARD} capability directly via
 * {@code getConfigurationData(provider, player)} / {@code setConfigurationData(provider, player, nbt)}
 * + {@code configurationDataSet()} (never invoking {@code ItemConfigurationCard.useOn}, so zero
 * chat spam). Inventory, upgrade, energy, tank, and security keys are stripped from config card
 * NBT before capture and import. Physical upgrades are synced strictly via {@link UpgradeSyncHelper}
 * with real extraction on undo.
 */
public final class MekanismConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "mekanism");
    private static final String UPGRADE_PREFIX = "mek_upgrade";

    private static final String CLS_CAPABILITIES = "mekanism.common.capabilities.Capabilities";
    private static final String CLS_CONFIG_CARD_ACCESS = "mekanism.api.IConfigCardAccess";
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
    private static final String KEY_CARD_DATA = "config_card_data";
    private static final String KEY_CARD_TYPE = "config_card_type";
    private static final String KEY_SIDES = "sides";
    private static final String KEY_EJECT = "eject";
    private static final String KEY_REDSTONE = "redstone_mode";
    private static final String KEY_DUMP_MODE = "dump_mode";
    private static final String KEY_UPGRADES = "upgrades";

    /**
     * Disallowed keys stripped from Mekanism {@code IConfigCardAccess} NBT to prevent copying
     * physical upgrades, inventories, energy, tanks, or security ownership.
     */
    public static final Set<String> DISALLOWED_CARD_KEYS = Set.of(
        "items",
        "upgrades",
        "component_upgrade",
        "energy_containers",
        "energy",
        "fluid_tanks",
        "chemical_tanks",
        "gas_tanks",
        "infusion_tanks",
        "pigment_tanks",
        "slurry_tanks",
        "security_mode",
        "component_security",
        "owner",
        "custom_name",
        "data_name",
        "data_type",
        "progress",
        "stored"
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
        if (resolveConfigCardAccess(ctx) != null) {
            return true;
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return false;
        }
        return ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)
            || ReflectiveBridge.isInstance(be, CLS_REDSTONE)
            || ReflectiveBridge.isInstance(be, CLS_TILE_MEK);
    }

    @Override
    public boolean isCompatibleNamespace(String targetNamespace, String sourceNamespace) {
        if (IConfigAdapter.super.isCompatibleNamespace(targetNamespace, sourceNamespace)) {
            return true;
        }
        return targetNamespace != null && sourceNamespace != null
            && targetNamespace.startsWith("mekanism")
            && sourceNamespace.startsWith("mekanism");
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        Object cardAccess = resolveConfigCardAccess(ctx);
        BlockEntity be = ctx.blockEntity();
        if (cardAccess == null && (be == null || !supports(ctx))) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        Direction facing = be != null ? getMekanismDirection(be, ctx) : ctx.targetHorizontalFacing().orElse(null);
        if (facing != null) {
            payload.putString(KEY_SOURCE_DIR, facing.getSerializedName());
        }

        // 1. Native IConfigCardAccess capability export (sanitized)
        if (cardAccess != null) {
            Object rawObj = invokeGetConfigurationData(cardAccess, ctx.level().registryAccess(), ctx.player());
            if (rawObj instanceof CompoundTag rawTag && !rawTag.isEmpty()) {
                CompoundTag sanitized = sanitizeConfigCardData(rawTag);
                if (!sanitized.isEmpty()) {
                    payload.put(KEY_CARD_DATA, sanitized);
                    summary.put("card_keys", String.valueOf(sanitized.size()));
                }
            }
            Object dataTypeObj = ReflectiveBridge.invoke(cardAccess, "getConfigurationDataType").orElse(null);
            if (dataTypeObj instanceof Block block) {
                ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
                payload.putString(KEY_CARD_TYPE, blockId.toString());
            }
        }

        // 2. Side IO & auto-eject (kept explicitly so relative facing works accurately)
        if (be != null && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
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

        // 3. Redstone control
        if (be != null && ReflectiveBridge.isInstance(be, CLS_REDSTONE)) {
            Object mode = ReflectiveBridge.invoke(be, "getControlType").orElse(null);
            if (mode instanceof Enum<?> e) {
                payload.putString(KEY_REDSTONE, e.name());
                summary.put("redstone", e.name());
            }
        }

        // 4. Dump mode
        if (be != null) {
            Object dumpMode = readDumpMode(be);
            if (dumpMode instanceof Enum<?> e) {
                payload.putString(KEY_DUMP_MODE, e.name());
                summary.put("dump_mode", e.name());
            }
        }

        // 5. Physical upgrades (never inside config card NBT)
        List<ConsumableRequirement> consumables = List.of();
        if (be != null && supportsUpgrades(be)) {
            Map<ResourceLocation, Integer> upgrades = readInstalledUpgrades(be);
            payload.put(KEY_UPGRADES, UpgradeSyncHelper.saveCounts(upgrades));
            if (!upgrades.isEmpty()) {
                consumables = UpgradeSyncHelper.buildRequirements(UPGRADE_PREFIX, upgrades);
                int total = upgrades.values().stream().mapToInt(Integer::intValue).sum();
                summary.put("upgrades", String.valueOf(total));
            }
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
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Mekanism configuration target");
        }
        Object cardAccess = resolveConfigCardAccess(ctx);
        BlockEntity be = ctx.blockEntity();
        if (cardAccess == null && (be == null || !supports(ctx))) {
            return ConfigDiff.incompatible("Not a configurable Mekanism machine");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        boolean comparedAny = false;

        Direction sourceFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_DIR));
        Direction targetFacing = be != null ? getMekanismDirection(be, ctx) : ctx.targetHorizontalFacing().orElse(null);

        if (payload.contains(KEY_CARD_DATA, Tag.TAG_COMPOUND) && cardAccess != null) {
            if (isCardDataCompatible(cardAccess, payload)) {
                comparedAny = true;
                CompoundTag wantCard = sanitizeConfigCardData(payload.getCompound(KEY_CARD_DATA));
                // Avoid double-reporting keys already diffed explicitly below
                if (payload.contains(KEY_SIDES)) {
                    wantCard.remove("component_config");
                }
                if (payload.contains(KEY_EJECT)) {
                    wantCard.remove("component_ejector");
                }
                if (!wantCard.isEmpty()) {
                    changes.add(new ConfigDiff.DiffEntry("config_card", "current", "blueprint"));
                }
            } else if (!payload.contains(KEY_SIDES) && !payload.contains(KEY_REDSTONE) && !payload.contains(KEY_UPGRADES)) {
                return ConfigDiff.incompatible("Mekanism config card type mismatch");
            }
        }

        if (be != null && payload.contains(KEY_SIDES) && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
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
                        comparedAny = true;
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

        if (be != null && payload.contains(KEY_EJECT) && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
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
                    comparedAny = true;
                    boolean want = ejectTag.getBoolean(txName);
                    boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(info, "isEjecting").orElse(false), false);
                    if (cur != want) {
                        changes.add(new ConfigDiff.DiffEntry("eject." + txName, String.valueOf(cur), String.valueOf(want)));
                    }
                }
            }
        }

        if (be != null && payload.contains(KEY_REDSTONE) && ReflectiveBridge.isInstance(be, CLS_REDSTONE)) {
            Object cur = ReflectiveBridge.invoke(be, "getControlType").orElse(null);
            String want = payload.getString(KEY_REDSTONE);
            if (cur instanceof Enum<?> curEnum) {
                comparedAny = true;
                if (!curEnum.name().equalsIgnoreCase(want)) {
                    changes.add(new ConfigDiff.DiffEntry("redstone", curEnum.name(), want));
                }
            }
        }

        if (be != null && payload.contains(KEY_DUMP_MODE)) {
            Object cur = readDumpMode(be);
            String want = payload.getString(KEY_DUMP_MODE);
            if (cur instanceof Enum<?> curEnum) {
                comparedAny = true;
                if (!curEnum.name().equalsIgnoreCase(want)) {
                    changes.add(new ConfigDiff.DiffEntry("dump_mode", curEnum.name(), want));
                }
            }
        }

        if (be != null && payload.contains(KEY_UPGRADES) && supportsUpgrades(be)) {
            comparedAny = true;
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

        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.incompatible("Mekanism target has no matching config fields");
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
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Mekanism configuration target");
        }
        Object cardAccess = resolveConfigCardAccess(ctx);
        BlockEntity be = ctx.blockEntity();
        if (cardAccess == null && (be == null || !supports(ctx))) {
            return ApplyResult.incompatible("Not a configurable Mekanism machine");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        boolean cardApplied = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        Direction sourceFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_DIR));
        Direction targetFacing = be != null ? getMekanismDirection(be, ctx) : ctx.targetHorizontalFacing().orElse(null);

        // 1. Native IConfigCardAccess capability import (sanitized, zero chat spam)
        if (cardAccess != null && payload.contains(KEY_CARD_DATA, Tag.TAG_COMPOUND) && isCardDataCompatible(cardAccess, payload)) {
            comparedAny = true;
            CompoundTag sanitized = sanitizeConfigCardData(payload.getCompound(KEY_CARD_DATA));
            // When explicit relative side IO is present, let step 2 apply rotated sides cleanly.
            if (be != null && payload.contains(KEY_SIDES) && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
                sanitized.remove("component_config");
            }
            if (!sanitized.isEmpty()
                && invokeSetConfigurationData(cardAccess, ctx.level().registryAccess(), ctx.player(), sanitized)) {
                cardApplied = true;
                modified = true;
            }
        }

        // 2. Apply explicit Side IO (with relative facing transformation)
        if (be != null && payload.contains(KEY_SIDES) && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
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
                        comparedAny = true;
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

        // 3. Apply Auto-Eject
        if (be != null && payload.contains(KEY_EJECT) && ReflectiveBridge.isInstance(be, CLS_SIDE_CONFIG)) {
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
                    comparedAny = true;
                    boolean want = ejectTag.getBoolean(txName);
                    boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(info, "isEjecting").orElse(false), false);
                    if (cur != want) {
                        ReflectiveBridge.invokeAny(info, "setEjecting", want);
                        modified = true;
                    }
                }
            }
        }

        // 4. Apply Redstone Control
        if (be != null && payload.contains(KEY_REDSTONE) && ReflectiveBridge.isInstance(be, CLS_REDSTONE)) {
            Class<?> rcClass = ReflectiveBridge.findClass(CLS_REDSTONE_ENUM).orElse(null);
            Object want = rcClass == null ? null : ReflectiveBridge.findEnumConstant(rcClass, payload.getString(KEY_REDSTONE)).orElse(null);
            if (want != null) {
                boolean supported = ReflectiveBridge.asBoolean(
                    ReflectiveBridge.invokeAny(be, "supportsMode", want).orElse(true), true);
                if (supported) {
                    comparedAny = true;
                    Object cur = ReflectiveBridge.invoke(be, "getControlType").orElse(null);
                    if (cur != want) {
                        ReflectiveBridge.invokeAny(be, "setControlType", want);
                        modified = true;
                    }
                }
            }
        }

        // 5. Apply Dump Mode
        if (be != null && payload.contains(KEY_DUMP_MODE)) {
            if (readDumpMode(be) instanceof Enum<?>) {
                comparedAny = true;
            }
            if (writeDumpMode(be, payload.getString(KEY_DUMP_MODE))) {
                modified = true;
            }
        }

        // Post-process native IConfigCardAccess once all virtual settings are applied
        if (cardApplied) {
            ReflectiveBridge.invoke(cardAccess, "configurationDataSet");
        }

        // 6. Apply Physical Upgrades (strictly via UpgradeSyncHelper + IConsumableProvider)
        if (be != null && payload.contains(KEY_UPGRADES) && supportsUpgrades(be)) {
            comparedAny = true;
            if (options.applyConsumables() && !options.dryRun()) {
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
        }

        if (!comparedAny && !modified && missing.isEmpty()) {
            return ApplyResult.incompatible("Mekanism target has no matching config fields");
        }
        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("Mekanism configuration unchanged");
        }
        if (be != null) {
            ReflectiveBridge.invoke(be, "markForSave");
            ReflectiveBridge.invoke(be, "sendUpdatePacket");
        }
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

    /**
     * Strips disallowed inventory, upgrade, tank, energy, and security keys from Mekanism
     * {@code IConfigCardAccess} NBT payloads.
     */
    public static CompoundTag sanitizeConfigCardData(@Nullable CompoundTag raw) {
        CompoundTag out = new CompoundTag();
        if (raw == null) {
            return out;
        }
        for (String key : raw.getAllKeys()) {
            if (DISALLOWED_CARD_KEYS.contains(key)) {
                continue;
            }
            String lower = key.toLowerCase();
            if (lower.contains("upgrade") || lower.contains("security") || lower.contains("tank")
                || lower.contains("inventory") || lower.equals("owner")) {
                continue;
            }
            Tag val = raw.get(key);
            if (val != null) {
                out.put(key, val.copy());
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static @Nullable Object resolveConfigCardAccess(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        Optional<Object> capObj = ReflectiveBridge.getStaticField(CLS_CAPABILITIES, "CONFIG_CARD");
        if (be != null && capObj.isPresent() && capObj.get() instanceof Capability<?> rawCap) {
            try {
                Capability<Object> cap = (Capability<Object>) rawCap;
                Object found = be.getCapability(cap, ctx.clickedFace()).resolve().orElse(null);
                if (found != null && ReflectiveBridge.isInstance(found, CLS_CONFIG_CARD_ACCESS)) {
                    return found;
                }
            } catch (Throwable ignored) {
            }
        }
        if (be != null && ReflectiveBridge.isInstance(be, CLS_CONFIG_CARD_ACCESS)) {
            return be;
        }
        return null;
    }

    private static @Nullable Object invokeGetConfigurationData(
        Object cardAccess,
        net.minecraft.core.RegistryAccess registries,
        @Nullable Player player
    ) {
        // Mekanism 10.4 (1.20.1) uses getConfigurationData(Player); fall back to 1.21 signature if present.
        Optional<Object> v120 = ReflectiveBridge.invoke(
            cardAccess, "getConfigurationData", new Class<?>[]{Player.class}, player
        );
        if (v120.isPresent()) {
            return v120.get();
        }
        return ReflectiveBridge.invoke(
            cardAccess,
            "getConfigurationData",
            new Class<?>[]{net.minecraft.core.RegistryAccess.class, Player.class},
            registries,
            player
        ).orElse(null);
    }

    private static boolean invokeSetConfigurationData(
        Object cardAccess,
        net.minecraft.core.RegistryAccess registries,
        @Nullable Player player,
        CompoundTag data
    ) {
        // Mekanism 10.4 (1.20.1) uses setConfigurationData(Player, CompoundTag); fall back to 1.21 signature.
        var m120 = ReflectiveBridge.findMethod(cardAccess.getClass(), "setConfigurationData", Player.class, CompoundTag.class);
        if (m120.isPresent()) {
            ReflectiveBridge.invokeMethod(m120.get(), cardAccess, player, data);
            return true;
        }
        var m121 = ReflectiveBridge.findMethod(
            cardAccess.getClass(), "setConfigurationData", net.minecraft.core.RegistryAccess.class, Player.class, CompoundTag.class
        );
        if (m121.isPresent()) {
            ReflectiveBridge.invokeMethod(m121.get(), cardAccess, registries, player, data);
            return true;
        }
        return false;
    }

    private static boolean isCardDataCompatible(Object cardAccess, CompoundTag payload) {
        if (!payload.contains(KEY_CARD_TYPE, Tag.TAG_STRING)) {
            return true;
        }
        ResourceLocation blockId = ResourceLocation.tryParse(payload.getString(KEY_CARD_TYPE));
        if (blockId == null || !BuiltInRegistries.BLOCK.containsKey(blockId)) {
            return false;
        }
        Block sourceBlock = BuiltInRegistries.BLOCK.get(blockId);
        return ReflectiveBridge.asBoolean(
            ReflectiveBridge.invoke(cardAccess, "isConfigurationDataCompatible", new Class<?>[]{Block.class}, sourceBlock).orElse(false),
            false
        );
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
        if (utilsCls != null && upgCls != null) {
            Optional<Method> getItem = ReflectiveBridge.findMethod(utilsCls, "getItem", upgCls);
            if (getItem.isPresent()) {
                Object holderObj = ReflectiveBridge.invokeMethod(getItem.get(), null, upgrade).orElse(null);
                if (holderObj instanceof net.minecraft.world.level.ItemLike itemLike) {
                    Item item = itemLike.asItem();
                    if (item != null) {
                        return BuiltInRegistries.ITEM.getKey(item);
                    }
                }
                if (holderObj instanceof ItemStack stack && !stack.isEmpty()) {
                    return BuiltInRegistries.ITEM.getKey(stack.getItem());
                }
                if (holderObj instanceof Holder<?> holder && holder.value() instanceof Item item) {
                    return BuiltInRegistries.ITEM.getKey(item);
                }
            }
            // Mekanism 10.4.x (1.20.1) UpgradeUtils has getStack(Upgrade) / getStack(Upgrade, int) instead of getItem(Upgrade)
            Object stackObj = findUpgradeStack(upgrade, 1);
            if (stackObj instanceof ItemStack stack && !stack.isEmpty()) {
                return BuiltInRegistries.ITEM.getKey(stack.getItem());
            }
            Optional<Method> getStack1 = ReflectiveBridge.findMethod(utilsCls, "getStack", upgCls);
            if (getStack1.isPresent()) {
                Object singleObj = ReflectiveBridge.invokeMethod(getStack1.get(), null, upgrade).orElse(null);
                if (singleObj instanceof ItemStack stack && !stack.isEmpty()) {
                    return BuiltInRegistries.ITEM.getKey(stack.getItem());
                }
            }
        }
        // Final fallback: mekanism:upgrade_<rawName>
        Object rawName = ReflectiveBridge.invoke(upgrade, "getRawName").orElse(null);
        if (rawName instanceof String s && !s.isEmpty()) {
            ResourceLocation guess = new ResourceLocation("mekanism", "upgrade_" + s);
            if (BuiltInRegistries.ITEM.containsKey(guess)) {
                return guess;
            }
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
