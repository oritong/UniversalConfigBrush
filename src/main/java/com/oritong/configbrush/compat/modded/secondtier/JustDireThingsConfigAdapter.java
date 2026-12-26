package com.oritong.configbrush.compat.modded.secondtier;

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
 * Soft-compat adapter for Just Dire Things 1.21.1 ({@code com.direwolf20.justdirethings}).
 * Supports redstone mode, area/offset/filter settings, tick speed, and direction configs via whitelisted keys only.
 */
public final class JustDireThingsConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "justdirethings");
    private static final String PKG_JDT = "com.direwolf20.justdirethings.common.blockentities.";

    private static final Set<String> SAFE_KEYS = Set.of(
        "redstoneMode", "redstoneSettings", "areaSettings", "filterSettings",
        "tickSpeed", "direction", "allowlist", "compareNBT", "xOffset", "yOffset", "zOffset",
        "xSize", "ySize", "zSize", "renderArea"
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
        return be != null && be.getClass().getName().startsWith(PKG_JDT);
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
        if (be == null || !supports(ctx)) return ConfigDiff.incompatible("Not a Just Dire Things block");
        CompoundTag want = data.virtualPayload();
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        for (String key : want.getAllKeys()) {
            if (!SAFE_KEYS.contains(key)) continue;
            if (!cur.contains(key) || !cur.get(key).equals(want.get(key))) {
                changes.add(new ConfigDiff.DiffEntry(key, cur.contains(key) ? "current" : "unset", "blueprint"));
            }
        }
        if (changes.isEmpty()) return ConfigDiff.noChange("Just Dire Things config matches");
        return ConfigDiff.compatible(changes, "Just Dire Things ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return ApplyResult.incompatible("Not a Just Dire Things block");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag patch = new CompoundTag();
        CompoundTag want = data.virtualPayload();
        for (String key : want.getAllKeys()) {
            if (SAFE_KEYS.contains(key)) patch.put(key, want.get(key).copy());
        }
        if (patch.isEmpty()) return ApplyResult.noChange("Just Dire Things config unchanged");
        ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Just Dire Things configuration");
    }
}
