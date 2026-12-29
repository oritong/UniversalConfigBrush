package com.oritong.configbrush.compat.modded.gtceu;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
import com.oritong.configbrush.api.RelativeFacingUtil;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Full soft-dependency adapter for GregTech CEu Modern (1.20.1 Forge).
 *
 * <p>Bridges GTCEu's native {@code ICopyable} API ({@code copyConfig} / {@code pasteConfig} /
 * {@code getItemsRequiredToPaste}) for:
 * <ul>
 *   <li>{@code MetaMachine}: facing, item/fluid auto-output directions &amp; flags,
 *       allow input from output side, muffled state, programmed circuit index, and 6-face covers</li>
 *   <li>{@code PipeBlockEntity}: pipe connections, blocked connections, and 6-face covers</li>
 * </ul>
 *
 * <p>Machines, hatches, and covers implementing {@code IDataStickInteractable} (such as ME Input Bus,
 * ME Input Hatch, ME Pattern Buffer / Proxy, Computer Monitor Cover, and Wireless Transmitter Cover)
 * are handled natively as a virtual Data Stick (闪存) via {@link GtceuDataStickBridge}.
 */
public final class GtceuModernAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "gtceu_modern");

    public static final String CLS_ICOPYABLE = "com.gregtechceu.gtceu.api.blockentity.ICopyable";
    public static final String CLS_IMACHINE_BE = "com.gregtechceu.gtceu.api.machine.IMachineBlockEntity";
    public static final String CLS_META_MACHINE = "com.gregtechceu.gtceu.api.machine.MetaMachine";
    public static final String CLS_PIPE_BE = "com.gregtechceu.gtceu.api.blockentity.PipeBlockEntity";
    public static final String COVER_SLOT_PREFIX = "gtceu_cover";

    // Native MetaMachine.copyConfig NBT keys
    public static final String KEY_FACING = "facing";
    public static final String KEY_ITEM_OUTPUT_SIDE = "output_direction_item";
    public static final String KEY_ITEM_AUTO_OUTPUT = "item_auto_output";
    public static final String KEY_ALLOW_ITEM_IN_FROM_OUT = "allow_input_from_output_item";
    public static final String KEY_FLUID_OUTPUT_SIDE = "output_direction_fluid";
    public static final String KEY_FLUID_AUTO_OUTPUT = "fluid_auto_output";
    public static final String KEY_ALLOW_FLUID_IN_FROM_OUT = "allow_input_from_output_fluid";
    public static final String KEY_MUFFLED = "muffled";
    public static final String KEY_CIRCUIT = "circuit_config";
    public static final String KEY_COVER = "cover";

    // Native PipeBlockEntity.copyConfig NBT keys
    public static final String KEY_PIPE_CONNECTIONS = "pipe_connections";
    public static final String KEY_PIPE_BLOCKED = "pipe_blocked_connections";

    // Wrapper keys in BrushConfigData.virtualPayload()
    private static final String KEY_KIND = "kind";
    private static final String KIND_MACHINE = "machine";
    private static final String KIND_PIPE = "pipe";
    private static final String KEY_CONFIG_TAG = "config_tag";
    private static final String KEY_SOURCE_FACING = "source_facing";

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return PRIORITY_NATIVE_MOD;
    }

    private static @Nullable Object resolveCopyableTarget(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return null;
        }
        // In GTCEu Modern 1.20.1, machines live inside IMachineBlockEntity#getMetaMachine(), not as BlockEntity subclasses.
        if (ReflectiveBridge.isInstance(be, CLS_IMACHINE_BE)) {
            Object machine = ReflectiveBridge.invoke(be, "getMetaMachine").orElse(null);
            if (machine != null
                && ReflectiveBridge.isInstance(machine, CLS_ICOPYABLE)
                && ReflectiveBridge.isInstance(machine, CLS_META_MACHINE)) {
                return machine;
            }
        }
        if (ReflectiveBridge.isInstance(be, CLS_ICOPYABLE)
            && (ReflectiveBridge.isInstance(be, CLS_META_MACHINE)
                || ReflectiveBridge.isInstance(be, CLS_PIPE_BE))) {
            return be;
        }
        return null;
    }

    @Override
    public boolean supports(BrushContext ctx) {
        return resolveCopyableTarget(ctx) != null;
    }

    @Override
    public boolean isCompatibleTarget(BrushContext targetCtx, BrushConfigData data) {
        if (!IConfigAdapter.super.isCompatibleTarget(targetCtx, data)) {
            return false;
        }
        Object target = resolveCopyableTarget(targetCtx);
        if (target == null) {
            return false;
        }
        String kind = data.virtualPayload().getString(KEY_KIND);
        if (KIND_MACHINE.equals(kind)) {
            return ReflectiveBridge.isInstance(target, CLS_META_MACHINE);
        }
        if (KIND_PIPE.equals(kind)) {
            return ReflectiveBridge.isInstance(target, CLS_PIPE_BE);
        }
        return false;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        Object target = resolveCopyableTarget(ctx);
        if (target == null) {
            return Optional.empty();
        }

        boolean isMachine = ReflectiveBridge.isInstance(target, CLS_META_MACHINE);
        CompoundTag configTag = new CompoundTag();
        ReflectiveBridge.invoke(target, "copyConfig", new Class<?>[]{CompoundTag.class}, configTag);
        if (configTag.isEmpty()) {
            return Optional.empty();
        }

        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_KIND, isMachine ? KIND_MACHINE : KIND_PIPE);
        payload.put(KEY_CONFIG_TAG, configTag.copy());
        if (isMachine && configTag.contains(KEY_FACING, Tag.TAG_STRING)) {
            payload.putString(KEY_SOURCE_FACING, configTag.getString(KEY_FACING));
        }

        List<ConsumableRequirement> consumables = collectRequiredCovers(target);
        Map<String, String> summary = buildSummary(isMachine, configTag, consumables.size());

        BrushConfigData candidate = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            consumables,
            summary
        );
        return candidate.hasEffectiveConfig() ? Optional.of(candidate) : Optional.empty();
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible GTCEu Modern target");
        }
        Object target = resolveCopyableTarget(ctx);
        if (target == null) {
            return ConfigDiff.incompatible("Not a GTCEu Modern machine or pipe");
        }

        CompoundTag currentTag = new CompoundTag();
        ReflectiveBridge.invoke(target, "copyConfig", new Class<?>[]{CompoundTag.class}, currentTag);
        CompoundTag desiredTag = resolveEffectiveConfigTag(ctx, data, options, true);

        List<ConfigDiff.DiffEntry> changes = diffConfigTags(currentTag, desiredTag, options.applyConsumables());
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("GTCEu Modern configuration already matches");
        }
        return ConfigDiff.compatible(changes, "GTCEu Modern configuration ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(
        BrushContext ctx,
        BrushConfigData data,
        ApplyOptions options,
        IConsumableProvider consumables
    ) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible GTCEu Modern target");
        }
        Object target = resolveCopyableTarget(ctx);
        if (target == null) {
            return ApplyResult.incompatible("Not a GTCEu Modern machine or pipe");
        }
        if (!(ctx.player() instanceof ServerPlayer serverPlayer)) {
            return ApplyResult.incompatible("Server player required for GTCEu Modern paste");
        }

        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag currentTag = new CompoundTag();
        ReflectiveBridge.invoke(target, "copyConfig", new Class<?>[]{CompoundTag.class}, currentTag);

        boolean applyCovers = options.applyConsumables() && !data.consumables().isEmpty();
        boolean partialMissingCover = false;
        List<ConsumedDelta> consumedDeltas = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missingCovers = new ArrayList<>();

        if (applyCovers) {
            if (!options.creativeMode()) {
                for (ConsumableRequirement req : data.consumables()) {
                    int available = consumables.countAvailable(req);
                    if (available < req.count()) {
                        missingCovers.add(new ConfigDiff.MissingConsumable(req, available, req.count()));
                    }
                }
            }
            if (!missingCovers.isEmpty()) {
                applyCovers = false;
                partialMissingCover = true;
            }
        }

        CompoundTag toPaste = resolveEffectiveConfigTag(ctx, data, options, applyCovers);
        List<ConfigDiff.DiffEntry> changes = diffConfigTags(currentTag, toPaste, applyCovers);
        if (changes.isEmpty()) {
            return partialMissingCover
                ? ApplyResult.partial(previous, List.of(), missingCovers, "Missing GTCEu cover items")
                : ApplyResult.noChange("GTCEu Modern configuration unchanged");
        }

        if (applyCovers && !options.creativeMode()) {
            for (ConsumableRequirement req : data.consumables()) {
                ItemStack extracted = consumables.consume(req, req.count());
                if (extracted.isEmpty() || extracted.getCount() < req.count()) {
                    if (!extracted.isEmpty()) {
                        consumables.returnItem(extracted);
                    }
                    for (ConsumedDelta delta : consumedDeltas) {
                        if (delta.hasInsertedItem()) {
                            consumables.returnItem(delta.removedFromPlayer());
                        }
                    }
                    consumedDeltas.clear();
                    missingCovers.add(new ConfigDiff.MissingConsumable(req, extracted.getCount(), req.count()));
                    toPaste = resolveEffectiveConfigTag(ctx, data, options, false);
                    partialMissingCover = true;
                    break;
                }
                consumedDeltas.add(ConsumedDelta.inserted(
                    COVER_SLOT_PREFIX + ":" + req.itemOrTagId(),
                    extracted
                ));
            }
        }

        ReflectiveBridge.invoke(
            target,
            "pasteConfig",
            new Class<?>[]{ServerPlayer.class, CompoundTag.class},
            serverPlayer,
            toPaste
        );
        markDirtyAndSync(ctx);

        if (partialMissingCover) {
            return ApplyResult.partial(
                previous,
                consumedDeltas,
                missingCovers,
                "Applied GTCEu config (skipped covers: missing items)"
            );
        }
        return ApplyResult.success(previous, consumedDeltas, "Applied GTCEu Modern configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        // GTCEu cover replacement drops/removes covers via pasteConfig on undo snapshot restore.
        return List.of();
    }

    private static CompoundTag resolveEffectiveConfigTag(
        BrushContext ctx,
        BrushConfigData data,
        ApplyOptions options,
        boolean includeCovers
    ) {
        CompoundTag payload = data.virtualPayload();
        CompoundTag desired = payload.contains(KEY_CONFIG_TAG, Tag.TAG_COMPOUND)
            ? payload.getCompound(KEY_CONFIG_TAG).copy()
            : new CompoundTag();

        if (!includeCovers) {
            desired.remove(KEY_COVER);
        }

        if (options.relativeFacing() && KIND_MACHINE.equals(payload.getString(KEY_KIND))) {
            Direction sourceFacing = parseDirection(payload.getString(KEY_SOURCE_FACING));
            Direction targetFacing = ctx.targetHorizontalFacing().orElse(null);
            if (sourceFacing != null && targetFacing != null && sourceFacing != targetFacing) {
                desired.putString(KEY_FACING, targetFacing.getName());
                remapDirectionField(desired, KEY_ITEM_OUTPUT_SIDE, sourceFacing, targetFacing);
                remapDirectionField(desired, KEY_FLUID_OUTPUT_SIDE, sourceFacing, targetFacing);
            }
        }
        return desired;
    }

    private static void remapDirectionField(
        CompoundTag tag,
        String key,
        Direction sourceFacing,
        Direction targetFacing
    ) {
        if (!tag.contains(key, Tag.TAG_STRING)) {
            return;
        }
        Direction dir = parseDirection(tag.getString(key));
        if (dir == null) {
            return;
        }
        Direction rotated = RelativeFacingUtil.remap(dir, sourceFacing, targetFacing);
        tag.putString(key, rotated.getName());
    }

    private static @Nullable Direction parseDirection(@Nullable String name) {
        if (name == null || name.isEmpty() || "null".equalsIgnoreCase(name)) {
            return null;
        }
        return Direction.byName(name);
    }

    @SuppressWarnings("unchecked")
    private static List<ConsumableRequirement> collectRequiredCovers(Object copyableTarget) {
        Object res = ReflectiveBridge.invoke(copyableTarget, "getItemsRequiredToPaste").orElse(null);
        if (!(res instanceof List<?> rawList) || rawList.isEmpty()) {
            return List.of();
        }
        Map<ResourceLocation, ItemStack> aggregated = new LinkedHashMap<>();
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        for (Object elem : rawList) {
            if (elem instanceof ItemStack stack && !stack.isEmpty()) {
                ResourceLocation id = ReflectiveBridge.itemId(stack);
                if (id == null) {
                    continue;
                }
                aggregated.putIfAbsent(id, stack.copy());
                counts.merge(id, stack.getCount(), Integer::sum);
            }
        }
        List<ConsumableRequirement> out = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Integer> entry : counts.entrySet()) {
            ItemStack sample = aggregated.get(entry.getKey());
            out.add(new ConsumableRequirement(
                COVER_SLOT_PREFIX + ":" + entry.getKey(),
                entry.getKey(),
                false,
                entry.getValue(),
                sample.getTag(),
                false
            ));
        }
        return out;
    }

    private static Map<String, String> buildSummary(boolean isMachine, CompoundTag tag, int coverItemKinds) {
        Map<String, String> summary = new LinkedHashMap<>();
        if (isMachine) {
            if (tag.contains(KEY_CIRCUIT)) {
                summary.put("circuit", String.valueOf(tag.getInt(KEY_CIRCUIT)));
            }
            if (tag.contains(KEY_ITEM_AUTO_OUTPUT)) {
                summary.put("item_auto_out", String.valueOf(tag.getBoolean(KEY_ITEM_AUTO_OUTPUT)));
            }
            if (tag.contains(KEY_FLUID_AUTO_OUTPUT)) {
                summary.put("fluid_auto_out", String.valueOf(tag.getBoolean(KEY_FLUID_AUTO_OUTPUT)));
            }
            if (tag.contains(KEY_MUFFLED)) {
                summary.put("muffled", String.valueOf(tag.getBoolean(KEY_MUFFLED)));
            }
        } else {
            if (tag.contains(KEY_PIPE_CONNECTIONS)) {
                summary.put("connections", Integer.toBinaryString(tag.getInt(KEY_PIPE_CONNECTIONS)));
            }
        }
        if (coverItemKinds > 0) {
            summary.put("covers", String.valueOf(coverItemKinds));
        }
        return summary;
    }

    private static List<ConfigDiff.DiffEntry> diffConfigTags(
        CompoundTag current,
        CompoundTag desired,
        boolean compareCovers
    ) {
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        for (String key : desired.getAllKeys()) {
            if (KEY_COVER.equals(key) && !compareCovers) {
                continue;
            }
            Tag wantVal = desired.get(key);
            Tag curVal = current.get(key);
            if (!Objects.equals(curVal, wantVal)) {
                changes.add(new ConfigDiff.DiffEntry(
                    key,
                    curVal == null ? "unset" : curVal.getAsString(),
                    wantVal == null ? "unset" : wantVal.getAsString()
                ));
            }
        }
        return changes;
    }
}
