package com.oritong.configbrush.compat.modded.enderstorage;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
import com.oritong.configbrush.compat.modded.util.ColorFrequencyHelper;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Dedicated soft-compat adapter for Ender Storage 1.21.1.
 *
 * <p>Syncs the 3-color {@code Frequency} (left/middle/right {@code DyeColor} channels) on Ender
 * Chests and Ender Tanks. When {@code options.applyConsumables()} is true in survival mode,
 * requires 1 matching vanilla dye per changed channel ({@code allowPartial = false}, all-or-nothing).
 * Applied dyes are never refunded on undo to prevent dye duping.
 */
public final class EnderStorageAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "enderstorage");
    private static final String DYE_PREFIX = "es_dye";

    private static final String CLS_TILE_FREQ = "codechicken.enderstorage.tile.TileFrequencyOwner";
    private static final String CLS_FREQUENCY = "codechicken.enderstorage.api.Frequency";
    private static final String KEY_LEFT = "left";
    private static final String KEY_MIDDLE = "middle";
    private static final String KEY_RIGHT = "right";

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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_TILE_FREQ);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        DyeColor[] colors = readColors(be);
        if (colors == null) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_LEFT, colors[0].getName());
        payload.putString(KEY_MIDDLE, colors[1].getName());
        payload.putString(KEY_RIGHT, colors[2].getName());

        List<ConsumableRequirement> consumables = ColorFrequencyHelper.buildRequirements(DYE_PREFIX, colors);
        Map<String, String> summary = new LinkedHashMap<>();
        summary.put("frequency", ColorFrequencyHelper.formatTriplet(colors));

        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            consumables,
            summary
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Ender Storage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not an Ender Storage block");
        }
        DyeColor[] current = readColors(be);
        DyeColor[] desired = parsePayloadColors(data.virtualPayload());
        if (current == null || desired == null) {
            return ConfigDiff.incompatible("Ender Storage frequency unavailable");
        }
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        String[] labels = {KEY_LEFT, KEY_MIDDLE, KEY_RIGHT};
        for (int i = 0; i < 3; i++) {
            if (current[i] != desired[i]) {
                changes.add(new ConfigDiff.DiffEntry("freq." + labels[i], current[i].getName(), desired[i].getName()));
            }
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Ender Storage frequency already matches");
        }
        if (options.applyConsumables()) {
            IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
            List<ConfigDiff.MissingConsumable> missing = ColorFrequencyHelper.findMissingDyes(DYE_PREFIX, current, desired, preview);
            if (!missing.isEmpty()) {
                return ConfigDiff.partial(changes, missing, "Missing dyes for Ender Storage frequency");
            }
        }
        return ConfigDiff.compatible(changes, "Frequency -> " + ColorFrequencyHelper.formatTriplet(desired));
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Ender Storage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not an Ender Storage block");
        }
        DyeColor[] current = readColors(be);
        DyeColor[] desired = parsePayloadColors(data.virtualPayload());
        if (current == null || desired == null) {
            return ApplyResult.incompatible("Ender Storage frequency unavailable");
        }
        if (current[0] == desired[0] && current[1] == desired[1] && current[2] == desired[2]) {
            return ApplyResult.noChange("Ender Storage frequency unchanged");
        }
        BrushConfigData previous = capture(ctx).orElse(null);

        if (options.applyConsumables()) {
            List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
            if (!ColorFrequencyHelper.consumeDyesAllOrNothing(DYE_PREFIX, current, desired, consumables, missing)) {
                return new ApplyResult(
                    com.oritong.configbrush.api.CompatibilityStatus.PARTIAL_MISSING_ITEM,
                    false,
                    null,
                    List.of(),
                    missing,
                    "Missing dyes to set Ender Storage frequency"
                );
            }
        }

        if (!writeColors(be, desired)) {
            return ApplyResult.incompatible("Failed to apply Ender Storage frequency");
        }
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, List.of(), "Applied Ender Storage frequency");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        // Dyes applied to color channels are non-extractable so undo can never dupe dyes.
        return List.of();
    }

    private static @Nullable DyeColor[] readColors(BlockEntity be) {
        Object freq = ReflectiveBridge.invoke(be, "getFrequency").orElse(null);
        if (freq == null) {
            freq = ReflectiveBridge.getField(be, "frequency").orElse(null);
        }
        if (freq == null) {
            return null;
        }
        DyeColor left = extractColor(freq, "getLeft", "left");
        DyeColor middle = extractColor(freq, "getMiddle", "middle");
        DyeColor right = extractColor(freq, "getRight", "right");
        if (left == null || middle == null || right == null) {
            return null;
        }
        return new DyeColor[]{left, middle, right};
    }

    private static @Nullable DyeColor extractColor(Object freq, String getter, String field) {
        Object val = ReflectiveBridge.invoke(freq, getter).orElse(null);
        if (val == null) {
            val = ReflectiveBridge.getField(freq, field).orElse(null);
        }
        if (val instanceof DyeColor color) {
            return color;
        }
        if (val instanceof Enum<?> e) {
            return DyeColor.byName(e.name().toLowerCase(), null);
        }
        return null;
    }

    private static boolean writeColors(BlockEntity be, DyeColor[] desired) {
        Class<?> freqCls = ReflectiveBridge.findClass(CLS_FREQUENCY).orElse(null);
        if (freqCls == null) {
            return false;
        }
        try {
            Object existing = ReflectiveBridge.invoke(be, "getFrequency").orElse(null);
            Object leftArg = convertColorArg(freqCls, existing, "left", desired[0]);
            Object midArg = convertColorArg(freqCls, existing, "middle", desired[1]);
            Object rightArg = convertColorArg(freqCls, existing, "right", desired[2]);
            if (leftArg == null || midArg == null || rightArg == null) {
                return false;
            }
            Object newFreq = null;
            for (Constructor<?> ctor : freqCls.getConstructors()) {
                if (ctor.getParameterCount() == 3) {
                    newFreq = ctor.newInstance(leftArg, midArg, rightArg);
                    break;
                }
            }
            if (newFreq == null) {
                return false;
            }
            // Preserve owner if present
            if (existing != null) {
                Object owner = ReflectiveBridge.getField(existing, "owner").orElse(null);
                if (owner != null) {
                    ReflectiveBridge.setField(newFreq, "owner", owner);
                }
            }
            ReflectiveBridge.invokeAny(be, "setFreq", newFreq);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static @Nullable Object convertColorArg(Class<?> freqCls, @Nullable Object existing, String field, DyeColor color) {
        Object sample = existing != null ? ReflectiveBridge.getField(existing, field).orElse(null) : null;
        if (sample instanceof DyeColor) {
            return color;
        }
        if (sample instanceof Enum<?> e) {
            return ReflectiveBridge.findEnumConstant(e.getDeclaringClass(), color.name()).orElse(null);
        }
        return color;
    }

    private static @Nullable DyeColor[] parsePayloadColors(CompoundTag payload) {
        DyeColor l = ColorFrequencyHelper.parseColor(payload.getString(KEY_LEFT));
        DyeColor m = ColorFrequencyHelper.parseColor(payload.getString(KEY_MIDDLE));
        DyeColor r = ColorFrequencyHelper.parseColor(payload.getString(KEY_RIGHT));
        if (l == null || m == null || r == null) {
            return null;
        }
        return new DyeColor[]{l, m, r};
    }
}
