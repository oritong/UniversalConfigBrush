package com.oritong.configbrush.compat.modded.hostilenetworks;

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
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Dedicated soft-compat adapter for Hostile Neural Networks 1.21.1.
 *
 * <p>Targets Loot Fabricator ({@code LootFabTileEntity}): batch-syncs selected output drop
 * choices per data model ({@code saved_selections} / {@code selectedDrops} / {@code savedSelections},
 * preserving full structured tags such as {@code {entries:[I;2],mode:"fixed"}} as well as legacy
 * int indices) and active selection ({@code selection} / {@code currentSel}).
 * Never copies prediction matrices, energy, or crafted output items.
 */
public final class HostileNeuralNetworksAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "hostilenetworks");
    private static final String CLS_LOOT_FAB = "dev.shadowsoffire.hostilenetworks.tile.LootFabTileEntity";

    private static final String KEY_SELECTIONS = "saved_selections";
    private static final String KEY_SELECTION_TAG = "selection_tag";
    private static final String KEY_CURRENT_SEL = "current_sel";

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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_LOOT_FAB);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        CompoundTag full = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        String selKey = resolveSelectionsKey(full);
        if (selKey != null) {
            CompoundTag selCopy = full.getCompound(selKey).copy();
            payload.put(KEY_SELECTIONS, selCopy);
            summary.put("models", String.valueOf(selCopy.size()));
        }

        if (full.contains("selection")) {
            Tag selTag = full.get("selection");
            if (selTag != null) {
                payload.put(KEY_SELECTION_TAG, selTag.copy());
                summary.put("selection", formatTagBrief(selTag));
            }
        } else if (full.contains("currentSel")) {
            payload.putInt(KEY_CURRENT_SEL, full.getInt("currentSel"));
            summary.put("selection", String.valueOf(full.getInt("currentSel")));
        } else {
            Object cur = ReflectiveBridge.getField(be, "currentSel").orElse(null);
            if (cur instanceof Number n) {
                payload.putInt(KEY_CURRENT_SEL, n.intValue());
                summary.put("selection", String.valueOf(n.intValue()));
            }
        }

        if (payload.isEmpty()) {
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
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Hostile Neural Networks target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a Hostile Neural Networks Loot Fabricator");
        }
        CompoundTag payload = data.virtualPayload();
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        if (payload.contains(KEY_SELECTIONS, Tag.TAG_COMPOUND)) {
            comparedAny = true;
            CompoundTag wantSel = payload.getCompound(KEY_SELECTIONS);
            String curKey = resolveSelectionsKey(cur);
            CompoundTag curSel = curKey != null ? cur.getCompound(curKey) : new CompoundTag();
            Set<String> allModels = new LinkedHashSet<>(wantSel.getAllKeys());
            allModels.addAll(curSel.getAllKeys());
            for (String modelId : allModels) {
                Tag wantTag = wantSel.get(modelId);
                Tag curTag = curSel.get(modelId);
                if (!tagsEqual(curTag, wantTag)) {
                    changes.add(new ConfigDiff.DiffEntry(
                        "model." + modelId,
                        formatTagBrief(curTag),
                        formatTagBrief(wantTag)
                    ));
                }
            }
        }

        if (payload.contains(KEY_SELECTION_TAG)) {
            comparedAny = true;
            Tag wantTag = payload.get(KEY_SELECTION_TAG);
            Tag curTag = cur.get("selection");
            if (!tagsEqual(curTag, wantTag)) {
                changes.add(new ConfigDiff.DiffEntry("selection", formatTagBrief(curTag), formatTagBrief(wantTag)));
            }
        } else if (payload.contains(KEY_CURRENT_SEL)) {
            comparedAny = true;
            int wantIdx = payload.getInt(KEY_CURRENT_SEL);
            int curIdx = cur.contains("currentSel") ? cur.getInt("currentSel")
                : ReflectiveBridge.asInt(ReflectiveBridge.getField(be, "currentSel").orElse(-1), -1);
            if (curIdx != wantIdx) {
                changes.add(new ConfigDiff.DiffEntry("current_sel", String.valueOf(curIdx), String.valueOf(wantIdx)));
            }
        }

        if (!comparedAny) {
            return ConfigDiff.incompatible("Loot Fabricator blueprint has no recognized fields");
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Loot Fabricator selections already match");
        }
        return ConfigDiff.compatible(changes, "Loot Fabricator ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Hostile Neural Networks target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a Hostile Neural Networks Loot Fabricator");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        if (!payload.contains(KEY_SELECTIONS, Tag.TAG_COMPOUND)
            && !payload.contains(KEY_SELECTION_TAG)
            && !payload.contains(KEY_CURRENT_SEL)) {
            return ApplyResult.incompatible("Loot Fabricator blueprint has no recognized fields");
        }
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        CompoundTag patch = new CompoundTag();
        boolean modified = false;

        if (payload.contains(KEY_SELECTIONS, Tag.TAG_COMPOUND)) {
            String targetKey = resolveSelectionsKey(cur);
            if (targetKey == null) {
                targetKey = "saved_selections";
            }
            CompoundTag curSel = cur.contains(targetKey, Tag.TAG_COMPOUND)
                ? cur.getCompound(targetKey)
                : new CompoundTag();
            CompoundTag wantSel = payload.getCompound(KEY_SELECTIONS);
            if (!curSel.equals(wantSel)) {
                patch.put(targetKey, wantSel.copy());
            }
        }

        if (payload.contains(KEY_SELECTION_TAG)) {
            Tag wantTag = payload.get(KEY_SELECTION_TAG);
            Tag curTag = cur.get("selection");
            if (wantTag != null && !tagsEqual(curTag, wantTag)) {
                patch.put("selection", wantTag.copy());
            }
        }

        if (!patch.isEmpty()) {
            ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
            modified = true;
        }

        if (!payload.contains(KEY_SELECTION_TAG) && payload.contains(KEY_CURRENT_SEL)) {
            int wantIdx = payload.getInt(KEY_CURRENT_SEL);
            int curIdx = cur.contains("currentSel") ? cur.getInt("currentSel")
                : ReflectiveBridge.asInt(ReflectiveBridge.getField(be, "currentSel").orElse(-1), -1);
            if (curIdx != wantIdx) {
                if (ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "setSelection", 1).isPresent()) {
                    ReflectiveBridge.invokeAny(be, "setSelection", wantIdx);
                    modified = true;
                } else if (ReflectiveBridge.setField(be, "currentSel", wantIdx)) {
                    modified = true;
                }
            }
        }

        if (!modified) {
            return ApplyResult.noChange("Loot Fabricator unchanged");
        }
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Loot Fabricator selection");
    }

    private static @Nullable String resolveSelectionsKey(CompoundTag nbt) {
        if (nbt.contains("saved_selections", Tag.TAG_COMPOUND)) return "saved_selections";
        if (nbt.contains("selectedDrops", Tag.TAG_COMPOUND)) return "selectedDrops";
        if (nbt.contains("savedSelections", Tag.TAG_COMPOUND)) return "savedSelections";
        return null;
    }

    private static boolean tagsEqual(@Nullable Tag a, @Nullable Tag b) {
        if (a == null) return b == null;
        return a.equals(b);
    }

    private static String formatTagBrief(@Nullable Tag tag) {
        if (tag == null) return "none";
        if (tag instanceof CompoundTag c && c.contains("entries")) {
            return c.get("entries").getAsString();
        }
        return tag.getAsString();
    }
}
