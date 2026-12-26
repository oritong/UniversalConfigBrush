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
 * Common library base adapter for Titanium ({@code com.hrznstudio.titanium}),
 * covering Industrial Foregoing and Functional Storage machines/drawers.
 * Only copies strictly whitelisted non-inventory config properties.
 */
public final class TitaniumBaseAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "titanium_base");
    private static final String CLS_ACTIVE_TILE = "com.hrznstudio.titanium.block.tile.ActiveTile";
    private static final String CLS_SIDED_COMP = "com.hrznstudio.titanium.component.sideness.IFacingComponent";

    private static final Set<String> SAFE_KEYS = Set.of(
        "redstoneControl", "facingModes", "locked", "voidExcess", "showRender", "showAmount", "showIcon"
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
        BlockEntity be = ctx.blockEntity();
        if (be == null) return false;
        return ReflectiveBridge.isInstance(be, CLS_ACTIVE_TILE)
            || ReflectiveBridge.isInstance(be, CLS_SIDED_COMP)
            || be.getClass().getName().startsWith("com.buuz135.functionalstorage.block.tile.")
            || be.getClass().getName().startsWith("com.buuz135.industrial.block.");
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();
        CompoundTag settings = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
            for (String key : SAFE_KEYS) {
                if (full.contains(key)) settings.put(key, full.get(key).copy());
            }
        });
        if (settings.isEmpty()) return Optional.empty();
        Map<String, String> summary = new LinkedHashMap<>();
        summary.put("settings", String.valueOf(settings.size()));
        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            settings,
            List.of(),
            summary
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return ConfigDiff.incompatible("Not a Titanium-based block");
        CompoundTag want = data.virtualPayload();
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        for (String key : want.getAllKeys()) {
            if (!SAFE_KEYS.contains(key)) continue;
            if (!cur.contains(key) || !cur.get(key).equals(want.get(key))) {
                changes.add(new ConfigDiff.DiffEntry(key, cur.contains(key) ? "current" : "unset", "blueprint"));
            }
        }
        if (changes.isEmpty()) return ConfigDiff.noChange("Titanium config matches");
        return ConfigDiff.compatible(changes, "Titanium config ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return ApplyResult.incompatible("Not a Titanium-based block");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag patch = new CompoundTag();
        CompoundTag want = data.virtualPayload();
        for (String key : want.getAllKeys()) {
            if (SAFE_KEYS.contains(key)) patch.put(key, want.get(key).copy());
        }
        if (patch.isEmpty()) return ApplyResult.noChange("Titanium config unchanged");
        ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
        ReflectiveBridge.invoke(be, "syncObject", new Class<?>[]{Object.class}, be);
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Titanium-based configuration");
    }
}
