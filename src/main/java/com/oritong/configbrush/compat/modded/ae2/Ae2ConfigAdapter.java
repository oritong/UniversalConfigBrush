package com.oritong.configbrush.compat.modded.ae2;

import com.mojang.serialization.DataResult;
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
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Soft-compat adapter for Applied Energistics 2 1.21.1 and addons inheriting AE2 base classes
 * (ExtendedAE, AdvancedAE, MEGA Cells, MAE2, etc.).
 *
 * <p>Uses {@code IPartHost.selectPartWorld(Vec3)} to accurately target individual cable bus parts
 * without bleeding into the center cable or other faces, exposes tight part-level preview boxes via
 * {@code IPart.getBoxes(IPartCollisionHelper)} rotated to the mounted {@code Direction}, bridges
 * AE2's native Memory Card API for normal configurable blocks/parts, and keeps P2P tunnel payloads
 * isolated for native Memory Card delegation via {@link Ae2P2pMemoryCardBridge}.
 */
public final class Ae2ConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "ae2");
    private static final String UPGRADE_PREFIX = "ae2_card";

    private static final String CLS_AE_BASE_BE = "appeng.blockentity.AEBaseBlockEntity";
    private static final String CLS_AE_BASE_PART = "appeng.parts.AEBasePart";
    private static final String CLS_IPART = "appeng.api.parts.IPart";
    private static final String CLS_ICABLE_PART = "appeng.api.parts.ICablePart";
    private static final String CLS_PART_COLLISION_HELPER = "appeng.api.parts.IPartCollisionHelper";
    private static final String CLS_SETTINGS_FROM = "appeng.util.SettingsFrom";
    private static final String CLS_CONFIGURABLE = "appeng.api.util.IConfigurableObject";
    private static final String CLS_UPGRADEABLE = "appeng.api.upgrades.IUpgradeableObject";
    private static final String CLS_PART_HOST = "appeng.api.parts.IPartHost";
    private static final String CLS_CONFIG_INV_HOST = "appeng.helpers.IConfigInvHost";
    private static final String CLS_PRIORITY_HOST = "appeng.helpers.IPriorityHost";

    private static final String KEY_MEMORY_CARD = "memory_card_nbt";
    private static final String KEY_SETTINGS = "settings";
    private static final String KEY_PRIORITY = "priority";
    private static final String KEY_CONFIG_INV = "config_inv";
    private static final String KEY_UPGRADES = "upgrades";

    /**
     * Resolved AE2 block entity or mounted cable-bus part with its attachment side.
     */
    public record SelectedTarget(Object target, @Nullable Direction partSide, boolean isPart) {
    }

    /**
     * Component IDs stripped from AE2 Memory Card snapshots before saving or importing.
     * Upgrades are handled strictly via {@link UpgradeSyncHelper}, encoded patterns must never
     * be duplicated or spawned, and display metadata/custom names are left untouched.
     */
    public static final Set<String> STRIPPED_MEMORY_CARD_KEYS = Set.of(
        "ae2:exported_upgrades",
        "ae2:exported_patterns",
        "ae2:exported_settings_source",
        "ae2:exported_custom_name",
        "ae2:memory_card_colors",
        "minecraft:custom_name"
    );

    private static final Set<String> AE2_ECOSYSTEM_NAMESPACES = Set.of(
        "ae2",
        "extendedae",
        "advancedae",
        "megacells",
        "appflux",
        "appmek",
        "expatternprovider",
        "ae2wtlib",
        "mae2"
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
        Object target = resolveTarget(ctx);
        return target != null && isConfigurableTarget(target);
    }

    @Override
    public List<AABB> getPreviewBoxes(BrushContext ctx) {
        SelectedTarget selected = resolveSelectedTarget(ctx);
        if (selected == null || !selected.isPart()) {
            return List.of();
        }
        return collectPartBoxes(selected.target(), selected.partSide(), ctx.pos());
    }

    @Override
    public @Nullable Object previewTargetKey(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !ReflectiveBridge.isInstance(be, CLS_PART_HOST)) {
            return ctx.clickedFace();
        }
        SelectedTarget selected = resolveSelectedTarget(ctx);
        if (selected == null) {
            return "cable_bus_none";
        }
        return selected.partSide() != null ? selected.partSide() : "cable_bus_center";
    }

    @Override
    public boolean canCapturePreview(BrushContext ctx) {
        SelectedTarget selected = resolveSelectedTarget(ctx);
        if (selected == null) {
            return false;
        }
        return Ae2P2pMemoryCardBridge.isP2pPart(selected.target())
            || isConfigurableTarget(selected.target());
    }

    @Override
    public String previewTargetLabel(BrushContext ctx) {
        SelectedTarget selected = resolveSelectedTarget(ctx);
        if (selected != null) {
            return selected.isPart()
                ? resolvePartDisplayName(selected.target(), ctx.state())
                : ctx.state().getBlock().getName().getString();
        }
        return IConfigAdapter.super.previewTargetLabel(ctx);
    }

    @Override
    public boolean isCompatibleNamespace(String targetNamespace, String sourceNamespace) {
        if (IConfigAdapter.super.isCompatibleNamespace(targetNamespace, sourceNamespace)) {
            return true;
        }
        return AE2_ECOSYSTEM_NAMESPACES.contains(targetNamespace)
            && AE2_ECOSYSTEM_NAMESPACES.contains(sourceNamespace);
    }

    @Override
    public boolean isCompatibleTarget(BrushContext targetCtx, BrushConfigData data) {
        if (targetCtx == null || data == null || !id().equals(data.adapterId())) {
            return false;
        }
        Object target = resolveTarget(targetCtx);
        if (target == null || !isConfigurableTarget(target)) {
            return false;
        }
        boolean isP2pData = Ae2P2pMemoryCardBridge.isP2pPayload(data);
        boolean isP2pTarget = Ae2P2pMemoryCardBridge.isP2pPart(target);
        if (isP2pData || isP2pTarget) {
            return isP2pData && isP2pTarget;
        }
        if (isCompatibleNamespace(targetCtx.blockId().getNamespace(), data.sourceBlockId().getNamespace())) {
            return true;
        }
        // Allow third-party AE2 addons that implement real AE2 host interfaces.
        return ReflectiveBridge.isInstance(target, CLS_AE_BASE_BE)
            || ReflectiveBridge.isInstance(target, CLS_AE_BASE_PART)
            || ReflectiveBridge.isInstance(target, CLS_CONFIGURABLE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        SelectedTarget selected = resolveSelectedTarget(ctx);
        if (selected == null) {
            return Optional.empty();
        }
        Object target = selected.target();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        // 1. Native AE2 Memory Card export (covers level emitter, push direction,
        //    ExtendedAE/AdvancedAE custom virtual settings, etc.)
        CompoundTag cardTag = exportMemoryCardTag(target, ctx.level().registryAccess());
        if (cardTag != null && !cardTag.isEmpty()) {
            payload.put(KEY_MEMORY_CARD, cardTag);
            summary.put("memory_card", String.valueOf(cardTag.size()));
        }

        // 2. Explicit IConfigManager settings for diff readability and non-AEBase addons
        Map<String, String> settings = readSettings(target);
        if (!settings.isEmpty()) {
            CompoundTag settingsTag = new CompoundTag();
            settings.forEach(settingsTag::putString);
            payload.put(KEY_SETTINGS, settingsTag);
            summary.put("settings", String.valueOf(settings.size()));
        }

        // 3. Priority
        if (ReflectiveBridge.isInstance(target, CLS_PRIORITY_HOST)) {
            int priority = ReflectiveBridge.asInt(ReflectiveBridge.invoke(target, "getPriority").orElse(0), 0);
            payload.putInt(KEY_PRIORITY, priority);
            summary.put("priority", String.valueOf(priority));
        }

        // 4. ConfigInventory / GenericStackInv ghost filter keys (pure virtual)
        CompoundTag configInvTag = writeConfigInv(target, ctx.level().registryAccess());
        if (configInvTag != null && !configInvTag.isEmpty()) {
            payload.put(KEY_CONFIG_INV, configInvTag);
            summary.put("filters", "configured");
        }

        // 5. Physical upgrade cards (always handled outside Memory Card import)
        List<ConsumableRequirement> consumables = List.of();
        if (ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)) {
            Map<ResourceLocation, Integer> upgrades = readUpgrades(target);
            payload.put(KEY_UPGRADES, UpgradeSyncHelper.saveCounts(upgrades));
            if (!upgrades.isEmpty()) {
                consumables = UpgradeSyncHelper.buildRequirements(UPGRADE_PREFIX, upgrades);
                int total = upgrades.values().stream().mapToInt(Integer::intValue).sum();
                summary.put("cards", String.valueOf(total));
            }
        }

        if (payload.isEmpty()) {
            return Optional.empty();
        }
        String displayLabel = selected.isPart()
            ? resolvePartDisplayName(target, ctx.state())
            : ctx.state().getBlock().getName().getString();
        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            displayLabel,
            payload,
            consumables,
            summary
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible AE2 configuration target");
        }
        Object target = resolveTarget(ctx);
        if (target == null) {
            return ConfigDiff.incompatible("Not a configurable AE2 block or cable part");
        }
        if (Ae2P2pMemoryCardBridge.isP2pPayload(data)) {
            return ConfigDiff.compatible(
                List.of(new ConfigDiff.DiffEntry("p2p", "memory_card", "link")),
                "P2P Memory Card ready"
            );
        }

        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        boolean comparedAny = false;

        if (payload.contains(KEY_SETTINGS) && ReflectiveBridge.isInstance(target, CLS_CONFIGURABLE)) {
            Map<String, String> current = readSettings(target);
            CompoundTag desiredTag = payload.getCompound(KEY_SETTINGS);
            for (String key : new TreeSet<>(desiredTag.getAllKeys())) {
                if (!current.containsKey(key)) continue;
                comparedAny = true;
                String want = desiredTag.getString(key);
                String have = current.get(key);
                if (!want.equals(have)) {
                    changes.add(new ConfigDiff.DiffEntry("setting." + key, have, want));
                }
            }
        }

        if (payload.contains(KEY_PRIORITY) && ReflectiveBridge.isInstance(target, CLS_PRIORITY_HOST)) {
            comparedAny = true;
            int cur = ReflectiveBridge.asInt(ReflectiveBridge.invoke(target, "getPriority").orElse(0), 0);
            int want = payload.getInt(KEY_PRIORITY);
            if (cur != want) {
                changes.add(new ConfigDiff.DiffEntry("priority", String.valueOf(cur), String.valueOf(want)));
            }
        }

        if (payload.contains(KEY_CONFIG_INV) && ReflectiveBridge.isInstance(target, CLS_CONFIG_INV_HOST)) {
            CompoundTag curInv = writeConfigInv(target, ctx.level().registryAccess());
            CompoundTag wantInv = payload.getCompound(KEY_CONFIG_INV);
            if (curInv != null) {
                comparedAny = true;
                if (!curInv.equals(wantInv)) {
                    changes.add(new ConfigDiff.DiffEntry("config_filter", "current", "blueprint"));
                }
            }
        }

        if (payload.contains(KEY_MEMORY_CARD, Tag.TAG_COMPOUND) && supportsMemoryCardApi(target)) {
            CompoundTag wantCard = sanitizeMemoryCardTag(payload.getCompound(KEY_MEMORY_CARD));
            CompoundTag curCard = exportMemoryCardTag(target, ctx.level().registryAccess());
            for (String key : new TreeSet<>(wantCard.getAllKeys())) {
                // Skip keys already surfaced cleanly above
                if (key.equals("ae2:exported_settings")
                    || key.equals("ae2:exported_priority")
                    || key.equals("ae2:exported_config_inv")) {
                    continue;
                }
                if (curCard != null && curCard.contains(key)) {
                    comparedAny = true;
                    if (!curCard.get(key).equals(wantCard.get(key))) {
                        String label = key.contains(":") ? key.substring(key.indexOf(':') + 1) : key;
                        changes.add(new ConfigDiff.DiffEntry(label, "current", "blueprint"));
                    }
                } else {
                    String label = key.contains(":") ? key.substring(key.indexOf(':') + 1) : key;
                    changes.add(new ConfigDiff.DiffEntry(label, "unset", "blueprint"));
                    comparedAny = true;
                }
            }
        }

        if (payload.contains(KEY_UPGRADES) && ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)) {
            comparedAny = true;
            Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES));
            Map<ResourceLocation, Integer> current = readUpgrades(target);
            IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
            UpgradeSyncHelper.appendDiffAndMissing(
                UPGRADE_PREFIX,
                "card",
                desired,
                current,
                options.applyConsumables(),
                preview,
                changes,
                missing
            );
        }

        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.incompatible("AE2 target has no matching config fields");
        }
        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("AE2 configuration already matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing AE2 upgrade cards");
        }
        return ConfigDiff.compatible(changes, "AE2 configuration ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible AE2 configuration target");
        }
        Object target = resolveTarget(ctx);
        if (target == null) {
            return ApplyResult.incompatible("Not a configurable AE2 block or cable part");
        }
        if (Ae2P2pMemoryCardBridge.isP2pPayload(data)) {
            return ApplyResult.incompatible("P2P Memory Card must be applied via direct right-click");
        }

        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        // 1. Native AE2 Memory Card import (player = null -> zero chat spam & zero upgrade mutation)
        if (payload.contains(KEY_MEMORY_CARD, Tag.TAG_COMPOUND) && supportsMemoryCardApi(target)) {
            CompoundTag sanitized = sanitizeMemoryCardTag(payload.getCompound(KEY_MEMORY_CARD));
            if (!sanitized.isEmpty()) {
                comparedAny = true;
                if (importMemoryCardTag(target, sanitized, ctx.level().registryAccess())) {
                    modified = true;
                }
            }
        }

        // 2. Fallback/explicit settings (for addons not extending AEBase* or partial blueprints)
        if (payload.contains(KEY_SETTINGS) && ReflectiveBridge.isInstance(target, CLS_CONFIGURABLE)) {
            Object mgr = ReflectiveBridge.invoke(target, "getConfigManager").orElse(null);
            if (mgr != null) {
                Map<String, String> currentSettings = readSettings(target);
                CompoundTag tag = payload.getCompound(KEY_SETTINGS);
                Map<String, String> importMap = new LinkedHashMap<>();
                for (String key : tag.getAllKeys()) {
                    if (currentSettings.containsKey(key)) {
                        importMap.put(key, tag.getString(key));
                    }
                }
                if (!importMap.isEmpty()) {
                    comparedAny = true;
                    if (ReflectiveBridge.asBoolean(ReflectiveBridge.invokeAny(mgr, "importSettings", importMap).orElse(false), false)) {
                        modified = true;
                    }
                }
            }
        }

        // 3. Priority
        if (payload.contains(KEY_PRIORITY) && ReflectiveBridge.isInstance(target, CLS_PRIORITY_HOST)) {
            comparedAny = true;
            int cur = ReflectiveBridge.asInt(ReflectiveBridge.invoke(target, "getPriority").orElse(0), 0);
            int want = payload.getInt(KEY_PRIORITY);
            if (cur != want) {
                ReflectiveBridge.invokeAny(target, "setPriority", want);
                modified = true;
            }
        }

        // 4. ConfigInventory ghost filters (pure virtual)
        if (payload.contains(KEY_CONFIG_INV) && ReflectiveBridge.isInstance(target, CLS_CONFIG_INV_HOST)) {
            comparedAny = true;
            if (readConfigInv(target, payload.getCompound(KEY_CONFIG_INV), ctx.level().registryAccess())) {
                modified = true;
            }
        }

        // 5. Physical upgrade cards (anti-dupe, real delta accounting)
        if (payload.contains(KEY_UPGRADES) && ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)) {
            Object upgradeInv = ReflectiveBridge.invoke(target, "getUpgrades").orElse(null);
            if (upgradeInv != null) {
                comparedAny = true;
                if (options.applyConsumables() && !options.dryRun()) {
                    Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(payload.getCompound(KEY_UPGRADES));
                    Map<ResourceLocation, Integer> current = readUpgrades(target);
                    boolean cardChanged = UpgradeSyncHelper.syncUpgrades(
                        UPGRADE_PREFIX,
                        desired,
                        current,
                        consumables,
                        (itemId, stack) -> insertCard(upgradeInv, stack),
                        (itemId, maxCount) -> extractCard(upgradeInv, itemId, maxCount),
                        missing
                    );
                    if (cardChanged) {
                        modified = true;
                    }
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) {
            return ApplyResult.incompatible("AE2 target has no matching config fields");
        }
        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("AE2 configuration unchanged");
        }
        saveAe2Target(ctx, target);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied AE2 config (missing cards)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied AE2 configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        Object target = resolveTarget(ctx);
        if (target == null || !ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)) {
            return List.of();
        }
        Object upgradeInv = ReflectiveBridge.invoke(target, "getUpgrades").orElse(null);
        if (upgradeInv == null) {
            return List.of();
        }
        List<ItemStack> extracted = UpgradeSyncHelper.extractForUndo(
            UPGRADE_PREFIX,
            deltas,
            (itemId, maxCount) -> extractCard(upgradeInv, itemId, maxCount)
        );
        if (!extracted.isEmpty()) {
            saveAe2Target(ctx, target);
        }
        return extracted;
    }

    /**
     * Strips upgrade, pattern, and display-only keys from an encoded AE2 Memory Card tag.
     */
    public static CompoundTag sanitizeMemoryCardTag(@Nullable CompoundTag raw) {
        CompoundTag out = new CompoundTag();
        if (raw == null) {
            return out;
        }
        for (String key : raw.getAllKeys()) {
            if (STRIPPED_MEMORY_CARD_KEYS.contains(key)) {
                continue;
            }
            // Extra defense against addon pattern/upgrade/inventory component keys
            String lower = key.toLowerCase();
            if (lower.contains("exported_upgrade") || lower.contains("exported_pattern")) {
                continue;
            }
            Tag val = raw.get(key);
            if (val != null) {
                out.put(key, val.copy());
            }
        }
        return out;
    }

    public static @Nullable SelectedTarget resolveSelectedTarget(BrushContext ctx) {
        return resolveSelectedTarget(ctx.level(), ctx.pos(), ctx.clickedFace(), ctx.hitLocation());
    }

    public static @Nullable SelectedTarget resolveSelectedTarget(
        Level level,
        BlockPos pos,
        @Nullable Direction clickedFace,
        @Nullable Vec3 hitLocation
    ) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) {
            return null;
        }
        if (ReflectiveBridge.isInstance(be, CLS_PART_HOST)) {
            if (hitLocation != null) {
                Object selected = ReflectiveBridge.invoke(
                    be,
                    "selectPartWorld",
                    new Class<?>[]{Vec3.class},
                    hitLocation
                ).orElse(null);
                if (selected != null) {
                    Object part = ReflectiveBridge.getField(selected, "part").orElse(null);
                    Object sideObj = ReflectiveBridge.getField(selected, "side").orElse(null);
                    Direction side = sideObj instanceof Direction dir ? dir : null;
                    if (part != null && side != null && !isPlainCable(part) && isConfigurableTarget(part)) {
                        return new SelectedTarget(part, side, true);
                    }
                    return null;
                }
            }
            if (clickedFace != null) {
                Object part = ReflectiveBridge.invoke(
                    be,
                    "getPart",
                    new Class<?>[]{Direction.class},
                    clickedFace
                ).orElse(null);
                if (part != null && !isPlainCable(part) && isConfigurableTarget(part)) {
                    return new SelectedTarget(part, clickedFace, true);
                }
            }
            return null;
        }
        return isConfigurableTarget(be) ? new SelectedTarget(be, clickedFace, false) : null;
    }

    /**
     * Collects the world-space selection bounding box for an AE2 {@code IPart} via
     * {@code IPart.getBoxes(IPartCollisionHelper)}, rotating AE2's local {@code +Z} part
     * coordinates to the part's mounted {@link Direction}. Merges sub-boxes into one tight
     * union box so translucent fills never Z-fight on internal seams.
     */
    public static List<AABB> collectPartBoxes(@Nullable Object part, @Nullable Direction partSide, BlockPos pos) {
        if (part == null || !ReflectiveBridge.isInstance(part, CLS_IPART)) {
            return List.of();
        }
        Class<?> helperInterface = ReflectiveBridge.findClass(CLS_PART_COLLISION_HELPER).orElse(null);
        if (helperInterface == null || !helperInterface.isInterface()) {
            return List.of();
        }
        Optional<Method> getBoxesMethod = ReflectiveBridge.findMethod(part.getClass(), "getBoxes", helperInterface);
        if (getBoxesMethod.isEmpty()) {
            return List.of();
        }

        double[] bounds = {
            Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY
        };
        boolean[] hasAny = {false};

        Object proxy = Proxy.newProxyInstance(
            helperInterface.getClassLoader(),
            new Class<?>[]{helperInterface},
            (p, method, args) -> {
                String name = method.getName();
                if ("addBox".equals(name) && args != null && args.length == 6) {
                    double minX = ((Number) args[0]).doubleValue();
                    double minY = ((Number) args[1]).doubleValue();
                    double minZ = ((Number) args[2]).doubleValue();
                    double maxX = ((Number) args[3]).doubleValue();
                    double maxY = ((Number) args[4]).doubleValue();
                    double maxZ = ((Number) args[5]).doubleValue();
                    if (maxX > minX && maxY > minY && maxZ > minZ) {
                        AABB worldBox = rotateLocalPartBox(minX, minY, minZ, maxX, maxY, maxZ, partSide, pos);
                        bounds[0] = Math.min(bounds[0], worldBox.minX);
                        bounds[1] = Math.min(bounds[1], worldBox.minY);
                        bounds[2] = Math.min(bounds[2], worldBox.minZ);
                        bounds[3] = Math.max(bounds[3], worldBox.maxX);
                        bounds[4] = Math.max(bounds[4], worldBox.maxY);
                        bounds[5] = Math.max(bounds[5], worldBox.maxZ);
                        hasAny[0] = true;
                    }
                    return null;
                }
                if ("getWorldX".equals(name)) return pos.getX();
                if ("getWorldY".equals(name)) return pos.getY();
                if ("getWorldZ".equals(name)) return pos.getZ();
                if ("isBBCollision".equals(name)) return Boolean.FALSE;
                Class<?> rt = method.getReturnType();
                if (rt == boolean.class) return Boolean.FALSE;
                if (rt == int.class) return 0;
                if (rt == double.class) return 0.0D;
                if (rt == float.class) return 0.0F;
                return null;
            }
        );

        ReflectiveBridge.invokeMethod(getBoxesMethod.get(), part, proxy);
        if (!hasAny[0]) {
            return List.of();
        }
        return List.of(new AABB(bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]));
    }

    /**
     * Converts an AE2 part-local pixel box ({@code 0..16}, facing {@code +Z}) into a world-space
     * {@link AABB} oriented toward {@code partSide}.
     */
    public static AABB rotateLocalPartBox(
        double minX,
        double minY,
        double minZ,
        double maxX,
        double maxY,
        double maxZ,
        @Nullable Direction partSide,
        BlockPos pos
    ) {
        Direction side = partSide == null ? Direction.SOUTH : partSide;
        double x1, y1, z1, x2, y2, z2;
        switch (side) {
            case NORTH -> {
                x1 = 16.0D - maxX; x2 = 16.0D - minX;
                y1 = minY;         y2 = maxY;
                z1 = 16.0D - maxZ; z2 = 16.0D - minZ;
            }
            case EAST -> {
                x1 = minZ;         x2 = maxZ;
                y1 = minY;         y2 = maxY;
                z1 = 16.0D - maxX; z2 = 16.0D - minX;
            }
            case WEST -> {
                x1 = 16.0D - maxZ; x2 = 16.0D - minZ;
                y1 = minY;         y2 = maxY;
                z1 = minX;         z2 = maxX;
            }
            case UP -> {
                x1 = minX;         x2 = maxX;
                y1 = minZ;         y2 = maxZ;
                z1 = 16.0D - maxY; z2 = 16.0D - minY;
            }
            case DOWN -> {
                x1 = minX;         x2 = maxX;
                y1 = 16.0D - maxZ; y2 = 16.0D - minZ;
                z1 = minY;         z2 = maxY;
            }
            case SOUTH -> {
                x1 = minX; x2 = maxX;
                y1 = minY; y2 = maxY;
                z1 = minZ; z2 = maxZ;
            }
            default -> {
                x1 = minX; x2 = maxX;
                y1 = minY; y2 = maxY;
                z1 = minZ; z2 = maxZ;
            }
        }
        return new AABB(
            pos.getX() + x1 / 16.0D,
            pos.getY() + y1 / 16.0D,
            pos.getZ() + z1 / 16.0D,
            pos.getX() + x2 / 16.0D,
            pos.getY() + y2 / 16.0D,
            pos.getZ() + z2 / 16.0D
        );
    }

    public static String resolvePartDisplayName(Object part, BlockState fallbackState) {
        Object partItem = ReflectiveBridge.invoke(part, "getPartItem").orElse(null);
        if (partItem instanceof ItemLike itemLike) {
            Item item = itemLike.asItem();
            String desc = item.getDescription().getString();
            if (!desc.isEmpty()) {
                return desc;
            }
        }
        return fallbackState.getBlock().getName().getString();
    }

    private static @Nullable Object resolveTarget(BrushContext ctx) {
        SelectedTarget selected = resolveSelectedTarget(ctx);
        return selected == null ? null : selected.target();
    }

    private static boolean isPlainCable(Object part) {
        return ReflectiveBridge.isInstance(part, CLS_ICABLE_PART);
    }

    private static boolean supportsMemoryCardApi(Object obj) {
        return ReflectiveBridge.isInstance(obj, CLS_AE_BASE_BE)
            || ReflectiveBridge.isInstance(obj, CLS_AE_BASE_PART);
    }

    private static boolean isConfigurableTarget(Object obj) {
        return supportsMemoryCardApi(obj)
            || ReflectiveBridge.isInstance(obj, CLS_CONFIGURABLE)
            || ReflectiveBridge.isInstance(obj, CLS_UPGRADEABLE)
            || ReflectiveBridge.isInstance(obj, CLS_CONFIG_INV_HOST);
    }

    private static @Nullable CompoundTag exportMemoryCardTag(Object target, HolderLookup.Provider registries) {
        if (!supportsMemoryCardApi(target)) {
            return null;
        }
        Class<?> sfClass = ReflectiveBridge.findClass(CLS_SETTINGS_FROM).orElse(null);
        Object memoryCardMode = sfClass == null ? null : ReflectiveBridge.findEnumConstant(sfClass, "MEMORY_CARD").orElse(null);
        if (memoryCardMode == null) {
            return null;
        }
        Object mapObj;
        if (ReflectiveBridge.isInstance(target, CLS_AE_BASE_PART)) {
            mapObj = ReflectiveBridge.invoke(target, "exportSettings", new Class<?>[]{sfClass}, memoryCardMode).orElse(null);
        } else {
            mapObj = ReflectiveBridge.invoke(
                target,
                "exportSettings",
                new Class<?>[]{sfClass, Player.class},
                memoryCardMode,
                null
            ).orElse(null);
        }
        if (!(mapObj instanceof DataComponentMap componentMap) || componentMap.isEmpty()) {
            return null;
        }
        RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, registries);
        DataResult<Tag> encoded = DataComponentMap.CODEC.encodeStart(ops, componentMap);
        Optional<Tag> tagOpt = encoded.result();
        if (tagOpt.isEmpty() || !(tagOpt.get() instanceof CompoundTag compound)) {
            return null;
        }
        return sanitizeMemoryCardTag(compound);
    }

    private static boolean importMemoryCardTag(Object target, CompoundTag sanitizedTag, HolderLookup.Provider registries) {
        Class<?> sfClass = ReflectiveBridge.findClass(CLS_SETTINGS_FROM).orElse(null);
        Object memoryCardMode = sfClass == null ? null : ReflectiveBridge.findEnumConstant(sfClass, "MEMORY_CARD").orElse(null);
        if (memoryCardMode == null) {
            return false;
        }
        RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, registries);
        DataResult<DataComponentMap> parsed = DataComponentMap.CODEC.parse(ops, sanitizedTag);
        Optional<DataComponentMap> mapOpt = parsed.result();
        if (mapOpt.isEmpty() || mapOpt.get().isEmpty()) {
            return false;
        }
        CompoundTag before = exportMemoryCardTag(target, registries);
        // Always pass player = null: prevents chat notifications and skips AE2's internal restoreUpgrades.
        Optional<Object> mOpt = ReflectiveBridge.findMethod(
            target.getClass(),
            "importSettings",
            sfClass,
            DataComponentMap.class,
            Player.class
        ).map(m -> {
            ReflectiveBridge.invokeMethod(m, target, memoryCardMode, mapOpt.get(), null);
            return Boolean.TRUE;
        });
        if (mOpt.isEmpty()) {
            return false;
        }
        CompoundTag after = exportMemoryCardTag(target, registries);
        return before == null ? after != null && !after.isEmpty() : !before.equals(after);
    }

    private static Map<String, String> readSettings(Object target) {
        Map<String, String> out = new LinkedHashMap<>();
        if (!ReflectiveBridge.isInstance(target, CLS_CONFIGURABLE)) {
            return out;
        }
        Object mgr = ReflectiveBridge.invoke(target, "getConfigManager").orElse(null);
        if (mgr == null) {
            return out;
        }
        Object exported = ReflectiveBridge.invoke(mgr, "exportSettings").orElse(null);
        if (exported instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String k && entry.getValue() instanceof String v) {
                    out.put(k, v);
                }
            }
        }
        return out;
    }

    private static @Nullable CompoundTag writeConfigInv(Object target, HolderLookup.Provider registries) {
        if (!ReflectiveBridge.isInstance(target, CLS_CONFIG_INV_HOST)) {
            return null;
        }
        Object configInv = ReflectiveBridge.invoke(target, "getConfig").orElse(null);
        if (configInv == null) {
            return null;
        }
        CompoundTag wrapper = new CompoundTag();
        ReflectiveBridge.invoke(
            configInv,
            "writeToChildTag",
            new Class<?>[]{CompoundTag.class, String.class, HolderLookup.Provider.class},
            wrapper,
            "config",
            registries
        );
        return wrapper.contains("config", Tag.TAG_COMPOUND) || wrapper.contains("config", Tag.TAG_LIST) ? wrapper : new CompoundTag();
    }

    private static boolean readConfigInv(Object target, CompoundTag wrapper, HolderLookup.Provider registries) {
        if (!ReflectiveBridge.isInstance(target, CLS_CONFIG_INV_HOST)) {
            return false;
        }
        Object configInv = ReflectiveBridge.invoke(target, "getConfig").orElse(null);
        if (configInv == null) {
            return false;
        }
        CompoundTag before = writeConfigInv(target, registries);
        ReflectiveBridge.invoke(
            configInv,
            "readFromChildTag",
            new Class<?>[]{CompoundTag.class, String.class, HolderLookup.Provider.class},
            wrapper,
            "config",
            registries
        );
        CompoundTag after = writeConfigInv(target, registries);
        return before == null ? after != null : !before.equals(after);
    }

    private static Map<ResourceLocation, Integer> readUpgrades(Object target) {
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        if (!ReflectiveBridge.isInstance(target, CLS_UPGRADEABLE)) {
            return counts;
        }
        Object inv = ReflectiveBridge.invoke(target, "getUpgrades").orElse(null);
        if (inv == null) {
            return counts;
        }
        int size = ReflectiveBridge.asInt(ReflectiveBridge.invoke(inv, "size").orElse(0), 0);
        for (int i = 0; i < size; i++) {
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

    private static int insertCard(Object upgradeInv, ItemStack stack) {
        if (stack.isEmpty()) {
            return 0;
        }
        int original = stack.getCount();
        int remaining = original;
        int size = ReflectiveBridge.asInt(ReflectiveBridge.invoke(upgradeInv, "size").orElse(0), 0);
        for (int i = 0; i < size && remaining > 0; i++) {
            Object existingObj = ReflectiveBridge.invokeAny(upgradeInv, "getStackInSlot", i).orElse(null);
            if (!(existingObj instanceof ItemStack existing) || !existing.isEmpty()) {
                continue;
            }
            ItemStack single = stack.copyWithCount(1);
            boolean valid = ReflectiveBridge.asBoolean(
                ReflectiveBridge.invokeAny(upgradeInv, "isItemValid", i, single).orElse(false), false);
            if (!valid) {
                continue;
            }
            ReflectiveBridge.invokeAny(upgradeInv, "setItemDirect", i, single);
            remaining--;
        }
        return original - remaining;
    }

    private static ItemStack extractCard(Object upgradeInv, ResourceLocation itemId, int maxCount) {
        if (maxCount <= 0) {
            return ItemStack.EMPTY;
        }
        int size = ReflectiveBridge.asInt(ReflectiveBridge.invoke(upgradeInv, "size").orElse(0), 0);
        ItemStack accumulator = ItemStack.EMPTY;
        int needed = maxCount;
        for (int i = 0; i < size && needed > 0; i++) {
            Object stackObj = ReflectiveBridge.invokeAny(upgradeInv, "getStackInSlot", i).orElse(null);
            if (!(stackObj instanceof ItemStack stack) || stack.isEmpty()) {
                continue;
            }
            if (!itemId.equals(ReflectiveBridge.itemId(stack))) {
                continue;
            }
            int take = Math.min(needed, stack.getCount());
            ItemStack removed = stack.copyWithCount(take);
            if (take >= stack.getCount()) {
                ReflectiveBridge.invokeAny(upgradeInv, "setItemDirect", i, ItemStack.EMPTY);
            } else {
                ReflectiveBridge.invokeAny(upgradeInv, "setItemDirect", i, stack.copyWithCount(stack.getCount() - take));
            }
            if (accumulator.isEmpty()) {
                accumulator = removed;
            } else {
                accumulator.grow(removed.getCount());
            }
            needed -= take;
        }
        return accumulator;
    }

    private void saveAe2Target(BrushContext ctx, Object target) {
        ReflectiveBridge.invoke(target, "saveChanges");
        if (ctx.blockEntity() != null && ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_PART_HOST)) {
            ReflectiveBridge.invoke(ctx.blockEntity(), "markForUpdate");
        }
        markDirtyAndSync(ctx);
    }
}
