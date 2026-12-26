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
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Soft-compat adapter for Iron Furnaces 1.21.1 ({@code ironfurnaces.tileentity.furnaces.BlockIronFurnaceTileBase}).
 * Supports 6-side IO auto-input/output settings (with relative facing), redstone mode, and factory config flags.
 */
public final class IronFurnacesConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "ironfurnaces");
    private static final String CLS_FURNACE_BASE = "ironfurnaces.tileentity.furnaces.BlockIronFurnaceTileBase";
    private static final Set<String> SAFE_KEYS = Set.of(
        "AutoInput", "AutoOutput", "RedstoneMode", "RedstoneComparator", "FactoryAutoSplit", "ShowConfig",
        "auto_input", "auto_output", "redstone_mode"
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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_FURNACE_BASE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        ctx.targetHorizontalFacing().ifPresent(dir -> payload.putString("source_facing", dir.getSerializedName()));

        Object furnaceSettings = ReflectiveBridge.getField(be, "furnaceSettings").orElse(null);
        if (furnaceSettings != null) {
            CompoundTag sides = new CompoundTag();
            for (Direction dir : Direction.values()) {
                int val = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(furnaceSettings, "get", dir.ordinal()).orElse(-1), -1);
                if (val >= 0) {
                    sides.putInt(dir.getSerializedName(), val);
                }
            }
            if (!sides.isEmpty()) {
                payload.put("side_settings", sides);
                summary.put("io_sides", String.valueOf(sides.size()));
            }
            int autoIn = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(furnaceSettings, "get", 6).orElse(-1), -1);
            int autoOut = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(furnaceSettings, "get", 7).orElse(-1), -1);
            int rsMode = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(furnaceSettings, "get", 8).orElse(-1), -1);
            int rsCom = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(furnaceSettings, "get", 9).orElse(-1), -1);
            if (autoIn >= 0) payload.putInt("auto_input", autoIn);
            if (autoOut >= 0) payload.putInt("auto_output", autoOut);
            if (rsMode >= 0) payload.putInt("rs_mode", rsMode);
            if (rsCom >= 0) payload.putInt("rs_com", rsCom);
        } else {
            CompoundTag nbt = new CompoundTag();
            ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
                for (String key : SAFE_KEYS) {
                    if (full.contains(key)) nbt.put(key, full.get(key).copy());
                }
            });
            if (!nbt.isEmpty()) payload.put("nbt_flags", nbt);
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible Iron Furnaces target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not an Iron Furnaces furnace");
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        Object fs = ReflectiveBridge.getField(be, "furnaceSettings").orElse(null);
        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString("source_facing"));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);

        if (fs != null && payload.contains("side_settings")) {
            CompoundTag sides = payload.getCompound("side_settings");
            for (String key : sides.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(key);
                if (raw == null) continue;
                Direction target = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                int cur = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(fs, "get", target.ordinal()).orElse(-1), -1);
                if (cur < 0) continue;
                comparedAny = true;
                int want = sides.getInt(key);
                if (cur != want) changes.add(new ConfigDiff.DiffEntry("io." + target.getSerializedName(), String.valueOf(cur), String.valueOf(want)));
            }
            comparedAny |= checkSetting(fs, payload, "auto_input", 6, changes);
            comparedAny |= checkSetting(fs, payload, "auto_output", 7, changes);
            comparedAny |= checkSetting(fs, payload, "rs_mode", 8, changes);
            comparedAny |= checkSetting(fs, payload, "rs_com", 9, changes);
        } else if (payload.contains("nbt_flags")) {
            CompoundTag flags = payload.getCompound("nbt_flags");
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : SAFE_KEYS) {
                if (flags.contains(key) && curFull.contains(key)) {
                    comparedAny = true;
                    if (!curFull.get(key).equals(flags.get(key))) {
                        changes.add(new ConfigDiff.DiffEntry(key, "current", "blueprint"));
                    }
                }
            }
        }

        if (!comparedAny) return ConfigDiff.incompatible("Iron Furnace target has no matching config fields");
        if (changes.isEmpty()) return ConfigDiff.noChange("Iron Furnace configuration matches");
        return ConfigDiff.compatible(changes, "Iron Furnace ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible Iron Furnaces target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not an Iron Furnaces furnace");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;

        Object fs = ReflectiveBridge.getField(be, "furnaceSettings").orElse(null);
        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString("source_facing"));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);

        if (fs != null && payload.contains("side_settings", Tag.TAG_COMPOUND)) {
            CompoundTag sides = payload.getCompound("side_settings");
            for (String key : sides.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(key);
                if (raw == null) continue;
                Direction target = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                if (target == null) continue;
                int want = sides.getInt(key);
                int cur = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(fs, "get", target.ordinal()).orElse(-1), -1);
                if (cur >= 0) {
                    comparedAny = true;
                    if (cur != want) {
                        ReflectiveBridge.invokeAny(fs, "set", target.ordinal(), want);
                        modified = true;
                    }
                }
            }
            comparedAny |= payload.contains("auto_input") || payload.contains("auto_output")
                || payload.contains("rs_mode") || payload.contains("rs_com");
            modified |= setSetting(fs, payload, "auto_input", 6);
            modified |= setSetting(fs, payload, "auto_output", 7);
            modified |= setSetting(fs, payload, "rs_mode", 8);
            modified |= setSetting(fs, payload, "rs_com", 9);
        } else if (payload.contains("nbt_flags", Tag.TAG_COMPOUND)) {
            CompoundTag patch = new CompoundTag();
            CompoundTag flags = payload.getCompound("nbt_flags");
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : SAFE_KEYS) {
                if (flags.contains(key) && curFull.contains(key)) {
                    comparedAny = true;
                    if (!curFull.get(key).equals(flags.get(key))) {
                        patch.put(key, flags.get(key).copy());
                    }
                }
            }
            if (!patch.isEmpty()) {
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
                modified = true;
            }
        }

        if (!comparedAny && !modified) return ApplyResult.incompatible("Iron Furnace target has no matching config fields");
        if (!modified) return ApplyResult.noChange("Iron Furnace unchanged");
        ReflectiveBridge.invoke(be, "forceUpdate");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Iron Furnace configuration");
    }

    private static boolean checkSetting(Object fs, CompoundTag payload, String key, int idx, List<ConfigDiff.DiffEntry> changes) {
        if (!payload.contains(key)) return false;
        int cur = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(fs, "get", idx).orElse(-1), -1);
        if (cur < 0) return false;
        int want = payload.getInt(key);
        if (cur != want) changes.add(new ConfigDiff.DiffEntry(key, String.valueOf(cur), String.valueOf(want)));
        return true;
    }

    private static boolean setSetting(Object fs, CompoundTag payload, String key, int idx) {
        if (!payload.contains(key)) return false;
        int cur = ReflectiveBridge.asInt(ReflectiveBridge.invokeAny(fs, "get", idx).orElse(-1), -1);
        int want = payload.getInt(key);
        if (cur != want) {
            ReflectiveBridge.invokeAny(fs, "set", idx, want);
            return true;
        }
        return false;
    }
}
