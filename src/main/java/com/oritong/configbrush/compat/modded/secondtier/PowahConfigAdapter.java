package com.oritong.configbrush.compat.modded.secondtier;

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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Soft-compat adapter for Powah 1.21.1 ({@code owmii.powah.lib.block.AbstractTileEntity}).
 * Supports redstone mode and 6-side {@code SideConfig} transfer modes (with relative facing).
 */
public final class PowahConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "powah");
    private static final String CLS_POWAH_TILE = "owmii.powah.lib.block.AbstractTileEntity";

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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_POWAH_TILE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        ctx.targetHorizontalFacing().ifPresent(dir -> payload.putString("source_facing", dir.getSerializedName()));

        Object redstone = ReflectiveBridge.invoke(be, "getRedstoneMode").orElse(null);
        if (redstone instanceof Enum<?> e) {
            payload.putString("redstone", e.name());
            summary.put("redstone", e.name());
        }

        Object sideConfig = ReflectiveBridge.invoke(be, "getSideConfig").orElse(null);
        if (sideConfig != null) {
            CompoundTag sides = new CompoundTag();
            for (Direction dir : Direction.values()) {
                Object type = ReflectiveBridge.invokeAny(sideConfig, "getType", dir).orElse(null);
                if (type instanceof Enum<?> e) {
                    sides.putString(dir.getSerializedName(), e.name());
                }
            }
            if (!sides.isEmpty()) {
                payload.put("side_config", sides);
                summary.put("sides", String.valueOf(sides.size()));
            }
        }

        if (payload.isEmpty() || (payload.size() == 1 && payload.contains("source_facing"))) {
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible Powah target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not a Powah block");
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        if (payload.contains("redstone")) {
            Object cur = ReflectiveBridge.invoke(be, "getRedstoneMode").orElse(null);
            String want = payload.getString("redstone");
            if (cur instanceof Enum<?> e) {
                comparedAny = true;
                if (!e.name().equalsIgnoreCase(want)) {
                    changes.add(new ConfigDiff.DiffEntry("redstone", e.name(), want));
                }
            }
        }

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString("source_facing"));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);
        Object sideConfig = ReflectiveBridge.invoke(be, "getSideConfig").orElse(null);
        if (sideConfig != null && payload.contains("side_config")) {
            CompoundTag sides = payload.getCompound("side_config");
            for (String key : sides.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(key);
                if (raw == null) continue;
                Direction target = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                Object cur = ReflectiveBridge.invokeAny(sideConfig, "getType", target).orElse(null);
                String want = sides.getString(key);
                if (cur instanceof Enum<?> e) {
                    comparedAny = true;
                    if (!e.name().equalsIgnoreCase(want)) {
                        changes.add(new ConfigDiff.DiffEntry("side." + target.getSerializedName(), e.name(), want));
                    }
                }
            }
        }
        if (!comparedAny) return ConfigDiff.incompatible("Powah target has no matching config fields");
        if (changes.isEmpty()) return ConfigDiff.noChange("Powah configuration already matches");
        return ConfigDiff.compatible(changes, "Powah configuration ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible Powah target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not a Powah block");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;

        if (payload.contains("redstone")) {
            Object cur = ReflectiveBridge.invoke(be, "getRedstoneMode").orElse(null);
            if (cur instanceof Enum<?> e) {
                comparedAny = true;
                Object want = ReflectiveBridge.findEnumConstant(e.getDeclaringClass(), payload.getString("redstone")).orElse(null);
                if (want != null && want != cur) {
                    ReflectiveBridge.invokeAny(be, "setRedstoneMode", want);
                    modified = true;
                }
            }
        }

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString("source_facing"));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);
        Object sideConfig = ReflectiveBridge.invoke(be, "getSideConfig").orElse(null);
        if (sideConfig != null && payload.contains("side_config")) {
            CompoundTag sides = payload.getCompound("side_config");
            for (String key : sides.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(key);
                if (raw == null) continue;
                Direction target = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                Object cur = ReflectiveBridge.invokeAny(sideConfig, "getType", target).orElse(null);
                if (cur instanceof Enum<?> e) {
                    comparedAny = true;
                    Object want = ReflectiveBridge.findEnumConstant(e.getDeclaringClass(), sides.getString(key)).orElse(null);
                    if (want != null && want != cur) {
                        ReflectiveBridge.invokeAny(sideConfig, "setType", target, want);
                        modified = true;
                    }
                }
            }
        }

        if (!comparedAny && !modified) return ApplyResult.incompatible("Powah target has no matching config fields");
        if (!modified) return ApplyResult.noChange("Powah configuration unchanged");
        ReflectiveBridge.invoke(be, "sync");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Powah configuration");
    }
}
