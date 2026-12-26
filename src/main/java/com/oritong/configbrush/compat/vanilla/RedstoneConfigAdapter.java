package com.oritong.configbrush.compat.vanilla;

import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ComparatorMode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Vanilla 1.21 redstone block state adapter for {@link RepeaterBlock}, {@link ComparatorBlock},
 * and {@link NoteBlock}.
 */
public final class RedstoneConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ConfigBrushMod.id("vanilla_redstone");

    private static final String KEY_KIND = "kind";
    private static final String KEY_DELAY = "delay";
    private static final String KEY_MODE = "mode";
    private static final String KEY_NOTE = "note";

    private static final String KIND_REPEATER = "repeater";
    private static final String KIND_COMPARATOR = "comparator";
    private static final String KIND_NOTEBLOCK = "noteblock";

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return PRIORITY_VANILLA;
    }

    @Override
    public boolean supports(BrushContext ctx) {
        return classify(ctx.state()) != null;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        String kind = classify(ctx.state());
        if (kind == null) {
            return Optional.empty();
        }
        return Optional.of(snapshot(ctx, kind));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        String targetKind = classify(ctx.state());
        if (targetKind == null) {
            return ConfigDiff.incompatible("Target is not a supported redstone block");
        }
        if (!ID.equals(data.adapterId())) {
            return ConfigDiff.incompatible("Incompatible config for redstone block");
        }

        CompoundTag payload = data.virtualPayload();
        String sourceKind = payload.getString(KEY_KIND);
        if (!targetKind.equals(sourceKind)) {
            return ConfigDiff.incompatible("Mismatched redstone block type (" + sourceKind + " -> " + targetKind + ")");
        }

        BlockState state = ctx.state();
        return switch (targetKind) {
            case KIND_REPEATER -> {
                int current = state.getValue(RepeaterBlock.DELAY);
                int desired = clamp(payload.getInt(KEY_DELAY), 1, 4);
                if (current == desired) {
                    yield ConfigDiff.noChange("Repeater delay unchanged");
                }
                yield ConfigDiff.compatible(
                    List.of(new ConfigDiff.DiffEntry(KEY_DELAY, current + "t", desired + "t")),
                    "Delay " + current + "t -> " + desired + "t"
                );
            }
            case KIND_COMPARATOR -> {
                ComparatorMode current = state.getValue(ComparatorBlock.MODE);
                ComparatorMode desired = parseComparatorMode(payload.getString(KEY_MODE));
                if (current == desired) {
                    yield ConfigDiff.noChange("Comparator mode unchanged");
                }
                yield ConfigDiff.compatible(
                    List.of(new ConfigDiff.DiffEntry(KEY_MODE, current.getSerializedName(), desired.getSerializedName())),
                    "Mode " + current.getSerializedName() + " -> " + desired.getSerializedName()
                );
            }
            case KIND_NOTEBLOCK -> {
                int current = state.getValue(NoteBlock.NOTE);
                int desired = clamp(payload.getInt(KEY_NOTE), 0, 24);
                if (current == desired) {
                    yield ConfigDiff.noChange("Note Block pitch unchanged");
                }
                yield ConfigDiff.compatible(
                    List.of(new ConfigDiff.DiffEntry(KEY_NOTE, String.valueOf(current), String.valueOf(desired))),
                    "Note " + current + " -> " + desired
                );
            }
            default -> ConfigDiff.incompatible("Unsupported redstone block type");
        };
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        String targetKind = classify(ctx.state());
        if (targetKind == null) {
            return ApplyResult.incompatible("Target is not a supported redstone block");
        }
        if (!ID.equals(data.adapterId())) {
            return ApplyResult.incompatible("Incompatible config for redstone block");
        }

        CompoundTag payload = data.virtualPayload();
        String sourceKind = payload.getString(KEY_KIND);
        if (!targetKind.equals(sourceKind)) {
            return ApplyResult.incompatible("Mismatched redstone block type (" + sourceKind + " -> " + targetKind + ")");
        }

        BlockState state = ctx.state();
        BlockState updated = switch (targetKind) {
            case KIND_REPEATER -> {
                int desired = clamp(payload.getInt(KEY_DELAY), 1, 4);
                yield state.setValue(RepeaterBlock.DELAY, desired);
            }
            case KIND_COMPARATOR -> {
                ComparatorMode desired = parseComparatorMode(payload.getString(KEY_MODE));
                yield state.setValue(ComparatorBlock.MODE, desired);
            }
            case KIND_NOTEBLOCK -> {
                int desired = clamp(payload.getInt(KEY_NOTE), 0, 24);
                yield state.setValue(NoteBlock.NOTE, desired);
            }
            default -> state;
        };

        if (updated.equals(state)) {
            return ApplyResult.noChange("Redstone block state unchanged");
        }

        BrushConfigData previous = snapshot(ctx, targetKind);
        ctx.level().setBlock(ctx.pos(), updated, Block.UPDATE_ALL);
        return ApplyResult.success(previous, formatLabel(updated, targetKind));
    }

    private BrushConfigData snapshot(BrushContext ctx, String kind) {
        BlockState state = ctx.state();
        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_KIND, kind);

        Map<String, String> summary = new LinkedHashMap<>();
        summary.put("type", kind);

        switch (kind) {
            case KIND_REPEATER -> {
                int delay = state.getValue(RepeaterBlock.DELAY);
                payload.putInt(KEY_DELAY, delay);
                summary.put(KEY_DELAY, delay + " tick" + (delay == 1 ? "" : "s"));
            }
            case KIND_COMPARATOR -> {
                ComparatorMode mode = state.getValue(ComparatorBlock.MODE);
                payload.putString(KEY_MODE, mode.getSerializedName());
                summary.put(KEY_MODE, mode.getSerializedName());
            }
            case KIND_NOTEBLOCK -> {
                int note = state.getValue(NoteBlock.NOTE);
                payload.putInt(KEY_NOTE, note);
                summary.put(KEY_NOTE, String.valueOf(note));
            }
            default -> {
            }
        }

        return new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            formatLabel(state, kind),
            payload,
            List.of(),
            summary
        );
    }

    private static String classify(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof RepeaterBlock) {
            return KIND_REPEATER;
        }
        if (block instanceof ComparatorBlock) {
            return KIND_COMPARATOR;
        }
        if (block instanceof NoteBlock) {
            return KIND_NOTEBLOCK;
        }
        return null;
    }

    private static ComparatorMode parseComparatorMode(String raw) {
        return "subtract".equalsIgnoreCase(raw) ? ComparatorMode.SUBTRACT : ComparatorMode.COMPARE;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String formatLabel(BlockState state, String kind) {
        return switch (kind) {
            case KIND_REPEATER -> {
                int delay = state.getValue(RepeaterBlock.DELAY);
                yield "Repeater · " + delay + (delay == 1 ? " tick" : " ticks");
            }
            case KIND_COMPARATOR -> {
                ComparatorMode mode = state.getValue(ComparatorBlock.MODE);
                yield "Comparator · " + (mode == ComparatorMode.SUBTRACT ? "Subtract" : "Compare");
            }
            case KIND_NOTEBLOCK -> "Note Block · Note " + state.getValue(NoteBlock.NOTE);
            default -> "Redstone";
        };
    }
}
