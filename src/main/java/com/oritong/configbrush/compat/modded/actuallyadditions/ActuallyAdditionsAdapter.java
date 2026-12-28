package com.oritong.configbrush.compat.modded.actuallyadditions;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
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
 * Dedicated soft-compat adapter for Actually Additions 1.21.1.
 *
 * <p>Covers Auto Placer, Auto Breaker, Precision Dropper, Ranged Collector, and Laser Relays:
 * copies strictly whitelisted ghost filter/whitelist/redstone/pulse settings. Never copies real
 * inventory items.
 */
public final class ActuallyAdditionsAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "actuallyadditions");
    private static final String PKG_AA_BE = "de.ellpeck.actuallyadditions.mod.tile.";

    private static final Set<String> SAFE_KEYS = Set.of(
        "isPulseMode", "IsPulseMode", "pulseMode", "PulseMode",
        "redstoneMode", "RedstoneMode", "Redstone",
        "isWhitelist", "IsWhitelist", "whitelist", "Whitelist",
        "checkDamage", "CheckDamage", "checkNBT", "CheckNBT",
        "checkMod", "CheckMod", "checkTag", "CheckTag",
        "priority", "Priority", "mode", "Mode",
        "showParticles", "ShowParticles",
        "Filter", "filter"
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
        return be != null && be.getClass().getName().startsWith(PKG_AA_BE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag settings = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).ifPresent(full -> {
            for (String key : SAFE_KEYS) {
                if (full.contains(key)) {
                    Tag tag = full.get(key);
                    if (tag != null) settings.put(key, tag.copy());
                }
            }
        });
        if (settings.isEmpty()) {
            return Optional.empty();
        }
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
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Actually Additions target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not an Actually Additions block");
        }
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
        if (!comparedAny) {
            return ConfigDiff.incompatible("Actually Additions target has no matching config fields");
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Actually Additions config matches");
        }
        return ConfigDiff.compatible(changes, "Actually Additions ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Actually Additions target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not an Actually Additions block");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag want = data.virtualPayload();
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        CompoundTag patch = new CompoundTag();
        boolean comparedAny = false;
        for (String key : want.getAllKeys()) {
            if (!SAFE_KEYS.contains(key) || !cur.contains(key)) continue;
            comparedAny = true;
            Tag val = want.get(key);
            if (val != null && !cur.get(key).equals(val)) {
                patch.put(key, val.copy());
            }
        }
        if (!comparedAny) {
            return ApplyResult.incompatible("Actually Additions target has no matching config fields");
        }
        if (patch.isEmpty()) {
            return ApplyResult.noChange("Actually Additions config unchanged");
        }
        ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
        ReflectiveBridge.invoke(be, "sendUpdate");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Actually Additions configuration");
    }
}
