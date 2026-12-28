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
 * Soft-compat adapter for Just Dire Things 1.21.1 ({@code com.direwolf20.justdirethings}).
 * Mirrors the whitelisted settings copied by JDT's machine settings copier (redstone, area,
 * offsets, filter settings, tick speed, direction) without invoking item use handlers or chat output.
 */
public final class JustDireThingsConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "justdirethings");
    private static final String PKG_JDT = "com.direwolf20.justdirethings.common.blockentities.";
    private static final String KEY_SOURCE_FACING = "source_facing";

    private static final Set<String> SAFE_KEYS = Set.of(
        "redstoneMode", "redstoneSettings", "areaSettings", "filterSettings",
        "tickSpeed", "tickspeed", "tick_speed",
        "direction", "allowlist", "compareNBT", "xOffset", "yOffset", "zOffset",
        "xSize", "ySize", "zSize", "renderArea", "xRadius", "yRadius", "zRadius"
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
                if (full.contains(key)) {
                    Tag tag = full.get(key);
                    if (tag != null) settings.put(key, tag.copy());
                }
            }
        });
        if (settings.isEmpty()) return Optional.empty();
        ctx.targetHorizontalFacing().ifPresent(dir -> settings.putString(KEY_SOURCE_FACING, dir.getSerializedName()));
        Map<String, String> summary = new LinkedHashMap<>();
        summary.put("settings", String.valueOf(settings.contains(KEY_SOURCE_FACING) ? settings.size() - 1 : settings.size()));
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
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible Just Dire Things target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not a Just Dire Things block");
        CompoundTag want = data.virtualPayload();
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;
        Direction srcFacing = ReflectiveBridge.parseDirection(want.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);
        for (String key : want.getAllKeys()) {
            if (!SAFE_KEYS.contains(key) || !cur.contains(key)) continue;
            comparedAny = true;
            Tag wantVal = remapDirectionTag(key, want.get(key), srcFacing, tgtFacing, options.relativeFacing());
            if (!cur.get(key).equals(wantVal)) {
                changes.add(new ConfigDiff.DiffEntry(key, "current", "blueprint"));
            }
        }
        if (!comparedAny) return ConfigDiff.incompatible("Just Dire Things target has no matching config fields");
        if (changes.isEmpty()) return ConfigDiff.noChange("Just Dire Things config matches");
        return ConfigDiff.compatible(changes, "Just Dire Things ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible Just Dire Things target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not a Just Dire Things block");
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag patch = new CompoundTag();
        CompoundTag want = data.virtualPayload();
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        boolean comparedAny = false;
        Direction srcFacing = ReflectiveBridge.parseDirection(want.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);
        for (String key : want.getAllKeys()) {
            if (!SAFE_KEYS.contains(key) || !cur.contains(key)) continue;
            comparedAny = true;
            Tag val = remapDirectionTag(key, want.get(key), srcFacing, tgtFacing, options.relativeFacing());
            if (val != null && !cur.get(key).equals(val)) {
                patch.put(key, val.copy());
            }
        }
        if (!comparedAny) return ApplyResult.incompatible("Just Dire Things target has no matching config fields");
        if (patch.isEmpty()) return ApplyResult.noChange("Just Dire Things config unchanged");
        ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
        ReflectiveBridge.invoke(be, "markDirtyClient");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Just Dire Things configuration");
    }

    private static @Nullable Tag remapDirectionTag(
        String key,
        @Nullable Tag raw,
        @Nullable Direction srcFacing,
        @Nullable Direction tgtFacing,
        boolean relativeFacing
    ) {
        if (!relativeFacing || raw == null || !key.equals("direction") || srcFacing == null || tgtFacing == null) {
            return raw;
        }
        if (raw.getId() == Tag.TAG_INT) {
            Direction orig = Direction.from3DDataValue(((net.minecraft.nbt.IntTag) raw).getAsInt());
            Direction remapped = RelativeFacingUtil.remap(orig, srcFacing, tgtFacing);
            return net.minecraft.nbt.IntTag.valueOf(remapped.get3DDataValue());
        }
        if (raw.getId() == Tag.TAG_STRING) {
            Direction orig = ReflectiveBridge.parseDirection(raw.getAsString());
            if (orig != null) {
                Direction remapped = RelativeFacingUtil.remap(orig, srcFacing, tgtFacing);
                return net.minecraft.nbt.StringTag.valueOf(remapped.getSerializedName());
            }
        }
        return raw;
    }
}
