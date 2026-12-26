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
 * Common library base adapter for CyclopsCore ({@code org.cyclops.cyclopscore.blockentity.CyclopsBlockEntity}),
 * covering EvilCraft (verified against EvilCraft-master-1.21-lts.zip package layout) and Integrated Dynamics.
 * Only copies strictly whitelisted non-inventory scalar/directional configuration properties.
 */
public final class CyclopsCoreBaseAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "cyclopscore_base");
    private static final String CLS_CYCLOPS_BE = "org.cyclops.cyclopscore.blockentity.CyclopsBlockEntity";

    private static final Set<String> SAFE_KEYS = Set.of(
        "autoSupply", "autoEject", "redstoneMode", "channel", "priority", "roundRobin", "checkItemNbt",
        "checkItemDamage", "checkItemMod", "blacklist", "offset", "facing"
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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_CYCLOPS_BE);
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible CyclopsCore target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not a CyclopsCore block entity");
        CompoundTag want = data.virtualPayload();
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;
        for (String key : want.getAllKeys()) {
            if (!SAFE_KEYS.contains(key) || !cur.contains(key)) continue;
            comparedAny = true;
            if (!cur.get(key).equals(want.get(key))) {
                changes.add(new ConfigDiff.DiffEntry(key, "current", "blueprint"));
            }
        }
        if (!comparedAny) return ConfigDiff.incompatible("CyclopsCore target has no matching config fields");
        if (changes.isEmpty()) return ConfigDiff.noChange("CyclopsCore config matches");
        return ConfigDiff.compatible(changes, "CyclopsCore config ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible CyclopsCore target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not a CyclopsCore block entity");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag patch = new CompoundTag();
        CompoundTag want = data.virtualPayload();
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        boolean comparedAny = false;
        for (String key : want.getAllKeys()) {
            if (!SAFE_KEYS.contains(key) || !cur.contains(key)) continue;
            comparedAny = true;
            if (!cur.get(key).equals(want.get(key))) {
                patch.put(key, want.get(key).copy());
            }
        }
        if (!comparedAny) return ApplyResult.incompatible("CyclopsCore target has no matching config fields");
        if (patch.isEmpty()) return ApplyResult.noChange("CyclopsCore config unchanged");
        ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
        ReflectiveBridge.invoke(be, "sendUpdate");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied CyclopsCore configuration");
    }
}
