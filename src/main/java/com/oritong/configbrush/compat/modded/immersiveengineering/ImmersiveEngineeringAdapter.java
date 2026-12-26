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
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Dedicated soft-compat adapter for Immersive Engineering 1.21.1.
 *
 * <p>Covers single-block and multiblock ports implementing {@code IConfigurableSides} (6-side IO
 * with relative facing support) and redstone control mode ({@code IRedstoneControl}).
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
        return ReflectiveBridge.isInstance(be, CLS_CONFIG_SIDES)
            || ReflectiveBridge.isInstance(be, CLS_REDSTONE_CTRL);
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

        if (ReflectiveBridge.isInstance(be, CLS_CONFIG_SIDES)) {
            CompoundTag sides = new CompoundTag();
            for (Direction dir : Direction.values()) {
                Object cfg = ReflectiveBridge.invoke(be, "getSideConfig", new Class<?>[]{Direction.class}, dir).orElse(null);
                if (cfg instanceof Enum<?> e) {
                    sides.putString(dir.getSerializedName(), e.name());
                }
            }
            if (!sides.isEmpty()) {
                payload.put(KEY_SIDES, sides);
                summary.put("io_sides", String.valueOf(sides.size()));
            }
        }

        if (ReflectiveBridge.isInstance(be, CLS_REDSTONE_CTRL)) {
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

        if (payload.contains(KEY_SIDES, Tag.TAG_COMPOUND) && ReflectiveBridge.isInstance(be, CLS_CONFIG_SIDES)) {
            CompoundTag sides = payload.getCompound(KEY_SIDES);
            for (String key : sides.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(key);
                if (raw == null) continue;
                Direction mapped = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                if (mapped == null) continue;
                Object curObj = ReflectiveBridge.invoke(be, "getSideConfig", new Class<?>[]{Direction.class}, mapped).orElse(null);
                String want = sides.getString(key);
                if (curObj instanceof Enum<?> curEnum) {
                    comparedAny = true;
                    if (!curEnum.name().equalsIgnoreCase(want)) {
                        changes.add(new ConfigDiff.DiffEntry("io." + mapped.getSerializedName(), curEnum.name(), want));
                    }
                }
            }
        }

        if (payload.contains(KEY_RS_INVERTED) && ReflectiveBridge.isInstance(be, CLS_REDSTONE_CTRL)) {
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
        Class<?> ioClass = ReflectiveBridge.findClass(CLS_IO_SIDE_CONFIG).orElse(null);

        if (payload.contains(KEY_SIDES, Tag.TAG_COMPOUND) && ReflectiveBridge.isInstance(be, CLS_CONFIG_SIDES) && ioClass != null) {
            CompoundTag sides = payload.getCompound(KEY_SIDES);
            for (String key : sides.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(key);
                if (raw == null) continue;
                Direction mapped = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                if (mapped == null) continue;
                Object wantEnum = ReflectiveBridge.findEnumConstant(ioClass, sides.getString(key)).orElse(null);
                Object curObj = ReflectiveBridge.invoke(be, "getSideConfig", new Class<?>[]{Direction.class}, mapped).orElse(null);
                if (wantEnum != null && curObj != null) {
                    comparedAny = true;
                    if (wantEnum != curObj) {
                        ReflectiveBridge.invoke(be, "setSideConfig", new Class<?>[]{Direction.class, ioClass}, mapped, wantEnum);
                        modified = true;
                    }
                }
            }
        }

        if (payload.contains(KEY_RS_INVERTED) && ReflectiveBridge.isInstance(be, CLS_REDSTONE_CTRL)) {
            Optional<Object> curOpt = ReflectiveBridge.invoke(be, "isRSInverted");
            if (curOpt.isPresent()) {
                comparedAny = true;
                boolean cur = ReflectiveBridge.asBoolean(curOpt.get(), false);
                boolean want = payload.getBoolean(KEY_RS_INVERTED);
                if (cur != want) {
                    ReflectiveBridge.invokeAny(be, "setRSInverted", want);
                    modified = true;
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
}
