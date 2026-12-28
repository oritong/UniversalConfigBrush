package com.oritong.configbrush.compat.modded.immersiveengineering;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.RelativeFacingUtil;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Dedicated soft-compat adapter for Immersive Engineering 1.21.1.
 *
 * <p>Covers single-block and multiblock ports implementing {@code IConfigurableSides} (6-side IO
 * with relative facing support) and optional redstone inversion control. Verifies read-back on
 * every side write so failed reflective calls never report false success.
 */
public final class ImmersiveEngineeringAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "immersiveengineering");

    private static final String CLS_CONFIG_SIDES = "blusunrize.immersiveengineering.common.blocks.IEBlockInterfaces$IConfigurableSides";
    private static final String CLS_REDSTONE_CTRL = "blusunrize.immersiveengineering.common.blocks.IEBlockInterfaces$IRedstoneControl";
    private static final String CLS_IO_SIDE_CONFIG = "blusunrize.immersiveengineering.api.IEEnums$IOSideConfig";

    private static final String KEY_SOURCE_FACING = "source_facing";
    private static final String KEY_SIDES = "side_io";
    private static final String KEY_RS_INVERTED = "rs_inverted";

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
        return hasConfigurableSides(be) || hasRedstoneControl(be);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        ctx.targetHorizontalFacing().ifPresent(dir -> payload.putString(KEY_SOURCE_FACING, dir.getSerializedName()));

        if (hasConfigurableSides(be)) {
            CompoundTag sides = new CompoundTag();
            for (Direction dir : Direction.values()) {
                Object cfg = readSideConfig(be, dir);
                if (cfg instanceof Enum<?> e) {
                    sides.putString(dir.getSerializedName(), e.name());
                }
            }
            if (!sides.isEmpty()) {
                payload.put(KEY_SIDES, sides);
                summary.put("io_sides", String.valueOf(sides.size()));
            }
        }

        if (hasRedstoneControl(be)) {
            Optional<Object> inverted = ReflectiveBridge.invoke(be, "isRSInverted");
            if (inverted.isPresent()) {
                boolean val = ReflectiveBridge.asBoolean(inverted.get(), false);
                payload.putBoolean(KEY_RS_INVERTED, val);
                summary.put("redstone", val ? "inverted" : "normal");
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
            return ConfigDiff.incompatible("Incompatible Immersive Engineering target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a configurable Immersive Engineering block");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);

        if (payload.contains(KEY_SIDES, Tag.TAG_COMPOUND) && hasConfigurableSides(be)) {
            CompoundTag sides = payload.getCompound(KEY_SIDES);
            for (String key : sides.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(key);
                if (raw == null) continue;
                Direction mapped = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                if (mapped == null) continue;
                Object curObj = readSideConfig(be, mapped);
                String want = sides.getString(key);
                if (curObj instanceof Enum<?> curEnum) {
                    comparedAny = true;
                    if (!curEnum.name().equalsIgnoreCase(want)) {
                        changes.add(new ConfigDiff.DiffEntry("io." + mapped.getSerializedName(), curEnum.name(), want));
                    }
                }
            }
        }

        if (payload.contains(KEY_RS_INVERTED) && hasRedstoneControl(be)) {
            Optional<Object> curOpt = ReflectiveBridge.invoke(be, "isRSInverted");
            if (curOpt.isPresent()) {
                comparedAny = true;
                boolean cur = ReflectiveBridge.asBoolean(curOpt.get(), false);
                boolean want = payload.getBoolean(KEY_RS_INVERTED);
                if (cur != want) {
                    changes.add(new ConfigDiff.DiffEntry("rs_inverted", String.valueOf(cur), String.valueOf(want)));
                }
            }
        }

        if (!comparedAny) {
            return ConfigDiff.incompatible("Immersive Engineering target has no matching config fields");
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Immersive Engineering config matches");
        }
        return ConfigDiff.compatible(changes, "Immersive Engineering ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Immersive Engineering target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a configurable Immersive Engineering block");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);

        if (payload.contains(KEY_SIDES, Tag.TAG_COMPOUND) && hasConfigurableSides(be)) {
            CompoundTag sides = payload.getCompound(KEY_SIDES);
            Class<?> fallbackIoClass = ReflectiveBridge.findClass(CLS_IO_SIDE_CONFIG).orElse(null);
            for (String key : sides.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(key);
                if (raw == null) continue;
                Direction mapped = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                if (mapped == null) continue;
                Object curObj = readSideConfig(be, mapped);
                Class<?> ioClass = curObj instanceof Enum<?> curEnum ? curEnum.getDeclaringClass() : fallbackIoClass;
                if (ioClass == null) continue;
                Object wantEnum = ReflectiveBridge.findEnumConstant(ioClass, sides.getString(key)).orElse(null);
                if (wantEnum != null && curObj != null) {
                    comparedAny = true;
                    if (wantEnum != curObj) {
                        if (writeSideConfig(be, ctx, mapped, ioClass, wantEnum)) {
                            modified = true;
                        }
                    }
                }
            }
        }

        if (payload.contains(KEY_RS_INVERTED) && hasRedstoneControl(be)) {
            Optional<Object> curOpt = ReflectiveBridge.invoke(be, "isRSInverted");
            if (curOpt.isPresent()) {
                comparedAny = true;
                boolean cur = ReflectiveBridge.asBoolean(curOpt.get(), false);
                boolean want = payload.getBoolean(KEY_RS_INVERTED);
                if (cur != want) {
                    ReflectiveBridge.invokeAny(be, "setRSInverted", want);
                    boolean after = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "isRSInverted").orElse(cur), cur);
                    if (after == want) {
                        modified = true;
                    }
                }
            }
        }

        if (!comparedAny && !modified) {
            return ApplyResult.incompatible("Immersive Engineering target has no matching config fields");
        }
        if (!modified) {
            return ApplyResult.noChange("Immersive Engineering config unchanged");
        }
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Immersive Engineering configuration");
    }

    private static boolean hasConfigurableSides(BlockEntity be) {
        return ReflectiveBridge.isInstance(be, CLS_CONFIG_SIDES)
            || (be.getClass().getName().startsWith("blusunrize.immersiveengineering.")
                && ReflectiveBridge.findMethod(be.getClass(), "getSideConfig", Direction.class).isPresent());
    }

    private static boolean hasRedstoneControl(BlockEntity be) {
        return ReflectiveBridge.isInstance(be, CLS_REDSTONE_CTRL)
            || (be.getClass().getName().startsWith("blusunrize.immersiveengineering.")
                && ReflectiveBridge.findMethod(be.getClass(), "isRSInverted").isPresent());
    }

    private static @Nullable Object readSideConfig(BlockEntity be, Direction dir) {
        return ReflectiveBridge.invoke(be, "getSideConfig", new Class<?>[]{Direction.class}, dir).orElse(null);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean writeSideConfig(
        BlockEntity be,
        BrushContext ctx,
        Direction mapped,
        Class<?> ioClass,
        Object wantEnum
    ) {
        // 1. Direct setter if present
        ReflectiveBridge.invoke(be, "setSideConfig", new Class<?>[]{Direction.class, ioClass}, mapped, wantEnum);
        if (readSideConfig(be, mapped) == wantEnum) {
            return true;
        }

        // 2. Native IConfigurableSides.toggleSide(Direction, Player) — used by CapacitorBlockEntity in IE 12.4+
        Object[] constants = ioClass.getEnumConstants();
        int maxSteps = constants != null ? constants.length : 4;
        Player player = ctx.player();
        if (ReflectiveBridge.findMethod(be.getClass(), "toggleSide", Direction.class, Player.class).isPresent()) {
            for (int step = 0; step < maxSteps; step++) {
                ReflectiveBridge.invoke(be, "toggleSide", new Class<?>[]{Direction.class, Player.class}, mapped, player);
                if (readSideConfig(be, mapped) == wantEnum) {
                    return true;
                }
            }
        } else if (ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "toggleSide", 2).isPresent()) {
            for (int step = 0; step < maxSteps; step++) {
                ReflectiveBridge.invokeAny(be, "toggleSide", mapped, player);
                if (readSideConfig(be, mapped) == wantEnum) {
                    return true;
                }
            }
        } else if (ReflectiveBridge.findMethod(be.getClass(), "toggleSide", Direction.class).isPresent()) {
            for (int step = 0; step < maxSteps; step++) {
                ReflectiveBridge.invoke(be, "toggleSide", new Class<?>[]{Direction.class}, mapped);
                if (readSideConfig(be, mapped) == wantEnum) {
                    return true;
                }
            }
        }

        // 3. Direct sideConfig field (EnumMap / Map / array)
        Object fieldVal = ReflectiveBridge.getField(be, "sideConfig").orElse(null);
        if (fieldVal instanceof Map map) {
            try {
                map.put(mapped, wantEnum);
                if (readSideConfig(be, mapped) == wantEnum) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        } else if (fieldVal instanceof Object[] arr && arr.length == 6) {
            try {
                arr[mapped.ordinal()] = wantEnum;
                if (readSideConfig(be, mapped) == wantEnum) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }

        // 4. NBT delta fallback
        CompoundTag full = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(null);
        if (full != null && full.contains("sideConfig") && wantEnum instanceof Enum<?> we) {
            Tag scTag = full.get("sideConfig");
            CompoundTag patch = new CompoundTag();
            if (scTag != null && scTag.getId() == Tag.TAG_INT_ARRAY) {
                int[] arr = full.getIntArray("sideConfig").clone();
                if (arr.length == 6) {
                    arr[mapped.ordinal()] = we.ordinal();
                    patch.putIntArray("sideConfig", arr);
                }
            } else if (scTag instanceof CompoundTag scCompound) {
                CompoundTag copy = scCompound.copy();
                copy.putString(mapped.getSerializedName(), we.name());
                patch.put("sideConfig", copy);
            }
            if (!patch.isEmpty()) {
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
                if (readSideConfig(be, mapped) == wantEnum) {
                    return true;
                }
            }
        }
        return false;
    }
}
