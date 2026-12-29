package com.oritong.configbrush.compat.modded.commonlib;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Common library base adapter for Titanium 1.21 ({@code com.hrznstudio.titanium}).
 *
 * <p>Bridges the verified Titanium 1.21 component model on {@code ActiveTile}, {@code BasicTile},
 * and {@code IFacingComponentHarness}:
 * <ul>
 *   <li>{@code getMultiInventoryComponent().getInventoryHandlers()} &rarr; {@code IFacingComponent}
 *       ({@code getFacingModes()} mapping {@code FacingUtil.Sideness} to {@code FaceMode})</li>
 *   <li>{@code getMultiTankComponent().getTanks()} &rarr; {@code IFacingComponent}</li>
 *   <li>{@code getMultiFilterComponent().getFilters()} &rarr; {@code IFilter} NBT serialization</li>
 *   <li>Optional {@code redstoneManager} ({@code RedstoneManager.serializeNBT / deserializeNBT})</li>
 * </ul>
 *
 * <p>Runs at {@link IConfigAdapter#PRIORITY_COMMON_LIB} (500) so dedicated adapters such as
 * {@code IndustrialForegoingAdapter} and {@code FunctionalStorageAdapter} take precedence.
 */
public final class TitaniumBaseAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "titanium_base");

    public static final String CLS_BASIC_TILE = "com.hrznstudio.titanium.block.tile.BasicTile";
    public static final String CLS_ACTIVE_TILE = "com.hrznstudio.titanium.block.tile.ActiveTile";
    public static final String CLS_FACING_HARNESS = "com.hrznstudio.titanium.component.sideness.IFacingComponentHarness";
    public static final String CLS_FACING_COMPONENT = "com.hrznstudio.titanium.component.sideness.IFacingComponent";
    public static final String CLS_FACE_MODE = "com.hrznstudio.titanium.component.sideness.IFacingComponent$FaceMode";
    public static final String CLS_SIDENESS = "com.hrznstudio.titanium.util.FacingUtil$Sideness";

    private static final String KEY_SOURCE_FACING = "source_facing";
    private static final String KEY_SIDE_INV = "side_inventory";
    private static final String KEY_SIDE_TANK = "side_tank";
    private static final String KEY_FILTERS = "filters";
    private static final String KEY_REDSTONE = "redstone_manager";
    private static final String AUGMENT_COMPONENT_NAME = "augments";

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return PRIORITY_COMMON_LIB;
    }

    @Override
    public boolean supports(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return false;
        }
        return ReflectiveBridge.isInstance(be, CLS_ACTIVE_TILE)
            || ReflectiveBridge.isInstance(be, CLS_BASIC_TILE)
            || ReflectiveBridge.isInstance(be, CLS_FACING_HARNESS);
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

        CompoundTag invSides = readComponentSides(be, "getMultiInventoryComponent", "getInventoryHandlers", true);
        if (!invSides.isEmpty()) {
            payload.put(KEY_SIDE_INV, invSides);
            summary.put("inv_sides", String.valueOf(invSides.size()));
        }

        CompoundTag tankSides = readComponentSides(be, "getMultiTankComponent", "getTanks", false);
        if (!tankSides.isEmpty()) {
            payload.put(KEY_SIDE_TANK, tankSides);
            summary.put("tank_sides", String.valueOf(tankSides.size()));
        }

        CompoundTag filters = readFilters(be, ctx.level().registryAccess());
        if (!filters.isEmpty()) {
            payload.put(KEY_FILTERS, filters);
            summary.put("filters", String.valueOf(filters.size()));
        }

        CompoundTag redstone = readRedstoneManager(be, ctx.level().registryAccess());
        if (!redstone.isEmpty()) {
            payload.put(KEY_REDSTONE, redstone);
            String action = redstone.getString("Name");
            if (!action.isEmpty()) {
                summary.put("redstone", action);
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
            List.of(),
            summary
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Titanium configuration target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a Titanium-based block");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = resolveFacing(be, ctx);

        if (payload.contains(KEY_SIDE_INV, Tag.TAG_COMPOUND)) {
            comparedAny |= appendSideDiffs(
                "item",
                payload.getCompound(KEY_SIDE_INV),
                readComponentSides(be, "getMultiInventoryComponent", "getInventoryHandlers", true),
                srcFacing, tgtFacing, options.relativeFacing(), changes
            );
        }

        if (payload.contains(KEY_SIDE_TANK, Tag.TAG_COMPOUND)) {
            comparedAny |= appendSideDiffs(
                "fluid",
                payload.getCompound(KEY_SIDE_TANK),
                readComponentSides(be, "getMultiTankComponent", "getTanks", false),
                srcFacing, tgtFacing, options.relativeFacing(), changes
            );
        }

        if (payload.contains(KEY_FILTERS, Tag.TAG_COMPOUND)) {
            CompoundTag want = payload.getCompound(KEY_FILTERS);
            CompoundTag cur = readFilters(be, ctx.level().registryAccess());
            for (String name : want.getAllKeys()) {
                if (!cur.contains(name, Tag.TAG_COMPOUND)) {
                    continue;
                }
                comparedAny = true;
                if (!cur.getCompound(name).equals(want.getCompound(name))) {
                    changes.add(new ConfigDiff.DiffEntry("filter." + name, "current", "blueprint"));
                }
            }
        }

        if (payload.contains(KEY_REDSTONE, Tag.TAG_COMPOUND)) {
            CompoundTag want = payload.getCompound(KEY_REDSTONE);
            CompoundTag cur = readRedstoneManager(be, ctx.level().registryAccess());
            if (!cur.isEmpty()) {
                comparedAny = true;
                String wantAction = want.getString("Name");
                String curAction = cur.getString("Name");
                if (!wantAction.isEmpty() && !wantAction.equals(curAction)) {
                    changes.add(new ConfigDiff.DiffEntry("redstone", curAction, wantAction));
                }
            }
        }

        if (!comparedAny) {
            return ConfigDiff.incompatible("Titanium target has no matching config fields");
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Titanium config matches");
        }
        return ConfigDiff.compatible(changes, "Titanium config ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Titanium configuration target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a Titanium-based block");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = resolveFacing(be, ctx);

        if (payload.contains(KEY_SIDE_INV, Tag.TAG_COMPOUND)) {
            CompoundTag curInv = readComponentSides(be, "getMultiInventoryComponent", "getInventoryHandlers", true);
            if (hasCommonHandler(curInv, payload.getCompound(KEY_SIDE_INV))) {
                comparedAny = true;
            }
            modified |= writeComponentSides(
                be, "getMultiInventoryComponent", "getInventoryHandlers",
                payload.getCompound(KEY_SIDE_INV), srcFacing, tgtFacing, options.relativeFacing(), true
            );
        }

        if (payload.contains(KEY_SIDE_TANK, Tag.TAG_COMPOUND)) {
            CompoundTag curTank = readComponentSides(be, "getMultiTankComponent", "getTanks", false);
            if (hasCommonHandler(curTank, payload.getCompound(KEY_SIDE_TANK))) {
                comparedAny = true;
            }
            modified |= writeComponentSides(
                be, "getMultiTankComponent", "getTanks",
                payload.getCompound(KEY_SIDE_TANK), srcFacing, tgtFacing, options.relativeFacing(), false
            );
        }

        if (payload.contains(KEY_FILTERS, Tag.TAG_COMPOUND)) {
            CompoundTag curFilters = readFilters(be, ctx.level().registryAccess());
            if (hasCommonHandler(curFilters, payload.getCompound(KEY_FILTERS))) {
                comparedAny = true;
            }
            modified |= writeFilters(be, payload.getCompound(KEY_FILTERS), ctx.level().registryAccess());
        }

        if (payload.contains(KEY_REDSTONE, Tag.TAG_COMPOUND)) {
            if (!readRedstoneManager(be, ctx.level().registryAccess()).isEmpty()) {
                comparedAny = true;
            }
            modified |= writeRedstoneManager(be, payload.getCompound(KEY_REDSTONE), ctx.level().registryAccess());
        }

        if (!comparedAny && !modified) {
            return ApplyResult.incompatible("Titanium target has no matching config fields");
        }
        if (!modified) {
            return ApplyResult.noChange("Titanium config unchanged");
        }
        syncTitaniumTile(be, ctx);
        return ApplyResult.success(previous, "Applied Titanium-based configuration");
    }

    /**
     * Resolves a Titanium block's facing via {@code ActiveTile#getFacingDirection()} with fallback
     * to block state horizontal facing.
     */
    @Nullable
    public static Direction resolveFacing(BlockEntity be, BrushContext ctx) {
        Object dir = ReflectiveBridge.invoke(be, "getFacingDirection").orElse(null);
        if (dir instanceof Direction d) {
            return d;
        }
        return ctx.targetHorizontalFacing().orElse(null);
    }

    /**
     * Remaps a Titanium {@code FacingUtil.Sideness} constant name between two machines.
     *
     * <p>In Titanium, {@code Sideness} ({@code FRONT, BACK, LEFT, RIGHT, TOP, BOTTOM}) is already
     * machine-relative:
     * <ul>
     *   <li>When {@code relativeFacing} is {@code true}, the sideness name is preserved as-is.</li>
     *   <li>When {@code relativeFacing} is {@code false}, it is converted to a world {@link Direction}
     *       using {@code srcFacing} and back to {@code Sideness} using {@code tgtFacing} (matching
     *       the exact inverse of Titanium's {@code FacingUtil.getFacingRelative}).</li>
     * </ul>
     */
    public static String remapSidenessName(
        String sidenessName,
        @Nullable Direction srcFacing,
        @Nullable Direction tgtFacing,
        boolean relativeFacing
    ) {
        if (relativeFacing
            || srcFacing == null
            || tgtFacing == null
            || srcFacing.getAxis().isVertical()
            || tgtFacing.getAxis().isVertical()
            || srcFacing == tgtFacing) {
            return sidenessName;
        }
        Direction world = sidenessToWorld(sidenessName, srcFacing);
        if (world == null) {
            return sidenessName;
        }
        return worldToSideness(world, tgtFacing);
    }

    @Nullable
    public static Direction sidenessToWorld(String sidenessName, Direction machineFacing) {
        return switch (sidenessName) {
            case "TOP" -> Direction.UP;
            case "BOTTOM" -> Direction.DOWN;
            case "FRONT" -> machineFacing;
            case "BACK" -> machineFacing.getOpposite();
            case "LEFT" -> machineFacing.getClockWise();
            case "RIGHT" -> machineFacing.getCounterClockWise();
            default -> null;
        };
    }

    public static String worldToSideness(Direction worldDir, Direction machineFacing) {
        if (worldDir == Direction.UP) return "TOP";
        if (worldDir == Direction.DOWN) return "BOTTOM";
        if (worldDir == machineFacing) return "FRONT";
        if (worldDir == machineFacing.getOpposite()) return "BACK";
        if (worldDir == machineFacing.getClockWise()) return "LEFT";
        if (worldDir == machineFacing.getCounterClockWise()) return "RIGHT";
        return "BOTTOM";
    }

    public static CompoundTag remapSidesTag(
        CompoundTag sourceSides,
        @Nullable Direction srcFacing,
        @Nullable Direction tgtFacing,
        boolean relativeFacing
    ) {
        if (relativeFacing || srcFacing == null || tgtFacing == null || srcFacing == tgtFacing) {
            return sourceSides.copy();
        }
        CompoundTag out = new CompoundTag();
        for (String handlerName : sourceSides.getAllKeys()) {
            if (!sourceSides.contains(handlerName, Tag.TAG_COMPOUND)) {
                continue;
            }
            CompoundTag srcMap = sourceSides.getCompound(handlerName);
            CompoundTag mappedMap = new CompoundTag();
            for (String sideName : srcMap.getAllKeys()) {
                String targetSide = remapSidenessName(sideName, srcFacing, tgtFacing, false);
                mappedMap.putString(targetSide, srcMap.getString(sideName));
            }
            out.put(handlerName, mappedMap);
        }
        return out;
    }

    public static CompoundTag readComponentSides(
        BlockEntity be,
        String multiGetter,
        String listGetter,
        boolean skipAugments
    ) {
        CompoundTag out = new CompoundTag();
        Object multi = ReflectiveBridge.invoke(be, multiGetter).orElse(null);
        if (multi == null) {
            return out;
        }
        Object listObj = ReflectiveBridge.invoke(multi, listGetter).orElse(null);
        if (!(listObj instanceof Collection<?> components)) {
            return out;
        }
        for (Object component : components) {
            if (component == null || !ReflectiveBridge.isInstance(component, CLS_FACING_COMPONENT)) {
                continue;
            }
            Object nameObj = ReflectiveBridge.invoke(component, "getName").orElse(null);
            if (!(nameObj instanceof String name) || name.isEmpty()) {
                continue;
            }
            if (skipAugments && AUGMENT_COMPONENT_NAME.equalsIgnoreCase(name)) {
                continue;
            }
            Object modesObj = ReflectiveBridge.invoke(component, "getFacingModes").orElse(null);
            if (!(modesObj instanceof Map<?, ?> modes) || modes.isEmpty()) {
                continue;
            }
            CompoundTag sideTag = new CompoundTag();
            for (Map.Entry<?, ?> entry : modes.entrySet()) {
                if (entry.getKey() instanceof Enum<?> sideEnum && entry.getValue() instanceof Enum<?> modeEnum) {
                    sideTag.putString(sideEnum.name(), modeEnum.name());
                }
            }
            if (!sideTag.isEmpty()) {
                out.put(name, sideTag);
            }
        }
        return out;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean writeComponentSides(
        BlockEntity be,
        String multiGetter,
        String listGetter,
        CompoundTag wantSides,
        @Nullable Direction srcFacing,
        @Nullable Direction tgtFacing,
        boolean relativeFacing,
        boolean skipAugments
    ) {
        Object multi = ReflectiveBridge.invoke(be, multiGetter).orElse(null);
        if (multi == null) {
            return false;
        }
        Object listObj = ReflectiveBridge.invoke(multi, listGetter).orElse(null);
        if (!(listObj instanceof Collection<?> components)) {
            return false;
        }
        boolean changed = false;
        for (Object component : components) {
            if (component == null || !ReflectiveBridge.isInstance(component, CLS_FACING_COMPONENT)) {
                continue;
            }
            Object nameObj = ReflectiveBridge.invoke(component, "getName").orElse(null);
            if (!(nameObj instanceof String name) || !wantSides.contains(name, Tag.TAG_COMPOUND)) {
                continue;
            }
            if (skipAugments && AUGMENT_COMPONENT_NAME.equalsIgnoreCase(name)) {
                continue;
            }
            Object modesObj = ReflectiveBridge.invoke(component, "getFacingModes").orElse(null);
            if (!(modesObj instanceof Map rawModes)) {
                continue;
            }
            Class<?> sidenessClass = ReflectiveBridge.findClass(CLS_SIDENESS).orElse(null);
            Class<?> faceModeClass = ReflectiveBridge.findClass(CLS_FACE_MODE).orElse(null);
            if (sidenessClass == null || faceModeClass == null) {
                continue;
            }
            CompoundTag srcMap = wantSides.getCompound(name);
            for (String sideName : srcMap.getAllKeys()) {
                String targetSideName = remapSidenessName(sideName, srcFacing, tgtFacing, relativeFacing);
                Object sideConst = ReflectiveBridge.findEnumConstant(sidenessClass, targetSideName).orElse(null);
                Object modeConst = ReflectiveBridge.findEnumConstant(faceModeClass, srcMap.getString(sideName)).orElse(null);
                if (sideConst == null || modeConst == null) {
                    continue;
                }
                Object current = rawModes.get(sideConst);
                if (current != modeConst) {
                    rawModes.put(sideConst, modeConst);
                    changed = true;
                }
            }
        }
        if (changed) {
            rebuildMultiCapabilities(multi);
        }
        return changed;
    }

    public static boolean appendSideDiffs(
        String labelPrefix,
        CompoundTag wantSides,
        CompoundTag curSides,
        @Nullable Direction srcFacing,
        @Nullable Direction tgtFacing,
        boolean relativeFacing,
        List<ConfigDiff.DiffEntry> changes
    ) {
        boolean comparedAny = false;
        for (String handlerName : wantSides.getAllKeys()) {
            if (!curSides.contains(handlerName, Tag.TAG_COMPOUND)) {
                continue;
            }
            CompoundTag wantMap = wantSides.getCompound(handlerName);
            CompoundTag curMap = curSides.getCompound(handlerName);
            for (String sideName : wantMap.getAllKeys()) {
                String targetSide = remapSidenessName(sideName, srcFacing, tgtFacing, relativeFacing);
                String wantMode = wantMap.getString(sideName);
                String curMode = curMap.getString(targetSide);
                if (!curMode.isEmpty()) {
                    comparedAny = true;
                    if (!curMode.equals(wantMode)) {
                        changes.add(new ConfigDiff.DiffEntry(
                            labelPrefix + "." + handlerName + "." + targetSide.toLowerCase(),
                            curMode,
                            wantMode
                        ));
                    }
                }
            }
        }
        return comparedAny;
    }

    private static boolean hasCommonHandler(CompoundTag current, CompoundTag desired) {
        for (String key : desired.getAllKeys()) {
            if (current.contains(key, Tag.TAG_COMPOUND)) {
                return true;
            }
        }
        return false;
    }

    public static void rebuildMultiCapabilities(@Nullable Object multiComponent) {
        if (multiComponent == null) {
            return;
        }
        Class<?> sidenessClass = ReflectiveBridge.findClass(CLS_SIDENESS).orElse(null);
        if (sidenessClass == null || !sidenessClass.isEnum()) {
            return;
        }
        Object[] allSides = sidenessClass.getEnumConstants();
        if (allSides == null) {
            return;
        }
        Object typedArray = java.lang.reflect.Array.newInstance(sidenessClass, allSides.length);
        System.arraycopy(allSides, 0, typedArray, 0, allSides.length);
        ReflectiveBridge.invoke(
            multiComponent,
            "rebuildCapability",
            new Class<?>[]{typedArray.getClass()},
            typedArray
        );
    }

    public static void syncTitaniumTile(BlockEntity be, BrushContext ctx) {
        rebuildMultiCapabilities(ReflectiveBridge.invoke(be, "getMultiInventoryComponent").orElse(null));
        rebuildMultiCapabilities(ReflectiveBridge.invoke(be, "getMultiTankComponent").orElse(null));
        ReflectiveBridge.invoke(be, "invalidateCapabilities");
        ReflectiveBridge.invoke(be, "markForUpdate");
        // Call adapter chunk sync without simulating any item interaction.
        be.setChanged();
        ctx.level().sendBlockUpdated(ctx.pos(), ctx.state(), ctx.level().getBlockState(ctx.pos()), 3);
    }

    private static CompoundTag readFilters(BlockEntity be, RegistryAccess registries) {
        CompoundTag out = new CompoundTag();
        Object multi = ReflectiveBridge.invoke(be, "getMultiFilterComponent").orElse(null);
        if (multi == null) {
            return out;
        }
        Object listObj = ReflectiveBridge.invoke(multi, "getFilters").orElse(null);
        if (!(listObj instanceof Collection<?> filters)) {
            return out;
        }
        for (Object filter : filters) {
            if (filter == null) continue;
            Object nameObj = ReflectiveBridge.invoke(filter, "getName").orElse(null);
            if (!(nameObj instanceof String name) || name.isEmpty()) continue;
            CompoundTag tag = serializeNbtCompat(filter, registries);
            if (tag != null) {
                out.put(name, tag);
            }
        }
        return out;
    }

    private static boolean writeFilters(BlockEntity be, CompoundTag wantFilters, RegistryAccess registries) {
        Object multi = ReflectiveBridge.invoke(be, "getMultiFilterComponent").orElse(null);
        if (multi == null) {
            return false;
        }
        Object listObj = ReflectiveBridge.invoke(multi, "getFilters").orElse(null);
        if (!(listObj instanceof Collection<?> filters)) {
            return false;
        }
        boolean changed = false;
        for (Object filter : filters) {
            if (filter == null) continue;
            Object nameObj = ReflectiveBridge.invoke(filter, "getName").orElse(null);
            if (!(nameObj instanceof String name) || !wantFilters.contains(name, Tag.TAG_COMPOUND)) continue;
            CompoundTag want = wantFilters.getCompound(name);
            CompoundTag cur = serializeNbtCompat(filter, registries);
            if (cur != null && cur.equals(want)) {
                continue;
            }
            if (deserializeNbtCompat(filter, want.copy(), registries)) {
                changed = true;
            }
        }
        return changed;
    }

    private static CompoundTag readRedstoneManager(BlockEntity be, RegistryAccess registries) {
        Object manager = ReflectiveBridge.invoke(be, "getRedstoneManager").orElse(null);
        if (manager == null) {
            manager = ReflectiveBridge.getField(be, "redstoneManager").orElse(null);
        }
        if (manager == null) {
            return new CompoundTag();
        }
        CompoundTag tag = serializeNbtCompat(manager, registries);
        return tag != null ? tag : new CompoundTag();
    }

    private static boolean writeRedstoneManager(BlockEntity be, CompoundTag want, RegistryAccess registries) {
        Object manager = ReflectiveBridge.invoke(be, "getRedstoneManager").orElse(null);
        if (manager == null) {
            manager = ReflectiveBridge.getField(be, "redstoneManager").orElse(null);
        }
        if (manager == null) {
            return false;
        }
        CompoundTag cur = serializeNbtCompat(manager, registries);
        if (cur != null && cur.getString("Name").equals(want.getString("Name"))) {
            return false;
        }
        return deserializeNbtCompat(manager, want.copy(), registries);
    }

    private static @Nullable CompoundTag serializeNbtCompat(Object target, RegistryAccess registries) {
        Object res = ReflectiveBridge.invoke(target, "serializeNBT").orElse(null);
        if (res instanceof CompoundTag tag) {
            return tag;
        }
        res = ReflectiveBridge.invoke(
            target, "serializeNBT", new Class<?>[]{RegistryAccess.class}, registries
        ).orElse(null);
        return res instanceof CompoundTag tag ? tag : null;
    }

    private static boolean deserializeNbtCompat(Object target, CompoundTag tag, RegistryAccess registries) {
        var m120 = ReflectiveBridge.findMethod(target.getClass(), "deserializeNBT", CompoundTag.class);
        if (m120.isPresent()) {
            ReflectiveBridge.invokeMethod(m120.get(), target, tag);
            return true;
        }
        var m121 = ReflectiveBridge.findMethod(
            target.getClass(), "deserializeNBT", RegistryAccess.class, CompoundTag.class
        );
        if (m121.isPresent()) {
            ReflectiveBridge.invokeMethod(m121.get(), target, registries, tag);
            return true;
        }
        return false;
    }
}
