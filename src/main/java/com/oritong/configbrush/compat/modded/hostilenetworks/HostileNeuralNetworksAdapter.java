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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Dedicated soft-compat adapter for Hostile Neural Networks 1.21.1.
 *
 * <p>Targets Loot Fabricator ({@code LootFabTileEntity}): batch-syncs selected output drop
 * choices per data model ({@code savedSelections} / {@code selectedDrops} and {@code currentSel}).
 * Never copies prediction matrices, energy, or crafted output items.
 */
public final class HostileNeuralNetworksAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "hostilenetworks");
    private static final String CLS_LOOT_FAB = "dev.shadowsoffire.hostilenetworks.tile.LootFabTileEntity";

    private static final String KEY_SELECTIONS = "saved_selections";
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
        if (full.contains("saved_selections", Tag.TAG_COMPOUND)) {
            payload.put(KEY_SELECTIONS, full.getCompound("saved_selections").copy());
        } else if (full.contains("selectedDrops", Tag.TAG_COMPOUND)) {
            payload.put(KEY_SELECTIONS, full.getCompound("selectedDrops").copy());
        } else if (full.contains("savedSelections", Tag.TAG_COMPOUND)) {
            payload.put(KEY_SELECTIONS, full.getCompound("savedSelections").copy());
        }

        if (full.contains("currentSel")) {
            payload.putInt(KEY_CURRENT_SEL, full.getInt("currentSel"));
            summary.put("selection", String.valueOf(full.getInt("currentSel")));
        } else {
            Object cur = ReflectiveBridge.getField(be, "currentSel").orElse(null);
            if (cur instanceof Number n) {
                payload.putInt(KEY_CURRENT_SEL, n.intValue());
                summary.put("selection", String.valueOf(n.intValue()));
            }
        }

        if (payload.contains(KEY_SELECTIONS, Tag.TAG_COMPOUND)) {
            summary.put("models", String.valueOf(payload.getCompound(KEY_SELECTIONS).size()));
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
            String curKey = cur.contains("saved_selections", Tag.TAG_COMPOUND) ? "saved_selections"
                : cur.contains("selectedDrops", Tag.TAG_COMPOUND) ? "selectedDrops" : "savedSelections";
            CompoundTag curSel = cur.getCompound(curKey);
            for (String modelId : wantSel.getAllKeys()) {
                int wantIdx = wantSel.getInt(modelId);
                int curIdx = curSel.contains(modelId) ? curSel.getInt(modelId) : -1;
                if (wantIdx != curIdx) {
                    changes.add(new ConfigDiff.DiffEntry("model." + modelId, String.valueOf(curIdx), String.valueOf(wantIdx)));
                }
            }
        }

        if (payload.contains(KEY_CURRENT_SEL)) {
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
        if (!payload.contains(KEY_SELECTIONS, Tag.TAG_COMPOUND) && !payload.contains(KEY_CURRENT_SEL)) {
            return ApplyResult.incompatible("Loot Fabricator blueprint has no recognized fields");
        }
        CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be, ctx.level().registryAccess()).orElse(new CompoundTag());
        boolean modified = false;

        if (payload.contains(KEY_SELECTIONS, Tag.TAG_COMPOUND)) {
            String targetKey = cur.contains("saved_selections", Tag.TAG_COMPOUND) ? "saved_selections"
                : cur.contains("selectedDrops", Tag.TAG_COMPOUND) ? "selectedDrops" : "saved_selections";
            CompoundTag merged = cur.contains(targetKey, Tag.TAG_COMPOUND)
                ? cur.getCompound(targetKey).copy()
                : new CompoundTag();
            CompoundTag want = payload.getCompound(KEY_SELECTIONS);
            boolean selChanged = false;
            for (String modelId : want.getAllKeys()) {
                int wantIdx = want.getInt(modelId);
                if (!merged.contains(modelId) || merged.getInt(modelId) != wantIdx) {
                    merged.putInt(modelId, wantIdx);
                    selChanged = true;
                }
            }
            if (selChanged) {
                CompoundTag patch = new CompoundTag();
                patch.put(targetKey, merged);
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, ctx.level().registryAccess());
                modified = true;
            }
        }

        if (payload.contains(KEY_CURRENT_SEL)) {
            int wantIdx = payload.getInt(KEY_CURRENT_SEL);
            if (ReflectiveBridge.findMethodByNameAndArity(be.getClass(), "setSelection", 1).isPresent()) {
                ReflectiveBridge.invokeAny(be, "setSelection", wantIdx);
                modified = true;
            } else if (ReflectiveBridge.setField(be, "currentSel", wantIdx)) {
                modified = true;
            }
        }

        if (!modified) {
            return ApplyResult.noChange("Loot Fabricator unchanged");
        }
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Loot Fabricator selection");
    }
}
