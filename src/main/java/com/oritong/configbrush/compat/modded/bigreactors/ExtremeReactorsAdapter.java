package com.oritong.configbrush.compat.modded.bigreactors;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Dedicated soft-compat adapter for Extreme Reactors 1.21.1 ({@code bigreactors}).
 *
 * <p>Supports:
 * <ul>
 *   <li>Reactor Control Rod ({@code ReactorControlRodEntity}): insertion percentage (0..100).</li>
 *   <li>Reactor Solid/Fluid Access Ports and Turbine Fluid Ports: {@code IoDirection} (Input/Output).</li>
 * </ul>
 */
public final class ExtremeReactorsAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "bigreactors");

    private static final String CLS_CONTROL_ROD = "it.zerono.mods.extremereactors.gamecontent.multiblock.reactor.part.ReactorControlRodEntity";
    private static final String CLS_SOLID_PORT = "it.zerono.mods.extremereactors.gamecontent.multiblock.reactor.part.ReactorSolidAccessPortEntity";
    private static final String CLS_FLUID_PORT = "it.zerono.mods.extremereactors.gamecontent.multiblock.reactor.part.ReactorFluidAccessPortEntity";
    private static final String CLS_TURBINE_FLUID_PORT = "it.zerono.mods.extremereactors.gamecontent.multiblock.turbine.part.TurbineFluidPortEntity";
    private static final String CLS_IO_ENTITY = "it.zerono.mods.zerocore.lib.block.multiblock.IMultiblockPart";

    private static final String KEY_KIND = "kind";
    private static final String KIND_ROD = "control_rod";
    private static final String KIND_PORT = "io_port";
    private static final String KEY_INSERTION = "insertion";
    private static final String KEY_IO_DIR = "io_direction";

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
        return ReflectiveBridge.isInstance(be, CLS_CONTROL_ROD)
            || isIoPort(be);
    }

    @Override
    public boolean isCompatibleTarget(BrushContext targetCtx, BrushConfigData data) {
        if (!IConfigAdapter.super.isCompatibleTarget(targetCtx, data)) {
            return false;
        }
        BlockEntity be = targetCtx.blockEntity();
        if (be == null) {
            return false;
        }
        String kind = data.virtualPayload().getString(KEY_KIND);
        if (KIND_ROD.equals(kind)) {
            return ReflectiveBridge.isInstance(be, CLS_CONTROL_ROD);
        }
        if (KIND_PORT.equals(kind)) {
            return isIoPort(be);
        }
        return false;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        if (ReflectiveBridge.isInstance(be, CLS_CONTROL_ROD)) {
            Optional<Object> levelObj = ReflectiveBridge.invoke(be, "getControlRodInsertion");
            if (levelObj.isPresent()) {
                int clamped = Math.max(0, Math.min(100, ReflectiveBridge.asInt(levelObj.get(), 0)));
                payload.putString(KEY_KIND, KIND_ROD);
                payload.putInt(KEY_INSERTION, clamped);
                summary.put("insertion", clamped + "%");
            }
        } else if (isIoPort(be)) {
            Object dirObj = ReflectiveBridge.invoke(be, "getIoDirection").orElse(null);
            if (dirObj instanceof Enum<?> e) {
                payload.putString(KEY_KIND, KIND_PORT);
                payload.putString(KEY_IO_DIR, e.name());
                summary.put("io", e.name());
            }
        }

        if (payload.isEmpty()) {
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
            return ConfigDiff.incompatible("Incompatible Extreme Reactors target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not an Extreme Reactors control rod or port");
        }
        CompoundTag payload = data.virtualPayload();
        String kind = payload.getString(KEY_KIND);
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();

        if (KIND_ROD.equals(kind) && ReflectiveBridge.isInstance(be, CLS_CONTROL_ROD)) {
            if (!payload.contains(KEY_INSERTION)) {
                return ConfigDiff.incompatible("Missing control rod insertion setting");
            }
            int cur = Math.max(0, Math.min(100, ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getControlRodInsertion").orElse(0), 0)));
            int want = Math.max(0, Math.min(100, payload.getInt(KEY_INSERTION)));
            if (cur != want) {
                changes.add(new ConfigDiff.DiffEntry("insertion", cur + "%", want + "%"));
            }
        } else if (KIND_PORT.equals(kind) && isIoPort(be)) {
            if (!payload.contains(KEY_IO_DIR)) {
                return ConfigDiff.incompatible("Missing IO port direction setting");
            }
            Object cur = ReflectiveBridge.invoke(be, "getIoDirection").orElse(null);
            String want = payload.getString(KEY_IO_DIR);
            if (!(cur instanceof Enum<?> e)) {
                return ConfigDiff.incompatible("Target IO direction unavailable");
            }
            if (!e.name().equalsIgnoreCase(want)) {
                changes.add(new ConfigDiff.DiffEntry("io_direction", e.name(), want));
            }
        } else {
            return ConfigDiff.incompatible("Extreme Reactors target type mismatch");
        }

        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Extreme Reactors config matches");
        }
        return ConfigDiff.compatible(changes, "Extreme Reactors ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Extreme Reactors target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not an Extreme Reactors control rod or port");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        String kind = payload.getString(KEY_KIND);
        boolean modified = false;

        if (KIND_ROD.equals(kind) && ReflectiveBridge.isInstance(be, CLS_CONTROL_ROD)) {
            if (!payload.contains(KEY_INSERTION)) {
                return ApplyResult.incompatible("Missing control rod insertion setting");
            }
            int cur = Math.max(0, Math.min(100, ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getControlRodInsertion").orElse(0), 0)));
            int want = Math.max(0, Math.min(100, payload.getInt(KEY_INSERTION)));
            if (cur != want) {
                ReflectiveBridge.invokeAny(be, "setControlRodInsertion", (byte) want);
                modified = true;
            }
        } else if (KIND_PORT.equals(kind) && isIoPort(be)) {
            if (!payload.contains(KEY_IO_DIR)) {
                return ApplyResult.incompatible("Missing IO port direction setting");
            }
            Object cur = ReflectiveBridge.invoke(be, "getIoDirection").orElse(null);
            String wantName = payload.getString(KEY_IO_DIR);
            if (!(cur instanceof Enum<?> e)) {
                return ApplyResult.incompatible("Target IO direction unavailable");
            }
            Object wantEnum = ReflectiveBridge.findEnumConstant(e.getDeclaringClass(), wantName).orElse(null);
            if (wantEnum == null) {
                return ApplyResult.incompatible("Unsupported IO direction value");
            }
            if (wantEnum != cur) {
                ReflectiveBridge.invokeAny(be, "setIoDirection", wantEnum);
                modified = true;
            }
        } else {
            return ApplyResult.incompatible("Extreme Reactors target type mismatch");
        }

        if (!modified) {
            return ApplyResult.noChange("Extreme Reactors config unchanged");
        }
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Extreme Reactors configuration");
    }

    private static boolean isIoPort(BlockEntity be) {
        if (ReflectiveBridge.isInstance(be, CLS_SOLID_PORT)
            || ReflectiveBridge.isInstance(be, CLS_FLUID_PORT)
            || ReflectiveBridge.isInstance(be, CLS_TURBINE_FLUID_PORT)) {
            return true;
        }
        String name = be.getClass().getName();
        return name.startsWith("it.zerono.mods.extremereactors.")
            && ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "getIoDirection", 0).isPresent()
            && ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "setIoDirection", 1).isPresent();
    }
}
