package com.oritong.configbrush.compat.modded.dimstorage;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.CompatibilityStatus;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
import com.oritong.configbrush.compat.modded.util.ColorFrequencyHelper;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Dedicated soft-compat adapter for DimStorage 1.21.1 ({@code edivad.dimstorage.blockentities.*})
 * and legacy DimStorage builds ({@code edivad99.dimstorage.block.entity.*}).
 *
 * <p>Supports:
 * <ul>
 *   <li>DimStorage 9.1.1+ integer-channel frequency ({@code {frequency:{channel:N}}}), pure virtual.</li>
 *   <li>Legacy 3-color frequency ({@code DyeColor[3]}), enforcing anti-dupe dye consumption.</li>
 * </ul>
 */
public final class DimStorageAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "dimstorage");
    private static final String DYE_PREFIX = "ds_dye";

    private static final String PKG_DIM_NEW = "edivad.dimstorage.blockentities.";
    private static final String CLS_DIM_BASE_LEGACY = "edivad99.dimstorage.block.entity.BlockEntityBaseDim";
    private static final String PKG_DIM_LEGACY = "edivad99.dimstorage.block.entity.";

    private static final String KEY_MODE = "mode";
    private static final String MODE_CHANNEL = "channel";
    private static final String MODE_COLORS = "colors";
    private static final String KEY_CHANNEL = "channel";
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
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return false;
        }
        String name = be.getClass().getName();
        return name.startsWith(PKG_DIM_NEW)
            || name.startsWith(PKG_DIM_LEGACY)
            || ReflectiveBridge.isInstance(be, CLS_DIM_BASE_LEGACY);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        HolderLookup.Provider registries = ctx.level().registryAccess();

        // 1. Modern DimStorage 9.1.1+ integer channel ({frequency:{channel:N}})
        Integer channel = readChannel(be, registries);
        if (channel != null) {
            CompoundTag payload = new CompoundTag();
            payload.putString(KEY_MODE, MODE_CHANNEL);
            payload.putInt(KEY_CHANNEL, channel);
            Map<String, String> summary = new LinkedHashMap<>();
            summary.put("channel", String.valueOf(channel));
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

        // 2. Legacy 3-color frequency fallback
        DyeColor[] colors = readColors(be);
        if (colors == null) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_MODE, MODE_COLORS);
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
            return ConfigDiff.incompatible("Incompatible DimStorage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a DimStorage block");
        }
        CompoundTag payload = data.virtualPayload();
        String mode = payload.getString(KEY_MODE);

        if (MODE_CHANNEL.equals(mode) || payload.contains(KEY_CHANNEL)) {
            Integer current = readChannel(be, ctx.level().registryAccess());
            if (current == null) {
                return ConfigDiff.incompatible("DimStorage channel unavailable");
            }
            int desired = payload.getInt(KEY_CHANNEL);
            if (current == desired) {
                return ConfigDiff.noChange("DimStorage channel already matches");
            }
            List<ConfigDiff.DiffEntry> changes = List.of(
                new ConfigDiff.DiffEntry("channel", String.valueOf(current), String.valueOf(desired))
            );
            return ConfigDiff.compatible(changes, "Channel -> " + desired);
        }

        DyeColor[] current = readColors(be);
        DyeColor[] desired = parsePayloadColors(payload);
        if (current == null || desired == null) {
            return ConfigDiff.incompatible("DimStorage frequency unavailable");
        }
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        String[] labels = {KEY_LEFT, KEY_MIDDLE, KEY_RIGHT};
        for (int i = 0; i < 3; i++) {
            if (current[i] != desired[i]) {
                changes.add(new ConfigDiff.DiffEntry("freq." + labels[i], current[i].getName(), desired[i].getName()));
            }
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("DimStorage frequency already matches");
        }
        if (options.applyConsumables()) {
            IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
            List<ConfigDiff.MissingConsumable> missing = ColorFrequencyHelper.findMissingDyes(DYE_PREFIX, current, desired, preview);
            if (!missing.isEmpty()) {
                return ConfigDiff.partial(changes, missing, "Missing dyes for DimStorage frequency");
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
            return ApplyResult.incompatible("Incompatible DimStorage target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a DimStorage block");
        }
        CompoundTag payload = data.virtualPayload();
        String mode = payload.getString(KEY_MODE);

        if (MODE_CHANNEL.equals(mode) || payload.contains(KEY_CHANNEL)) {
            HolderLookup.Provider registries = ctx.level().registryAccess();
            Integer current = readChannel(be, registries);
            if (current == null) {
                return ApplyResult.incompatible("DimStorage channel unavailable");
            }
            int desired = payload.getInt(KEY_CHANNEL);
            if (current == desired) {
                return ApplyResult.noChange("DimStorage channel unchanged");
            }
            BrushConfigData previous = capture(ctx).orElse(null);
            if (!writeChannel(be, desired, registries)) {
                return ApplyResult.incompatible("Failed to apply DimStorage channel");
            }
            markDirtyAndSync(ctx);
            return ApplyResult.success(previous, List.of(), "Applied DimStorage channel");
        }

        DyeColor[] current = readColors(be);
        DyeColor[] desired = parsePayloadColors(payload);
        if (current == null || desired == null) {
            return ApplyResult.incompatible("DimStorage frequency unavailable");
        }
        if (current[0] == desired[0] && current[1] == desired[1] && current[2] == desired[2]) {
            return ApplyResult.noChange("DimStorage frequency unchanged");
        }
        BrushConfigData previous = capture(ctx).orElse(null);

        if (options.applyConsumables()) {
            List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
            if (!ColorFrequencyHelper.consumeDyesAllOrNothing(DYE_PREFIX, current, desired, consumables, missing)) {
                return new ApplyResult(
                    CompatibilityStatus.PARTIAL_MISSING_ITEM,
                    false,
                    null,
                    List.of(),
                    missing,
                    "Missing dyes to set DimStorage frequency"
                );
            }
        }

        if (!writeColors(be, desired)) {
            return ApplyResult.incompatible("Failed to apply DimStorage frequency");
        }
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, List.of(), "Applied DimStorage frequency");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        return List.of();
    }

    private static @Nullable Integer readChannel(BlockEntity be, HolderLookup.Provider registries) {
        Object freq = ReflectiveBridge.invoke(be, "getFrequency")
            .or(() -> ReflectiveBridge.getField(be, "frequency"))
            .orElse(null);
        if (freq != null) {
            Optional<Object> ch = ReflectiveBridge.invoke(freq, "getChannel")
                .or(() -> ReflectiveBridge.getField(freq, "channel"));
            if (ch.isPresent() && ch.get() instanceof Number n) {
                return n.intValue();
            }
        }
        CompoundTag full = ReflectiveBridge.readConfigViewNbt(be, registries).orElse(null);
        if (full != null && full.contains("frequency", Tag.TAG_COMPOUND)) {
            CompoundTag freqTag = full.getCompound("frequency");
            if (freqTag.contains("channel")) {
                return freqTag.getInt("channel");
            }
        }
        return null;
    }

    private static boolean writeChannel(BlockEntity be, int desired, HolderLookup.Provider registries) {
        Object freq = ReflectiveBridge.invoke(be, "getFrequency")
            .or(() -> ReflectiveBridge.getField(be, "frequency"))
            .orElse(null);
        if (freq != null) {
            ReflectiveBridge.invokeAny(freq, "setChannel", desired);
            ReflectiveBridge.invokeAny(be, "setFrequency", freq);
            Integer after = readChannel(be, registries);
            if (after != null && after == desired) {
                return true;
            }
        }
        ReflectiveBridge.invokeAny(be, "setChannel", desired);
        Integer after = readChannel(be, registries);
        if (after != null && after == desired) {
            return true;
        }
        CompoundTag full = ReflectiveBridge.readConfigViewNbt(be, registries).orElse(null);
        if (full != null) {
            CompoundTag freqTag = full.contains("frequency", Tag.TAG_COMPOUND)
                ? full.getCompound("frequency").copy()
                : new CompoundTag();
            freqTag.putInt("channel", desired);
            CompoundTag patch = new CompoundTag();
            patch.put("frequency", freqTag);
            ReflectiveBridge.writeConfigDeltaNbt(be, patch, registries);
            after = readChannel(be, registries);
            return after != null && after == desired;
        }
        return false;
    }

    private static @Nullable DyeColor[] readColors(BlockEntity be) {
        Object freq = ReflectiveBridge.invoke(be, "getFrequency").orElse(null);
        if (freq == null) {
            freq = ReflectiveBridge.getField(be, "frequency").orElse(null);
        }
        if (freq == null) {
            return null;
        }
        DyeColor[] result = new DyeColor[3];
        for (int i = 0; i < 3; i++) {
            Object val = ReflectiveBridge.invokeAny(freq, "getColor", i).orElse(null);
            if (val instanceof DyeColor color) {
                result[i] = color;
            } else if (val instanceof Number n) {
                result[i] = DyeColor.byId(n.intValue());
            } else if (val instanceof Enum<?> e) {
                result[i] = DyeColor.byName(e.name().toLowerCase(), null);
            }
        }
        if (result[0] == null || result[1] == null || result[2] == null) {
            return null;
        }
        return result;
    }

    private static boolean writeColors(BlockEntity be, DyeColor[] desired) {
        Object freq = ReflectiveBridge.invoke(be, "getFrequency").orElse(null);
        if (freq == null) {
            freq = ReflectiveBridge.getField(be, "frequency").orElse(null);
        }
        if (freq == null) {
            return false;
        }
        boolean any = false;
        for (int i = 0; i < 3; i++) {
            if (ReflectiveBridge.findMethodByNameAndArity(freq.getClass(), "setColor", 2).isPresent()) {
                ReflectiveBridge.invokeAny(freq, "setColor", i, desired[i]);
                any = true;
            }
        }
        if (any) {
            ReflectiveBridge.invokeAny(be, "setFrequency", freq);
        }
        return any;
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
