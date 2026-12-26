package com.oritong.configbrush.compat.modded.commonlib;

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
import java.util.Set;

/**
 * Common library base adapter for McJtyLib ({@code mcjty.lib.tileentity.GenericTileEntity}),
 * covering RFTools and XNet machines with strictly whitelisted non-inventory config keys.
 */
public final class McJtyLibBaseAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "mcjtylib_base");
    private static final String CLS_GENERIC_TE = "mcjty.lib.tileentity.GenericTileEntity";

    private static final Set<String> SAFE_KEYS = Set.of(
        "rsMode", "redstoneMode", "channel", "oredict", "nbt", "blacklist", "exact", "remember", "infusable"
    );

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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_GENERIC_TE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        Object rs = ReflectiveBridge.invoke(be, "getRSMode").orElse(null);
        if (rs instanceof Enum<?> e) {
            payload.putString("rs_mode", e.name());
            summary.put("redstone", e.name());
        }

        CompoundTag extra = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
            for (String key : SAFE_KEYS) {
                if (full.contains(key)) extra.put(key, full.get(key).copy());
            }
        });
        if (!extra.isEmpty()) {
            payload.put("extra", extra);
            summary.put("flags", String.valueOf(extra.size()));
        }

        if (payload.isEmpty()) return Optional.empty();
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible McJtyLib target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not a McJtyLib block entity");
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        if (payload.contains("rs_mode")) {
            Object cur = ReflectiveBridge.invoke(be, "getRSMode").orElse(null);
            if (cur instanceof Enum<?> e) {
                comparedAny = true;
                if (!e.name().equalsIgnoreCase(payload.getString("rs_mode"))) {
                    changes.add(new ConfigDiff.DiffEntry("redstone", e.name(), payload.getString("rs_mode")));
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
        if (!comparedAny) return ConfigDiff.incompatible("McJtyLib target has no matching config fields");
        if (changes.isEmpty()) return ConfigDiff.noChange("McJtyLib config matches");
        return ConfigDiff.compatible(changes, "McJtyLib config ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible McJtyLib target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not a McJtyLib block entity");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;

        if (payload.contains("rs_mode")) {
            Object cur = ReflectiveBridge.invoke(be, "getRSMode").orElse(null);
            if (cur instanceof Enum<?> e) {
                comparedAny = true;
                Object want = ReflectiveBridge.findEnumConstant(e.getDeclaringClass(), payload.getString("rs_mode")).orElse(null);
                if (want != null && want != cur) {
                    ReflectiveBridge.invokeAny(be, "setRSMode", want);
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
        if (!comparedAny && !modified) return ApplyResult.incompatible("McJtyLib target has no matching config fields");
        if (!modified) return ApplyResult.noChange("McJtyLib config unchanged");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied McJtyLib configuration");
    }
}
