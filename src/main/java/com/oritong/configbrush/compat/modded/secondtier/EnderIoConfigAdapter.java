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
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Soft-compat adapter for Ender IO 1.21.1 (both unified {@code com.enderio.enderio.*} 8.x builds
 * and legacy {@code com.enderio.machines.*} / {@code com.enderio.conduits.*} builds).
 * Supports 6-side {@code IOConfig} with relative facing, redstone control mode, and whitelisted
 * machine config NBT keys with verified read-back.
 */
public final class EnderIoConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "enderio");
    private static final String PKG_EIO = "com.enderio.";
    private static final String CLS_IO_CONFIG_LEGACY = "com.enderio.machines.common.io.IOConfigurable";
    private static final String CLS_IO_MODE_LEGACY = "com.enderio.machines.common.io.IOMode";

    private static final Set<String> SAFE_KEYS = Set.of(
        "RedstoneControl", "redstone_control", "RedstoneMode", "redstone_mode",
        "IOConfig", "IoConfig", "io_config", "AlloySmelterMode", "Mode", "mode"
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
        BlockEntity be = ctx.blockEntity();
        if (be == null) return false;
        if (ReflectiveBridge.isInstance(be, CLS_IO_CONFIG_LEGACY)) {
            return true;
        }
        String name = be.getClass().getName();
        if (!name.startsWith(PKG_EIO)) {
            return false;
        }
        return ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "getIOMode", 1).isPresent()
            || ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "getIoMode", 1).isPresent()
            || ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "getIOConfig", 0).isPresent()
            || ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "getIoConfig", 0).isPresent()
            || ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "getRedstoneControl", 0).isPresent()
            || ReflectiveBridge.findField(be.getClass(), "ioConfig").isPresent()
            || ReflectiveBridge.findField(be.getClass(), "redstoneControl").isPresent()
            || name.contains(".machines.")
            || name.contains(".conduits.");
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        ctx.targetHorizontalFacing().ifPresent(dir -> payload.putString("source_facing", dir.getSerializedName()));

        CompoundTag sides = new CompoundTag();
        for (Direction dir : Direction.values()) {
            Object mode = readIOMode(be, dir);
            if (mode instanceof Enum<?> e) {
                sides.putString(dir.getSerializedName(), e.name());
            }
        }
        if (!sides.isEmpty()) {
            payload.put("io_sides", sides);
            summary.put("io_sides", String.valueOf(sides.size()));
        }

        Object rs = readRedstoneControl(be);
        if (rs instanceof Enum<?> e) {
            payload.putString("redstone", e.name());
            summary.put("redstone", e.name());
        }

        CompoundTag extra = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
            for (String key : SAFE_KEYS) {
                if (!full.contains(key)) continue;
                // Skip IOConfig / IoConfig / RedstoneControl in extra if already captured cleanly via API
                if (!sides.isEmpty() && (key.equals("IOConfig") || key.equals("IoConfig") || key.equals("io_config"))) continue;
                if (rs instanceof Enum<?> && (key.equals("RedstoneControl") || key.equals("redstone_control") || key.equals("RedstoneMode") || key.equals("redstone_mode"))) continue;
                Tag tag = full.get(key);
                if (tag != null) extra.put(key, tag.copy());
            }
        });
        if (!extra.isEmpty()) {
            payload.put("extra", extra);
            if (summary.isEmpty()) {
                summary.put("settings", String.valueOf(extra.size()));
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible Ender IO target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not an Ender IO configurable block");
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString("source_facing"));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);

        if (payload.contains("io_sides", Tag.TAG_COMPOUND)) {
            CompoundTag sides = payload.getCompound("io_sides");
            for (String key : sides.getAllKeys()) {
                Direction rawDir = ReflectiveBridge.parseDirection(key);
                if (rawDir == null) continue;
                Direction targetDir = options.relativeFacing() ? RelativeFacingUtil.remap(rawDir, srcFacing, tgtFacing) : rawDir;
                if (targetDir == null) continue;
                Object cur = readIOMode(be, targetDir);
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
            Object cur = readRedstoneControl(be);
            String want = payload.getString("redstone");
            if (cur instanceof Enum<?> e) {
                comparedAny = true;
                if (!e.name().equalsIgnoreCase(want)) {
                    changes.add(new ConfigDiff.DiffEntry("redstone", e.name(), want));
                }
            }
        }
        if (payload.contains("extra", Tag.TAG_COMPOUND)) {
            CompoundTag extra = payload.getCompound("extra");
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : extra.getAllKeys()) {
                if (SAFE_KEYS.contains(key) && curFull.contains(key)) {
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

        if (payload.contains("io_sides", Tag.TAG_COMPOUND)) {
            Class<?> fallbackModeCls = ReflectiveBridge.findClass(CLS_IO_MODE_LEGACY).orElse(null);
            CompoundTag sides = payload.getCompound("io_sides");
            for (String key : sides.getAllKeys()) {
                Direction rawDir = ReflectiveBridge.parseDirection(key);
                if (rawDir == null) continue;
                Direction targetDir = options.relativeFacing() ? RelativeFacingUtil.remap(rawDir, srcFacing, tgtFacing) : rawDir;
                if (targetDir == null) continue;
                Object curMode = readIOMode(be, targetDir);
                Class<?> ioModeCls = curMode instanceof Enum<?> e ? e.getDeclaringClass() : fallbackModeCls;
                if (ioModeCls == null) continue;
                Object wantMode = ReflectiveBridge.findEnumConstant(ioModeCls, sides.getString(key)).orElse(null);
                if (wantMode == null) continue;
                if (curMode != null) {
                    comparedAny = true;
                }
                if (curMode != wantMode && writeIOMode(be, targetDir, wantMode)) {
                    modified = true;
                }
            }
        }
        if (payload.contains("redstone")) {
            Object cur = readRedstoneControl(be);
            if (cur instanceof Enum<?> curEnum) {
                comparedAny = true;
                Object want = ReflectiveBridge.findEnumConstant(curEnum.getDeclaringClass(), payload.getString("redstone")).orElse(null);
                if (want != null && want != cur && writeRedstoneControl(be, want)) {
                    modified = true;
                }
            }
        }
        if (payload.contains("extra", Tag.TAG_COMPOUND)) {
            CompoundTag patch = new CompoundTag();
            CompoundTag extra = payload.getCompound("extra");
            CompoundTag curFull = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : extra.getAllKeys()) {
                if (SAFE_KEYS.contains(key) && curFull.contains(key)) {
                    comparedAny = true;
                    Tag val = extra.get(key);
                    if (val != null && !curFull.get(key).equals(val)) {
                        patch.put(key, val.copy());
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

    private static @Nullable Object readIOMode(BlockEntity be, Direction dir) {
        Optional<Object> direct = ReflectiveBridge.invokeAny(be, "getIOMode", dir)
            .or(() -> ReflectiveBridge.invokeAny(be, "getIoMode", dir));
        if (direct.isPresent() && direct.get() instanceof Enum<?>) {
            return direct.get();
        }
        Object ioConfig = ReflectiveBridge.invoke(be, "getIOConfig")
            .or(() -> ReflectiveBridge.invoke(be, "getIoConfig"))
            .or(() -> ReflectiveBridge.getField(be, "ioConfig"))
            .orElse(null);
        if (ioConfig != null) {
            Optional<Object> viaCfg = ReflectiveBridge.invokeAny(ioConfig, "getMode", dir)
                .or(() -> ReflectiveBridge.invokeAny(ioConfig, "getIOMode", dir))
                .or(() -> ReflectiveBridge.invokeAny(ioConfig, "getIoMode", dir));
            if (viaCfg.isPresent() && viaCfg.get() instanceof Enum<?>) {
                return viaCfg.get();
            }
        }
        return null;
    }

    private static boolean writeIOMode(BlockEntity be, Direction targetDir, Object wantMode) {
        // 1. Direct setter on BlockEntity
        ReflectiveBridge.invokeAny(be, "setIOMode", targetDir, wantMode);
        ReflectiveBridge.invokeAny(be, "setIoMode", targetDir, wantMode);
        if (readIOMode(be, targetDir) == wantMode) {
            return true;
        }
        // 2. Mutable or immutable IOConfig (Ender IO 6.x uses getIoConfig().setMode; 8.x uses withMode -> setIOConfig)
        Object ioConfig = ReflectiveBridge.invoke(be, "getIOConfig")
            .or(() -> ReflectiveBridge.invoke(be, "getIoConfig"))
            .or(() -> ReflectiveBridge.getField(be, "ioConfig"))
            .orElse(null);
        if (ioConfig != null) {
            Optional<Object> setRes = ReflectiveBridge.invokeAny(ioConfig, "setMode", targetDir, wantMode);
            if (setRes.isPresent() && setRes.get().getClass() == ioConfig.getClass()) {
                ReflectiveBridge.invokeAny(be, "setIOConfig", setRes.get());
                ReflectiveBridge.invokeAny(be, "setIoConfig", setRes.get());
            }
            if (readIOMode(be, targetDir) == wantMode) {
                return true;
            }
            Optional<Object> withRes = ReflectiveBridge.invokeAny(ioConfig, "withMode", targetDir, wantMode);
            if (withRes.isPresent()) {
                ReflectiveBridge.invokeAny(be, "setIOConfig", withRes.get());
                ReflectiveBridge.invokeAny(be, "setIoConfig", withRes.get());
                if (readIOMode(be, targetDir) == wantMode) {
                    return true;
                }
                ReflectiveBridge.setField(be, "ioConfig", withRes.get());
                if (readIOMode(be, targetDir) == wantMode) {
                    return true;
                }
            }
        }
        return readIOMode(be, targetDir) == wantMode;
    }

    private static @Nullable Object readRedstoneControl(BlockEntity be) {
        return ReflectiveBridge.invoke(be, "getRedstoneControl")
            .or(() -> ReflectiveBridge.getField(be, "redstoneControl"))
            .orElse(null);
    }

    private static boolean writeRedstoneControl(BlockEntity be, Object want) {
        ReflectiveBridge.invokeAny(be, "setRedstoneControl", want);
        if (readRedstoneControl(be) == want) {
            return true;
        }
        ReflectiveBridge.setField(be, "redstoneControl", want);
        return readRedstoneControl(be) == want;
    }
}
