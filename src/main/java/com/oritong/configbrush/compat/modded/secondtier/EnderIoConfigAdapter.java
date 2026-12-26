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
import java.util.Set;

/**
 * Soft-compat adapter for Ender IO 1.21.1 ({@code com.enderio.machines.common.blockentity.base.MachineBlockEntity}
 * and conduit bundles). Supports 6-side {@code IOConfig} with relative facing, redstone control mode,
 * and whitelisted conduit/machine filter settings.
 */
public final class EnderIoConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "enderio");
    private static final String PKG_EIO = "com.enderio.";
    private static final String CLS_IO_CONFIG = "com.enderio.machines.common.io.IOConfigurable";
    private static final String CLS_IO_MODE = "com.enderio.machines.common.io.IOMode";

    private static final Set<String> SAFE_KEYS = Set.of("RedstoneControl", "RedstoneMode", "IOConfig");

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
        if (be == null) return false;
        if (ReflectiveBridge.isInstance(be, CLS_IO_CONFIG)) {
            return true;
        }
        String name = be.getClass().getName();
        return name.startsWith(PKG_EIO)
            && (name.startsWith("com.enderio.machines.") || name.startsWith("com.enderio.conduits."))
            && (ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "getIOMode", 1).isPresent()
                || ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "getRedstoneControl", 0).isPresent());
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        ctx.targetHorizontalFacing().ifPresent(dir -> payload.putString("source_facing", dir.getSerializedName()));

        if (ReflectiveBridge.isInstance(be, CLS_IO_CONFIG)) {
            CompoundTag sides = new CompoundTag();
            for (Direction dir : Direction.values()) {
                Object mode = ReflectiveBridge.invokeAny(be, "getIOMode", dir).orElse(null);
                if (mode instanceof Enum<?> e) {
                    sides.putString(dir.getSerializedName(), e.name());
                }
            }
            if (!sides.isEmpty()) {
                payload.put("io_sides", sides);
                summary.put("io_sides", String.valueOf(sides.size()));
            }
        }

        Object rs = ReflectiveBridge.invoke(be, "getRedstoneControl").orElse(null);
        if (rs instanceof Enum<?> e) {
            payload.putString("redstone", e.name());
            summary.put("redstone", e.name());
        } else {
            CompoundTag extra = new CompoundTag();
            ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
                for (String key : SAFE_KEYS) {
                    if (full.contains(key)) extra.put(key, full.get(key).copy());
                }
            });
            if (!extra.isEmpty()) payload.put("extra", extra);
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible Ender IO target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not an Ender IO configurable block");
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString("source_facing"));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);

        if (payload.contains("io_sides") && ReflectiveBridge.isInstance(be, CLS_IO_CONFIG)) {
            CompoundTag sides = payload.getCompound("io_sides");
            for (String key : sides.getAllKeys()) {
                Direction rawDir = ReflectiveBridge.parseDirection(key);
                if (rawDir == null) continue;
                Direction targetDir = options.relativeFacing() ? RelativeFacingUtil.remap(rawDir, srcFacing, tgtFacing) : rawDir;
                Object cur = ReflectiveBridge.invokeAny(be, "getIOMode", targetDir).orElse(null);
                String want = sides.getString(key);
                if (cur instanceof Enum<?> e) {
                    comparedAny = true;
                    if (!e.name().equalsIgnoreCase(want)) {
                        changes.add(new ConfigDiff.DiffEntry("io." + targetDir.getSerializedName(), e.name(), want));
                    }
                }
            }
        }
        if (payload.contains("redstone")) {
            Object cur = ReflectiveBridge.invoke(be, "getRedstoneControl").orElse(null);
            String want = payload.getString("redstone");
            if (cur instanceof Enum<?> e) {
                comparedAny = true;
                if (!e.name().equalsIgnoreCase(want)) {
                    changes.add(new ConfigDiff.DiffEntry("redstone", e.name(), want));
                }
            }
        }
        if (payload.contains("extra")) {
            CompoundTag extra = payload.getCompound("extra");
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : SAFE_KEYS) {
                if (extra.contains(key) && curFull.contains(key)) {
                    comparedAny = true;
                    if (!curFull.get(key).equals(extra.get(key))) {
                        changes.add(new ConfigDiff.DiffEntry(key, "current", "blueprint"));
                    }
                }
            }
        }
        if (!comparedAny) return ConfigDiff.incompatible("Ender IO target has no matching config fields");
        if (changes.isEmpty()) return ConfigDiff.noChange("Ender IO configuration already matches");
        return ConfigDiff.compatible(changes, "Ender IO configuration ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible Ender IO target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not an Ender IO configurable block");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString("source_facing"));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);

        if (payload.contains("io_sides") && ReflectiveBridge.isInstance(be, CLS_IO_CONFIG)) {
            Class<?> ioModeCls = ReflectiveBridge.findClass(CLS_IO_MODE).orElse(null);
            Object ioConfig = ReflectiveBridge.invoke(be, "getIOConfig").orElse(null);
            CompoundTag sides = payload.getCompound("io_sides");
            for (String key : sides.getAllKeys()) {
                Direction rawDir = ReflectiveBridge.parseDirection(key);
                if (rawDir == null) continue;
                Direction targetDir = options.relativeFacing() ? RelativeFacingUtil.remap(rawDir, srcFacing, tgtFacing) : rawDir;
                if (ioModeCls == null) continue;
                Object wantMode = ReflectiveBridge.findEnumConstant(ioModeCls, sides.getString(key)).orElse(null);
                if (wantMode == null) continue;
                Object curMode = ReflectiveBridge.invokeAny(be, "getIOMode", targetDir).orElse(null);
                if (curMode != null) {
                    comparedAny = true;
                }
                if (curMode != wantMode) {
                    if (ioConfig != null) {
                        ReflectiveBridge.invokeAny(ioConfig, "setMode", targetDir, wantMode);
                    }
                    if (ReflectiveBridge.invokeAny(be, "getIOMode", targetDir).orElse(null) != wantMode) {
                        ReflectiveBridge.invokeAny(be, "setIOMode", targetDir, wantMode);
                    }
                    if (ReflectiveBridge.invokeAny(be, "getIOMode", targetDir).orElse(null) == wantMode) {
                        modified = true;
                    }
                }
            }
        }
        if (payload.contains("redstone")) {
            Object cur = ReflectiveBridge.invoke(be, "getRedstoneControl").orElse(null);
            if (cur instanceof Enum<?> curEnum) {
                comparedAny = true;
                Object want = ReflectiveBridge.findEnumConstant(curEnum.getDeclaringClass(), payload.getString("redstone")).orElse(null);
                if (want != null && want != cur) {
                    ReflectiveBridge.invokeAny(be, "setRedstoneControl", want);
                    modified = true;
                }
            }
        }
        if (payload.contains("extra")) {
            CompoundTag patch = new CompoundTag();
            CompoundTag extra = payload.getCompound("extra");
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : SAFE_KEYS) {
                if (extra.contains(key) && curFull.contains(key)) {
                    comparedAny = true;
                    if (!curFull.get(key).equals(extra.get(key))) {
                        patch.put(key, extra.get(key).copy());
                    }
                }
            }
            if (!patch.isEmpty()) {
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
                modified = true;
            }
        }
        if (!comparedAny && !modified) return ApplyResult.incompatible("Ender IO target has no matching config fields");
        if (!modified) return ApplyResult.noChange("Ender IO configuration unchanged");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Ender IO configuration");
    }
}
