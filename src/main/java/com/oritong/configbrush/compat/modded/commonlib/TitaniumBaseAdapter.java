package com.oritong.configbrush.compat.modded.commonlib;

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
 * Common library base adapter for Titanium ({@code com.hrznstudio.titanium}).
 *
 * <p>Covers generic Titanium {@code BasicTile}, {@code ActiveTile}, {@code IFacingComponent}, and
 * {@code SidedHandlerComponent} blocks (including Industrial Foregoing addons and other Titanium
 * mods). Runs at {@link IConfigAdapter#PRIORITY_COMMON_LIB} (500) so dedicated adapters such as
 * {@code IndustrialForegoingAdapter} and {@code FunctionalStorageAdapter} take precedence.
 */
public final class TitaniumBaseAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "titanium_base");
    private static final String CLS_BASIC_TILE = "com.hrznstudio.titanium.block.tile.BasicTile";
    private static final String CLS_ACTIVE_TILE = "com.hrznstudio.titanium.block.tile.ActiveTile";
    private static final String CLS_FACING_COMP = "com.hrznstudio.titanium.component.sideness.IFacingComponent";
    private static final String CLS_SIDED_HANDLER = "com.hrznstudio.titanium.component.sideness.SidedHandlerComponent";

    private static final String KEY_SOURCE_FACING = "source_facing";
    private static final String KEY_SIDED = "sided_modes";
    private static final String KEY_NBT = "nbt_settings";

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
            || ReflectiveBridge.isInstance(be, CLS_BASIC_TILE)
            || ReflectiveBridge.isInstance(be, CLS_FACING_COMP)
            || ReflectiveBridge.isInstance(be, CLS_SIDED_HANDLER);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        ctx.targetHorizontalFacing().ifPresent(dir -> payload.putString(KEY_SOURCE_FACING, dir.getSerializedName()));

        CompoundTag facingModes = readFacingModes(be);
        if (!facingModes.isEmpty()) {
            payload.put(KEY_SIDED, facingModes);
            summary.put("io_sides", String.valueOf(facingModes.size()));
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
        if (!settings.isEmpty()) {
            payload.put(KEY_NBT, settings);
            summary.put("settings", String.valueOf(settings.size()));
        }

        if (payload.isEmpty() || (payload.size() == 1 && payload.contains(KEY_SOURCE_FACING))) {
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
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return ConfigDiff.incompatible("Not a Titanium-based block");
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);

        if (payload.contains(KEY_SIDED, Tag.TAG_COMPOUND)) {
            CompoundTag wantSides = payload.getCompound(KEY_SIDED);
            CompoundTag curSides = readFacingModes(be);
            for (String dirKey : wantSides.getAllKeys()) {
                Direction raw = ReflectiveBridge.parseDirection(dirKey);
                if (raw == null) continue;
                Direction mapped = options.relativeFacing() ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
                if (mapped == null) continue;
                String wantMode = wantSides.getString(dirKey);
                String curMode = curSides.getString(mapped.getSerializedName());
                if (!curMode.isEmpty() && !curMode.equals(wantMode)) {
                    changes.add(new ConfigDiff.DiffEntry("io." + mapped.getSerializedName(), curMode, wantMode));
                }
            }
        }

        if (payload.contains(KEY_NBT, Tag.TAG_COMPOUND)) {
            CompoundTag want = payload.getCompound(KEY_NBT);
            CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : want.getAllKeys()) {
                if (!SAFE_KEYS.contains(key)) continue;
                if (!cur.contains(key) || !cur.get(key).equals(want.get(key))) {
                    changes.add(new ConfigDiff.DiffEntry(key, cur.contains(key) ? "current" : "unset", "blueprint"));
                }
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
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);

        if (payload.contains(KEY_SIDED, Tag.TAG_COMPOUND)) {
            modified |= writeFacingModes(be, payload.getCompound(KEY_SIDED), srcFacing, tgtFacing, options.relativeFacing());
        }

        if (payload.contains(KEY_NBT, Tag.TAG_COMPOUND)) {
            CompoundTag patch = new CompoundTag();
            CompoundTag want = payload.getCompound(KEY_NBT);
            CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
            for (String key : want.getAllKeys()) {
                if (!SAFE_KEYS.contains(key)) continue;
                Tag val = want.get(key);
                if (val != null && (!cur.contains(key) || !cur.get(key).equals(val))) {
                    patch.put(key, val.copy());
                }
            }
            if (!patch.isEmpty()) {
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
                modified = true;
            }
        }

        if (!modified) return ApplyResult.noChange("Titanium config unchanged");
        ReflectiveBridge.invoke(be, "syncObject", new Class<?>[]{Object.class}, be);
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Titanium-based configuration");
    }

    private static CompoundTag readFacingModes(BlockEntity be) {
        CompoundTag out = new CompoundTag();
        Object modesObj = ReflectiveBridge.invoke(be, "getFacingModes").orElse(null);
        if (modesObj instanceof Map<?, ?> modes) {
            for (Map.Entry<?, ?> entry : modes.entrySet()) {
                if (entry.getKey() instanceof Enum<?> side && entry.getValue() instanceof Enum<?> mode) {
                    out.putString(side.name().toLowerCase(), mode.name());
                }
            }
        }
        return out;
    }

    private static boolean writeFacingModes(
        BlockEntity be,
        CompoundTag wantSides,
        @Nullable Direction srcFacing,
        @Nullable Direction tgtFacing,
        boolean relativeFacing
    ) {
        Object modesObj = ReflectiveBridge.invoke(be, "getFacingModes").orElse(null);
        if (!(modesObj instanceof Map<?, ?> modes) || modes.isEmpty()) {
            return false;
        }
        boolean changed = false;
        for (String dirKey : wantSides.getAllKeys()) {
            Direction raw = ReflectiveBridge.parseDirection(dirKey);
            if (raw == null) continue;
            Direction target = relativeFacing ? RelativeFacingUtil.remap(raw, srcFacing, tgtFacing) : raw;
            if (target == null) continue;
            String wantModeName = wantSides.getString(dirKey);
            for (Map.Entry<?, ?> me : modes.entrySet()) {
                if (!(me.getKey() instanceof Enum<?> sideEnum) || !(me.getValue() instanceof Enum<?> curMode)) continue;
                if (!sideEnum.name().equalsIgnoreCase(target.getSerializedName())) continue;
                Object wantMode = ReflectiveBridge.findEnumConstant(curMode.getDeclaringClass(), wantModeName).orElse(null);
                if (wantMode != null && wantMode != curMode) {
                    ReflectiveBridge.invokeAny(be, "setFacingMode", sideEnum, wantMode);
                    changed = true;
                }
                break;
            }
        }
        return changed;
    }
}
