package com.oritong.configbrush.compat.datapack;

import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.WhitelistRuleSpec;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Dynamic {@link IConfigAdapter} driven by a validated {@link WhitelistRuleSpec} loaded from datapack JSON.
 */
public final class DatapackWhitelistAdapter implements IConfigAdapter {
    private final WhitelistRuleSpec rule;
    private final Set<ResourceLocation> targetBlocks;
    private final List<TagKey<Block>> targetBlockTags;
    private final String displayLabel;

    public DatapackWhitelistAdapter(WhitelistRuleSpec rule) {
        this.rule = Objects.requireNonNull(rule, "rule must not be null");
        this.targetBlocks = new HashSet<>(rule.targetBlocks());
        this.targetBlockTags = rule.targetBlockTags().stream()
            .map(id -> TagKey.create(Registries.BLOCK, id))
            .toList();
        this.displayLabel = rule.displayName().isBlank()
            ? prettifyRuleName(rule.ruleId())
            : rule.displayName();
    }

    public WhitelistRuleSpec rule() {
        return rule;
    }

    @Override
    public ResourceLocation id() {
        return rule.ruleId();
    }

    @Override
    public int priority() {
        return rule.priority();
    }

    @Override
    public boolean supports(BrushContext ctx) {
        if (ctx.blockEntity() == null) {
            return false;
        }
        if (targetBlocks.contains(ctx.blockId())) {
            return true;
        }
        for (TagKey<Block> tagKey : targetBlockTags) {
            if (ctx.state().is(tagKey)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isCompatibleNamespace(String targetNamespace, String sourceNamespace) {
        // Blocks explicitly grouped under the same WhitelistRuleSpec may interoperate.
        return true;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        if (!supports(ctx) || ctx.blockEntity() == null) {
            return Optional.empty();
        }
        return captureFromBlockEntity(ctx, ctx.blockEntity());
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data) || ctx.blockEntity() == null) {
            return ConfigDiff.incompatible("Incompatible config for rule " + rule.ruleId());
        }

        HolderLookup.Provider registries = ctx.level().registryAccess();
        CompoundTag currentRaw = ctx.blockEntity().saveWithoutMetadata(registries);
        CompoundTag incomingPayload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        try {
            for (String path : rule.allowedNbtPaths()) {
                Optional<Tag> incomingOpt = NbtPathAccessor.readPath(incomingPayload, path);
                if (incomingOpt.isEmpty()) {
                    continue;
                }
                comparedAny = true;
                Tag sanitized = WhitelistSecurityValidator.sanitizeTag(
                    incomingOpt.get(),
                    rule.stripItemCounts(),
                    rule.maxCollectionSize()
                );
                Optional<Tag> currentOpt = NbtPathAccessor.readPath(currentRaw, path);
                if (currentOpt.isEmpty() || !currentOpt.get().equals(sanitized)) {
                    changes.add(new ConfigDiff.DiffEntry(
                        path,
                        currentOpt.map(DatapackWhitelistAdapter::shortTagPreview).orElse("<unset>"),
                        shortTagPreview(sanitized)
                    ));
                }
            }
        } catch (IllegalArgumentException ex) {
            return ConfigDiff.incompatible("Rejected by security cap: " + ex.getMessage());
        }

        if (!comparedAny) {
            return ConfigDiff.incompatible("No matching whitelisted fields in blueprint");
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Whitelisted fields unchanged");
        }
        return ConfigDiff.compatible(changes, changes.size() + " field(s) updated");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        BlockEntity be = ctx.blockEntity();
        if (!isCompatibleTarget(ctx, data) || be == null) {
            return ApplyResult.incompatible("Incompatible config for rule " + rule.ruleId());
        }

        HolderLookup.Provider registries = ctx.level().registryAccess();
        CompoundTag currentRaw = be.saveWithoutMetadata(registries);
        CompoundTag merged = currentRaw.copy();
        CompoundTag incomingPayload = data.virtualPayload();

        boolean hasAnyWhitelistedField = false;
        for (String path : rule.allowedNbtPaths()) {
            if (NbtPathAccessor.readPath(incomingPayload, path).isPresent()) {
                hasAnyWhitelistedField = true;
                break;
            }
        }
        if (!hasAnyWhitelistedField) {
            return ApplyResult.incompatible("No matching whitelisted fields in blueprint");
        }

        BrushConfigData previousSnapshot = captureFromBlockEntity(ctx, be).orElse(null);

        int changed;
        try {
            changed = NbtPathAccessor.overlayWhitelisted(merged, incomingPayload, rule);
        } catch (IllegalArgumentException ex) {
            ConfigBrushMod.LOGGER.warn("Rejected datapack apply for rule {} at {}: {}", rule.ruleId(), ctx.pos(), ex.getMessage());
            return ApplyResult.incompatible("Rejected by security cap: " + ex.getMessage());
        }

        if (changed == 0) {
            return ApplyResult.noChange("Whitelisted fields unchanged");
        }

        be.loadCustomOnly(merged, registries);
        markDirtyAndSync(ctx);
        return ApplyResult.success(previousSnapshot, displayLabel + " (" + changed + " field(s))");
    }

    private Optional<BrushConfigData> captureFromBlockEntity(BrushContext ctx, BlockEntity be) {
        HolderLookup.Provider registries = ctx.level().registryAccess();
        CompoundTag raw = be.saveWithoutMetadata(registries);
        CompoundTag subset;
        try {
            subset = NbtPathAccessor.extractWhitelisted(raw, rule);
        } catch (IllegalArgumentException ex) {
            ConfigBrushMod.LOGGER.warn("Rejected datapack capture for rule {} at {}: {}", rule.ruleId(), ctx.pos(), ex.getMessage());
            return Optional.empty();
        }
        if (subset.isEmpty()) {
            return Optional.empty();
        }

        Map<String, String> summary = new LinkedHashMap<>();
        summary.put("rule", rule.ruleId().toString());
        summary.put("paths", String.valueOf(rule.allowedNbtPaths().size()));

        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            id(),
            ctx.blockId(),
            displayLabel,
            subset,
            List.of(),
            summary
        ));
    }

    private static String shortTagPreview(Tag tag) {
        String raw = tag.getAsString();
        return raw.length() <= 24 ? raw : raw.substring(0, 23) + "…";
    }

    private static String prettifyRuleName(ResourceLocation id) {
        String path = id.getPath();
        int slash = path.lastIndexOf('/');
        String base = slash >= 0 ? path.substring(slash + 1) : path;
        return base.replace('_', ' ');
    }
}
