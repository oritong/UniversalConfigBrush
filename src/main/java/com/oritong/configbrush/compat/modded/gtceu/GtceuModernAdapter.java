package com.oritong.configbrush.compat.modded.gtceu;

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
import com.oritong.configbrush.api.RelativeFacingUtil;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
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
 * Full soft-dependency adapter for GregTech CEu Modern (1.20.1 Forge, verified against gtceu 7.5.x).
 *
 * <p>In GTCEu 1.20.1, {@code ICopyable#copyConfig} on {@code MetaMachine} and {@code PipeBlockEntity}
 * is a no-op default, whereas individual {@code CoverBehavior} instances implement {@code copyConfig} /
 * {@code pasteConfig}. This adapter reads and writes GTCEu's real machine/pipe capabilities directly:
 * <ul>
 *   <li>{@code MetaMachine} (unwrapped via {@code IMachineBlockEntity#getMetaMachine}):
 *       front facing, {@code IAutoOutputItem}, {@code IAutoOutputFluid}, {@code IMufflableMachine},
 *       {@code IControllable} (working enabled), {@code IDistinctPart}, {@code getCircuitInventory()}
 *       ghost programmed circuit, and 6-face covers</li>
 *   <li>{@code PipeBlockEntity}: {@code getConnections()}, {@code getBlockedConnections()},
 *       and 6-face covers</li>
 *   <li>6-face {@code CoverBehavior}: per-side cover item, {@code CoverDefinition} ID, and
 *       {@code cover.copyConfig(tag)} / {@code cover.pasteConfig(player, tag)} with safe survival
 *       item deduction and rollback on placement failure</li>
 * </ul>
 */
public final class GtceuModernAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "gtceu_modern");

    public static final String CLS_IMACHINE_BE = "com.gregtechceu.gtceu.api.machine.IMachineBlockEntity";
    public static final String CLS_META_MACHINE = "com.gregtechceu.gtceu.api.machine.MetaMachine";
    public static final String CLS_PIPE_BE = "com.gregtechceu.gtceu.api.blockentity.PipeBlockEntity";
    public static final String CLS_AUTO_OUTPUT_ITEM = "com.gregtechceu.gtceu.api.machine.feature.IAutoOutputItem";
    public static final String CLS_AUTO_OUTPUT_FLUID = "com.gregtechceu.gtceu.api.machine.feature.IAutoOutputFluid";
    public static final String CLS_MUFFLABLE = "com.gregtechceu.gtceu.api.machine.feature.IMufflableMachine";
    public static final String CLS_CONTROLLABLE = "com.gregtechceu.gtceu.api.capability.IControllable";
    public static final String CLS_DISTINCT_PART = "com.gregtechceu.gtceu.api.machine.feature.multiblock.IDistinctPart";
    public static final String CLS_INT_CIRCUIT = "com.gregtechceu.gtceu.common.item.IntCircuitBehaviour";
    public static final String CLS_COVER_DEF = "com.gregtechceu.gtceu.api.cover.CoverDefinition";
    public static final String CLS_GT_REGISTRIES = "com.gregtechceu.gtceu.api.registry.GTRegistries";
    public static final String COVER_SLOT_PREFIX = "gtceu_cover";

    private static final ResourceLocation PROGRAMMED_CIRCUIT_ID = new ResourceLocation("gtceu", "programmed_circuit");

    // Machine config keys
    public static final String KEY_FACING = "facing";
    public static final String KEY_ITEM_OUTPUT_SIDE = "output_direction_item";
    public static final String KEY_ITEM_AUTO_OUTPUT = "item_auto_output";
    public static final String KEY_ALLOW_ITEM_IN_FROM_OUT = "allow_input_from_output_item";
    public static final String KEY_FLUID_OUTPUT_SIDE = "output_direction_fluid";
    public static final String KEY_FLUID_AUTO_OUTPUT = "fluid_auto_output";
    public static final String KEY_ALLOW_FLUID_IN_FROM_OUT = "allow_input_from_output_fluid";
    public static final String KEY_MUFFLED = "muffled";
    public static final String KEY_WORKING_ENABLED = "working_enabled";
    public static final String KEY_DISTINCT = "distinct";
    public static final String KEY_CIRCUIT = "circuit_config";
    public static final String KEY_COVER = "cover";

    // Pipe config keys
    public static final String KEY_PIPE_CONNECTIONS = "pipe_connections";
    public static final String KEY_PIPE_BLOCKED = "pipe_blocked_connections";

    // Cover entry keys
    private static final String KEY_COVER_ITEM = "item";
    private static final String KEY_COVER_ITEM_NBT = "item_nbt";
    private static final String KEY_COVER_DEF_ID = "cover_id";
    private static final String KEY_COVER_CONFIG = "config";

    // Wrapper keys in BrushConfigData.virtualPayload()
    private static final String KEY_KIND = "kind";
    private static final String KIND_MACHINE = "machine";
    private static final String KIND_PIPE = "pipe";
    private static final String KEY_CONFIG_TAG = "config_tag";
    private static final String KEY_SOURCE_FACING = "source_facing";

    private record ResolvedTarget(Object target, boolean isMachine) {
    }

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return PRIORITY_NATIVE_MOD;
    }

    private static @Nullable ResolvedTarget resolveTarget(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return null;
        }
        if (ReflectiveBridge.isInstance(be, CLS_IMACHINE_BE)
            || ReflectiveBridge.findMethod(be.getClass(), "getMetaMachine").isPresent()) {
            Object machine = ReflectiveBridge.invoke(be, "getMetaMachine").orElse(null);
            if (machine != null && ReflectiveBridge.isInstance(machine, CLS_META_MACHINE)) {
                return new ResolvedTarget(machine, true);
            }
        }
        if (ReflectiveBridge.isInstance(be, CLS_PIPE_BE)) {
            return new ResolvedTarget(be, false);
        }
        if (ReflectiveBridge.isInstance(be, CLS_META_MACHINE)) {
            return new ResolvedTarget(be, true);
        }
        return null;
    }

    @Override
    public boolean supports(BrushContext ctx) {
        return resolveTarget(ctx) != null;
    }

    @Override
    public boolean isCompatibleTarget(BrushContext targetCtx, BrushConfigData data) {
        if (!IConfigAdapter.super.isCompatibleTarget(targetCtx, data)) {
            return false;
        }
        ResolvedTarget resolved = resolveTarget(targetCtx);
        if (resolved == null) {
            return false;
        }
        String kind = data.virtualPayload().getString(KEY_KIND);
        if (KIND_MACHINE.equals(kind)) {
            return resolved.isMachine();
        }
        if (KIND_PIPE.equals(kind)) {
            return !resolved.isMachine();
        }
        return false;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        ResolvedTarget resolved = resolveTarget(ctx);
        if (resolved == null) {
            return Optional.empty();
        }

        CompoundTag configTag = resolved.isMachine()
            ? readMachineConfig(resolved.target())
            : readPipeConfig(resolved.target());
        CompoundTag coversTag = readCovers(resolved.target());
        if (!coversTag.isEmpty()) {
            configTag.put(KEY_COVER, coversTag);
        }
        if (configTag.isEmpty()) {
            return Optional.empty();
        }

        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_KIND, resolved.isMachine() ? KIND_MACHINE : KIND_PIPE);
        payload.put(KEY_CONFIG_TAG, configTag.copy());
        if (resolved.isMachine() && configTag.contains(KEY_FACING, Tag.TAG_STRING)) {
            payload.putString(KEY_SOURCE_FACING, configTag.getString(KEY_FACING));
        }

        List<ConsumableRequirement> consumables = collectCoverRequirements(coversTag);
        Map<String, String> summary = buildSummary(resolved.isMachine(), configTag, coversTag.size());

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
        ResolvedTarget resolved = resolveTarget(ctx);
        if (resolved == null) {
            return ConfigDiff.incompatible("Not a GTCEu Modern machine or pipe");
        }

        CompoundTag currentTag = resolved.isMachine()
            ? readMachineConfig(resolved.target())
            : readPipeConfig(resolved.target());
        CompoundTag currentCovers = readCovers(resolved.target());
        if (!currentCovers.isEmpty()) {
            currentTag.put(KEY_COVER, currentCovers);
        }

        CompoundTag desiredTag = resolveEffectiveConfigTag(ctx, resolved, data, options, true);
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
        ResolvedTarget resolved = resolveTarget(ctx);
        if (resolved == null) {
            return ApplyResult.incompatible("Not a GTCEu Modern machine or pipe");
        }

        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag desiredTag = resolveEffectiveConfigTag(ctx, resolved, data, options, true);

        boolean modified = resolved.isMachine()
            ? applyMachineConfig(resolved.target(), desiredTag)
            : applyPipeConfig(resolved.target(), desiredTag);

        List<ConsumedDelta> consumedDeltas = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missingCovers = new ArrayList<>();
        if (desiredTag.contains(KEY_COVER, Tag.TAG_COMPOUND)) {
            ServerPlayer serverPlayer = ctx.player() instanceof ServerPlayer sp ? sp : null;
            boolean coverChanged = applyCovers(
                resolved.target(),
                desiredTag.getCompound(KEY_COVER),
                serverPlayer,
                options,
                consumables,
                consumedDeltas,
                missingCovers
            );
            modified |= coverChanged;
        }

        if (!modified) {
            if (!missingCovers.isEmpty()) {
                return new ApplyResult(
                    CompatibilityStatus.PARTIAL_MISSING_ITEM,
                    false,
                    null,
                    consumedDeltas,
                    missingCovers,
                    "Missing GTCEu cover items"
                );
            }
            return ApplyResult.noChange("GTCEu Modern configuration unchanged");
        }

        markDirtyAndSync(ctx);
        if (!missingCovers.isEmpty()) {
            return ApplyResult.partial(
                previous,
                consumedDeltas,
                missingCovers,
                "Applied GTCEu config (some covers missing)"
            );
        }
        return ApplyResult.success(previous, consumedDeltas, "Applied GTCEu Modern configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        if (deltas == null || deltas.isEmpty()) {
            return List.of();
        }
        ResolvedTarget resolved = resolveTarget(ctx);
        if (resolved == null) {
            return List.of();
        }
        Object coverContainer = ReflectiveBridge.invoke(resolved.target(), "getCoverContainer").orElse(null);
        if (coverContainer == null) {
            return List.of();
        }

        // Remove newly placed covers via GTCEu's native removeCover (which drops/returns the cover item once);
        // return List.of() so UndoService never double-refunds a duplicate copy.
        Player player = ctx.player();
        boolean removedAny = false;
        for (ConsumedDelta delta : deltas) {
            if (!delta.hasInsertedItem() || !delta.slotKey().startsWith(COVER_SLOT_PREFIX + ":")) {
                continue;
            }
            Direction side = parseDirection(delta.slotKey().substring(COVER_SLOT_PREFIX.length() + 1));
            if (side == null) {
                continue;
            }
            Object existing = ReflectiveBridge.invoke(
                coverContainer, "getCoverAtSide", new Class<?>[]{Direction.class}, side
            ).orElse(null);
            if (existing != null) {
                ReflectiveBridge.invoke(
                    coverContainer, "removeCover", new Class<?>[]{Direction.class, Player.class}, side, player
                );
                removedAny = true;
            }
        }
        if (removedAny) {
            markDirtyAndSync(ctx);
        }
        return List.of();
    }

    // -------------------------------------------------------------------------
    // Direct Machine / Pipe Property Readers & Writers (GTCEu 1.20.1 7.5.x)
    // -------------------------------------------------------------------------

    private static CompoundTag readMachineConfig(Object machine) {
        CompoundTag tag = new CompoundTag();

        Object frontObj = ReflectiveBridge.invoke(machine, "getFrontFacing").orElse(null);
        if (frontObj instanceof Direction front) {
            tag.putString(KEY_FACING, front.getName());
        }

        if (ReflectiveBridge.isInstance(machine, CLS_AUTO_OUTPUT_ITEM)
            || ReflectiveBridge.findMethod(machine.getClass(), "isAutoOutputItems").isPresent()) {
            Object outDir = ReflectiveBridge.invoke(machine, "getOutputFacingItems").orElse(null);
            tag.putString(KEY_ITEM_OUTPUT_SIDE, outDir instanceof Direction dir ? dir.getName() : "null");
            ReflectiveBridge.invoke(machine, "isAutoOutputItems")
                .ifPresent(v -> tag.putBoolean(KEY_ITEM_AUTO_OUTPUT, ReflectiveBridge.asBoolean(v, false)));
            ReflectiveBridge.invoke(machine, "isAllowInputFromOutputSideItems")
                .ifPresent(v -> tag.putBoolean(KEY_ALLOW_ITEM_IN_FROM_OUT, ReflectiveBridge.asBoolean(v, false)));
        }

        if (ReflectiveBridge.isInstance(machine, CLS_AUTO_OUTPUT_FLUID)
            || ReflectiveBridge.findMethod(machine.getClass(), "isAutoOutputFluids").isPresent()) {
            Object outDir = ReflectiveBridge.invoke(machine, "getOutputFacingFluids").orElse(null);
            tag.putString(KEY_FLUID_OUTPUT_SIDE, outDir instanceof Direction dir ? dir.getName() : "null");
            ReflectiveBridge.invoke(machine, "isAutoOutputFluids")
                .ifPresent(v -> tag.putBoolean(KEY_FLUID_AUTO_OUTPUT, ReflectiveBridge.asBoolean(v, false)));
            ReflectiveBridge.invoke(machine, "isAllowInputFromOutputSideFluids")
                .ifPresent(v -> tag.putBoolean(KEY_ALLOW_FLUID_IN_FROM_OUT, ReflectiveBridge.asBoolean(v, false)));
        }

        if (ReflectiveBridge.isInstance(machine, CLS_MUFFLABLE)
            || ReflectiveBridge.findMethod(machine.getClass(), "isMuffled").isPresent()) {
            ReflectiveBridge.invoke(machine, "isMuffled")
                .ifPresent(v -> tag.putBoolean(KEY_MUFFLED, ReflectiveBridge.asBoolean(v, false)));
        }

        if (ReflectiveBridge.isInstance(machine, CLS_CONTROLLABLE)
            || ReflectiveBridge.findMethod(machine.getClass(), "isWorkingEnabled").isPresent()) {
            ReflectiveBridge.invoke(machine, "isWorkingEnabled")
                .ifPresent(v -> tag.putBoolean(KEY_WORKING_ENABLED, ReflectiveBridge.asBoolean(v, true)));
        }

        if (ReflectiveBridge.isInstance(machine, CLS_DISTINCT_PART)
            || ReflectiveBridge.findMethod(machine.getClass(), "isDistinct").isPresent()) {
            ReflectiveBridge.invoke(machine, "isDistinct")
                .ifPresent(v -> tag.putBoolean(KEY_DISTINCT, ReflectiveBridge.asBoolean(v, false)));
        }

        Integer circuit = readCircuitConfig(machine);
        if (circuit != null) {
            tag.putInt(KEY_CIRCUIT, circuit);
        }

        return tag;
    }

    private static boolean applyMachineConfig(Object machine, CompoundTag desired) {
        boolean changed = false;

        if (desired.contains(KEY_FACING, Tag.TAG_STRING)) {
            Direction wantFront = parseDirection(desired.getString(KEY_FACING));
            Object curFrontObj = ReflectiveBridge.invoke(machine, "getFrontFacing").orElse(null);
            if (wantFront != null && wantFront != curFrontObj) {
                boolean valid = ReflectiveBridge.invoke(
                    machine, "isFacingValid", new Class<?>[]{Direction.class}, wantFront
                ).map(v -> ReflectiveBridge.asBoolean(v, true)).orElse(true);
                if (valid && ReflectiveBridge.findMethod(machine.getClass(), "setFrontFacing", Direction.class).isPresent()) {
                    ReflectiveBridge.invoke(machine, "setFrontFacing", new Class<?>[]{Direction.class}, wantFront);
                    changed = true;
                }
            }
        }

        if (ReflectiveBridge.isInstance(machine, CLS_AUTO_OUTPUT_ITEM)
            || ReflectiveBridge.findMethod(machine.getClass(), "setAutoOutputItems", boolean.class).isPresent()) {
            if (desired.contains(KEY_ITEM_OUTPUT_SIDE, Tag.TAG_STRING)) {
                Direction wantDir = parseDirection(desired.getString(KEY_ITEM_OUTPUT_SIDE));
                Object curDir = ReflectiveBridge.invoke(machine, "getOutputFacingItems").orElse(null);
                if (!Objects.equals(wantDir, curDir)
                    && ReflectiveBridge.findMethod(machine.getClass(), "setOutputFacingItems", Direction.class).isPresent()) {
                    ReflectiveBridge.invoke(machine, "setOutputFacingItems", new Class<?>[]{Direction.class}, wantDir);
                    changed = true;
                }
            }
            if (desired.contains(KEY_ITEM_AUTO_OUTPUT)) {
                boolean want = desired.getBoolean(KEY_ITEM_AUTO_OUTPUT);
                boolean cur = ReflectiveBridge.invoke(machine, "isAutoOutputItems")
                    .map(v -> ReflectiveBridge.asBoolean(v, false)).orElse(false);
                if (want != cur
                    && ReflectiveBridge.findMethod(machine.getClass(), "setAutoOutputItems", boolean.class).isPresent()) {
                    ReflectiveBridge.invoke(machine, "setAutoOutputItems", new Class<?>[]{boolean.class}, want);
                    changed = true;
                }
            }
            if (desired.contains(KEY_ALLOW_ITEM_IN_FROM_OUT)) {
                boolean want = desired.getBoolean(KEY_ALLOW_ITEM_IN_FROM_OUT);
                boolean cur = ReflectiveBridge.invoke(machine, "isAllowInputFromOutputSideItems")
                    .map(v -> ReflectiveBridge.asBoolean(v, false)).orElse(false);
                if (want != cur
                    && ReflectiveBridge.findMethod(machine.getClass(), "setAllowInputFromOutputSideItems", boolean.class).isPresent()) {
                    ReflectiveBridge.invoke(machine, "setAllowInputFromOutputSideItems", new Class<?>[]{boolean.class}, want);
                    changed = true;
                }
            }
        }

        if (ReflectiveBridge.isInstance(machine, CLS_AUTO_OUTPUT_FLUID)
            || ReflectiveBridge.findMethod(machine.getClass(), "setAutoOutputFluids", boolean.class).isPresent()) {
            if (desired.contains(KEY_FLUID_OUTPUT_SIDE, Tag.TAG_STRING)) {
                Direction wantDir = parseDirection(desired.getString(KEY_FLUID_OUTPUT_SIDE));
                Object curDir = ReflectiveBridge.invoke(machine, "getOutputFacingFluids").orElse(null);
                if (!Objects.equals(wantDir, curDir)
                    && ReflectiveBridge.findMethod(machine.getClass(), "setOutputFacingFluids", Direction.class).isPresent()) {
                    ReflectiveBridge.invoke(machine, "setOutputFacingFluids", new Class<?>[]{Direction.class}, wantDir);
                    changed = true;
                }
            }
            if (desired.contains(KEY_FLUID_AUTO_OUTPUT)) {
                boolean want = desired.getBoolean(KEY_FLUID_AUTO_OUTPUT);
                boolean cur = ReflectiveBridge.invoke(machine, "isAutoOutputFluids")
                    .map(v -> ReflectiveBridge.asBoolean(v, false)).orElse(false);
                if (want != cur
                    && ReflectiveBridge.findMethod(machine.getClass(), "setAutoOutputFluids", boolean.class).isPresent()) {
                    ReflectiveBridge.invoke(machine, "setAutoOutputFluids", new Class<?>[]{boolean.class}, want);
                    changed = true;
                }
            }
            if (desired.contains(KEY_ALLOW_FLUID_IN_FROM_OUT)) {
                boolean want = desired.getBoolean(KEY_ALLOW_FLUID_IN_FROM_OUT);
                boolean cur = ReflectiveBridge.invoke(machine, "isAllowInputFromOutputSideFluids")
                    .map(v -> ReflectiveBridge.asBoolean(v, false)).orElse(false);
                if (want != cur
                    && ReflectiveBridge.findMethod(machine.getClass(), "setAllowInputFromOutputSideFluids", boolean.class).isPresent()) {
                    ReflectiveBridge.invoke(machine, "setAllowInputFromOutputSideFluids", new Class<?>[]{boolean.class}, want);
                    changed = true;
                }
            }
        }

        if (desired.contains(KEY_MUFFLED)
            && (ReflectiveBridge.isInstance(machine, CLS_MUFFLABLE)
                || ReflectiveBridge.findMethod(machine.getClass(), "setMuffled", boolean.class).isPresent())) {
            boolean want = desired.getBoolean(KEY_MUFFLED);
            boolean cur = ReflectiveBridge.invoke(machine, "isMuffled")
                .map(v -> ReflectiveBridge.asBoolean(v, false)).orElse(false);
            if (want != cur) {
                ReflectiveBridge.invoke(machine, "setMuffled", new Class<?>[]{boolean.class}, want);
                changed = true;
            }
        }

        if (desired.contains(KEY_WORKING_ENABLED)
            && (ReflectiveBridge.isInstance(machine, CLS_CONTROLLABLE)
                || ReflectiveBridge.findMethod(machine.getClass(), "setWorkingEnabled", boolean.class).isPresent())) {
            boolean want = desired.getBoolean(KEY_WORKING_ENABLED);
            boolean cur = ReflectiveBridge.invoke(machine, "isWorkingEnabled")
                .map(v -> ReflectiveBridge.asBoolean(v, true)).orElse(true);
            if (want != cur) {
                ReflectiveBridge.invoke(machine, "setWorkingEnabled", new Class<?>[]{boolean.class}, want);
                changed = true;
            }
        }

        if (desired.contains(KEY_DISTINCT)
            && (ReflectiveBridge.isInstance(machine, CLS_DISTINCT_PART)
                || ReflectiveBridge.findMethod(machine.getClass(), "setDistinct", boolean.class).isPresent())) {
            boolean want = desired.getBoolean(KEY_DISTINCT);
            boolean cur = ReflectiveBridge.invoke(machine, "isDistinct")
                .map(v -> ReflectiveBridge.asBoolean(v, false)).orElse(false);
            if (want != cur) {
                ReflectiveBridge.invoke(machine, "setDistinct", new Class<?>[]{boolean.class}, want);
                changed = true;
            }
        }

        if (desired.contains(KEY_CIRCUIT, Tag.TAG_INT)) {
            int wantCircuit = desired.getInt(KEY_CIRCUIT);
            Integer curCircuit = readCircuitConfig(machine);
            if (curCircuit != null && curCircuit != wantCircuit) {
                if (writeCircuitConfig(machine, wantCircuit)) {
                    changed = true;
                }
            }
        }

        return changed;
    }

    private static @Nullable Integer readCircuitConfig(Object machine) {
        Object circuitInv = ReflectiveBridge.invoke(machine, "getCircuitInventory").orElse(null);
        if (circuitInv == null) {
            return null;
        }
        Object stackObj = ReflectiveBridge.invoke(circuitInv, "getStackInSlot", new Class<?>[]{int.class}, 0).orElse(null);
        if (!(stackObj instanceof ItemStack stack) || stack.isEmpty()) {
            return 0;
        }
        Optional<Object> cfgOpt = ReflectiveBridge.invokeStatic(
            CLS_INT_CIRCUIT, "getCircuitConfiguration", new Class<?>[]{ItemStack.class}, stack
        );
        if (cfgOpt.isPresent()) {
            return ReflectiveBridge.asInt(cfgOpt.get(), 0);
        }
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains("Configuration")) {
            return tag.getInt("Configuration");
        }
        return 0;
    }

    private static boolean writeCircuitConfig(Object machine, int config) {
        Object circuitInv = ReflectiveBridge.invoke(machine, "getCircuitInventory").orElse(null);
        if (circuitInv == null) {
            return false;
        }
        if (ReflectiveBridge.findMethod(circuitInv.getClass(), "setStackInSlot", int.class, ItemStack.class).isEmpty()) {
            return false;
        }
        ItemStack stack;
        if (config <= 0) {
            stack = ItemStack.EMPTY;
        } else {
            Object created = ReflectiveBridge.invokeStatic(
                CLS_INT_CIRCUIT, "stack", new Class<?>[]{int.class}, config
            ).orElse(null);
            if (created instanceof ItemStack s && !s.isEmpty()) {
                stack = s;
            } else {
                stack = ReflectiveBridge.stackFromId(PROGRAMMED_CIRCUIT_ID, 1);
                if (stack.isEmpty()) {
                    return false;
                }
                stack.getOrCreateTag().putInt("Configuration", config);
            }
        }
        ReflectiveBridge.invoke(
            circuitInv, "setStackInSlot", new Class<?>[]{int.class, ItemStack.class}, 0, stack
        );
        return true;
    }

    private static CompoundTag readPipeConfig(Object pipe) {
        CompoundTag tag = new CompoundTag();
        ReflectiveBridge.invoke(pipe, "getConnections")
            .ifPresent(v -> tag.putInt(KEY_PIPE_CONNECTIONS, ReflectiveBridge.asInt(v, 0)));
        ReflectiveBridge.invoke(pipe, "getBlockedConnections")
            .ifPresent(v -> tag.putInt(KEY_PIPE_BLOCKED, ReflectiveBridge.asInt(v, 0)));
        return tag;
    }

    private static boolean applyPipeConfig(Object pipe, CompoundTag desired) {
        boolean changed = false;
        if (desired.contains(KEY_PIPE_CONNECTIONS, Tag.TAG_INT)) {
            int wantMask = desired.getInt(KEY_PIPE_CONNECTIONS);
            int curMask = ReflectiveBridge.invoke(pipe, "getConnections")
                .map(v -> ReflectiveBridge.asInt(v, 0)).orElse(0);
            if (wantMask != curMask) {
                boolean hasPerSide = ReflectiveBridge.findMethod(
                    pipe.getClass(), "setConnection", Direction.class, boolean.class, boolean.class
                ).isPresent();
                if (hasPerSide) {
                    for (Direction dir : Direction.values()) {
                        int bit = 1 << dir.ordinal();
                        boolean want = (wantMask & bit) != 0;
                        boolean cur = (curMask & bit) != 0;
                        if (want != cur) {
                            ReflectiveBridge.invoke(
                                pipe,
                                "setConnection",
                                new Class<?>[]{Direction.class, boolean.class, boolean.class},
                                dir, want, false
                            );
                            changed = true;
                        }
                    }
                } else if (ReflectiveBridge.findMethod(pipe.getClass(), "setConnections", int.class).isPresent()) {
                    ReflectiveBridge.invoke(pipe, "setConnections", new Class<?>[]{int.class}, wantMask);
                    changed = true;
                }
            }
        }
        if (desired.contains(KEY_PIPE_BLOCKED, Tag.TAG_INT)) {
            int wantBlocked = desired.getInt(KEY_PIPE_BLOCKED);
            int curBlocked = ReflectiveBridge.invoke(pipe, "getBlockedConnections")
                .map(v -> ReflectiveBridge.asInt(v, 0)).orElse(0);
            if (wantBlocked != curBlocked) {
                boolean hasSetBlocked = ReflectiveBridge.findMethod(
                    pipe.getClass(), "setBlocked", Direction.class, boolean.class
                ).isPresent();
                if (hasSetBlocked) {
                    for (Direction dir : Direction.values()) {
                        int bit = 1 << dir.ordinal();
                        boolean want = (wantBlocked & bit) != 0;
                        boolean cur = (curBlocked & bit) != 0;
                        if (want != cur) {
                            ReflectiveBridge.invoke(
                                pipe, "setBlocked", new Class<?>[]{Direction.class, boolean.class}, dir, want
                            );
                            changed = true;
                        }
                    }
                } else if (ReflectiveBridge.findMethod(pipe.getClass(), "setBlockedConnections", int.class).isPresent()) {
                    ReflectiveBridge.invoke(pipe, "setBlockedConnections", new Class<?>[]{int.class}, wantBlocked);
                    changed = true;
                }
            }
        }
        return changed;
    }

    // -------------------------------------------------------------------------
    // 6-Face Cover Reader & Writer (CoverBehavior#copyConfig / pasteConfig)
    // -------------------------------------------------------------------------

    private static CompoundTag readCovers(Object target) {
        CompoundTag coversTag = new CompoundTag();
        Object coverContainer = ReflectiveBridge.invoke(target, "getCoverContainer").orElse(null);
        if (coverContainer == null) {
            return coversTag;
        }
        for (Direction dir : Direction.values()) {
            Object cover = ReflectiveBridge.invoke(
                coverContainer, "getCoverAtSide", new Class<?>[]{Direction.class}, dir
            ).orElse(null);
            if (cover == null) {
                continue;
            }
            ItemStack attachStack = resolveCoverAttachItem(cover);
            ResourceLocation itemId = ReflectiveBridge.itemId(attachStack);
            if (itemId == null) {
                continue;
            }

            CompoundTag entry = new CompoundTag();
            entry.putString(KEY_COVER_ITEM, itemId.toString());
            if (attachStack.getTag() != null && !attachStack.getTag().isEmpty()) {
                entry.put(KEY_COVER_ITEM_NBT, attachStack.getTag().copy());
            }
            ResourceLocation defId = resolveCoverDefinitionId(cover);
            if (defId != null) {
                entry.putString(KEY_COVER_DEF_ID, defId.toString());
            }
            CompoundTag cfg = new CompoundTag();
            ReflectiveBridge.invoke(cover, "copyConfig", new Class<?>[]{CompoundTag.class}, cfg);
            if (!cfg.isEmpty()) {
                entry.put(KEY_COVER_CONFIG, cfg);
            }
            coversTag.put(dir.getName(), entry);
        }
        return coversTag;
    }

    private static boolean applyCovers(
        Object target,
        CompoundTag desiredCovers,
        @Nullable ServerPlayer serverPlayer,
        ApplyOptions options,
        IConsumableProvider consumables,
        List<ConsumedDelta> consumedDeltas,
        List<ConfigDiff.MissingConsumable> missingCovers
    ) {
        Object coverContainer = ReflectiveBridge.invoke(target, "getCoverContainer").orElse(null);
        if (coverContainer == null) {
            return false;
        }
        boolean modified = false;

        for (String sideKey : desiredCovers.getAllKeys()) {
            Direction side = parseDirection(sideKey);
            if (side == null || !desiredCovers.contains(sideKey, Tag.TAG_COMPOUND)) {
                continue;
            }
            CompoundTag entry = desiredCovers.getCompound(sideKey);
            ResourceLocation wantItemId = ResourceLocation.tryParse(entry.getString(KEY_COVER_ITEM));
            if (wantItemId == null) {
                continue;
            }
            CompoundTag wantCfg = entry.contains(KEY_COVER_CONFIG, Tag.TAG_COMPOUND)
                ? entry.getCompound(KEY_COVER_CONFIG)
                : new CompoundTag();

            Object existing = ReflectiveBridge.invoke(
                coverContainer, "getCoverAtSide", new Class<?>[]{Direction.class}, side
            ).orElse(null);

            if (existing != null) {
                ResourceLocation existingItemId = ReflectiveBridge.itemId(resolveCoverAttachItem(existing));
                if (wantItemId.equals(existingItemId) && !wantCfg.isEmpty() && serverPlayer != null) {
                    CompoundTag curCfg = new CompoundTag();
                    ReflectiveBridge.invoke(existing, "copyConfig", new Class<?>[]{CompoundTag.class}, curCfg);
                    if (!curCfg.equals(wantCfg)) {
                        ReflectiveBridge.invoke(
                            existing,
                            "pasteConfig",
                            new Class<?>[]{ServerPlayer.class, CompoundTag.class},
                            serverPlayer,
                            wantCfg.copy()
                        );
                        modified = true;
                    }
                }
                continue;
            }

            // Target side is empty: installing a new physical cover requires applyConsumables=true.
            if (!options.applyConsumables()) {
                continue;
            }
            Object coverDef = resolveCoverDefinition(entry);
            if (coverDef == null) {
                continue;
            }
            boolean canPlace = ReflectiveBridge.invokeAny(coverContainer, "canPlaceCoverOnSide", coverDef, side)
                .map(v -> ReflectiveBridge.asBoolean(v, true))
                .orElse(true);
            if (!canPlace) {
                continue;
            }

            CompoundTag wantItemNbt = entry.contains(KEY_COVER_ITEM_NBT, Tag.TAG_COMPOUND)
                ? entry.getCompound(KEY_COVER_ITEM_NBT)
                : null;
            ConsumableRequirement req = new ConsumableRequirement(
                COVER_SLOT_PREFIX + ":" + side.getName(),
                wantItemId,
                false,
                1,
                wantItemNbt,
                false
            );

            ItemStack consumed;
            if (options.creativeMode() || consumables.isCreative()) {
                consumed = req.createCreativeStack(1);
            } else {
                int available = consumables.countAvailable(req);
                consumed = consumables.consume(req, 1);
                if (consumed.isEmpty()) {
                    missingCovers.add(new ConfigDiff.MissingConsumable(req, available, 1));
                    continue;
                }
                if (consumed.getCount() > 1) {
                    consumables.returnItem(consumed.copyWithCount(consumed.getCount() - 1));
                    consumed = consumed.copyWithCount(1);
                }
            }

            // Pass a copy so GTCEu never touches player inventory; refund immediately if placement fails.
            boolean placed = placeCoverOnSide(coverContainer, side, consumed.copyWithCount(1), coverDef, serverPlayer);
            Object placedCover = ReflectiveBridge.invoke(
                coverContainer, "getCoverAtSide", new Class<?>[]{Direction.class}, side
            ).orElse(null);

            if (!placed && placedCover == null) {
                if (!options.creativeMode() && !consumables.isCreative()) {
                    consumables.returnItem(consumed);
                }
                continue;
            }

            modified = true;
            if (!options.creativeMode() && !consumables.isCreative()) {
                consumedDeltas.add(ConsumedDelta.inserted(COVER_SLOT_PREFIX + ":" + side.getName(), consumed));
            }
            if (placedCover != null && !wantCfg.isEmpty() && serverPlayer != null) {
                ReflectiveBridge.invoke(
                    placedCover,
                    "pasteConfig",
                    new Class<?>[]{ServerPlayer.class, CompoundTag.class},
                    serverPlayer,
                    wantCfg.copy()
                );
            }
        }
        return modified;
    }

    private static boolean placeCoverOnSide(
        Object coverContainer,
        Direction side,
        ItemStack coverStack,
        Object coverDef,
        @Nullable ServerPlayer serverPlayer
    ) {
        Class<?> coverDefCls = ReflectiveBridge.findClass(CLS_COVER_DEF).orElse(coverDef.getClass());
        Optional<Object> res = ReflectiveBridge.invoke(
            coverContainer,
            "placeCoverOnSide",
            new Class<?>[]{Direction.class, ItemStack.class, coverDefCls, ServerPlayer.class},
            side, coverStack, coverDef, serverPlayer
        );
        if (res.isPresent()) {
            return ReflectiveBridge.asBoolean(res.get(), true);
        }
        res = ReflectiveBridge.invokeAny(coverContainer, "placeCoverOnSide", side, coverStack, coverDef, serverPlayer);
        return res.map(v -> ReflectiveBridge.asBoolean(v, true)).orElse(false);
    }

    private static ItemStack resolveCoverAttachItem(Object cover) {
        Object stackObj = ReflectiveBridge.invoke(cover, "getAttachItem").orElse(null);
        if (stackObj instanceof ItemStack stack && !stack.isEmpty()) {
            return stack;
        }
        Object def = ReflectiveBridge.getField(cover, "coverDefinition").orElse(null);
        if (def != null) {
            Object drop = ReflectiveBridge.invoke(def, "getDropItemStack").orElse(null);
            if (drop instanceof ItemStack s && !s.isEmpty()) {
                return s;
            }
        }
        return ItemStack.EMPTY;
    }

    private static @Nullable ResourceLocation resolveCoverDefinitionId(Object cover) {
        Object def = ReflectiveBridge.getField(cover, "coverDefinition").orElse(null);
        if (def == null) {
            return null;
        }
        Object idObj = ReflectiveBridge.invoke(def, "getId").orElse(null);
        return idObj instanceof ResourceLocation rl ? rl : null;
    }

    private static @Nullable Object resolveCoverDefinition(CompoundTag entry) {
        ResourceLocation defId = ResourceLocation.tryParse(entry.getString(KEY_COVER_DEF_ID));
        if (defId == null) {
            defId = ResourceLocation.tryParse(entry.getString(KEY_COVER_ITEM));
        }
        if (defId == null) {
            return null;
        }
        Object coversReg = ReflectiveBridge.getStaticField(CLS_GT_REGISTRIES, "COVERS").orElse(null);
        if (coversReg == null) {
            return null;
        }
        Object def = ReflectiveBridge.invoke(coversReg, "get", new Class<?>[]{Object.class}, defId).orElse(null);
        return def != null ? def : ReflectiveBridge.invokeAny(coversReg, "get", defId).orElse(null);
    }

    private static List<ConsumableRequirement> collectCoverRequirements(CompoundTag coversTag) {
        if (coversTag == null || coversTag.isEmpty()) {
            return List.of();
        }
        Map<ResourceLocation, CompoundTag> sampleNbts = new LinkedHashMap<>();
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();
        for (String sideKey : coversTag.getAllKeys()) {
            if (!coversTag.contains(sideKey, Tag.TAG_COMPOUND)) {
                continue;
            }
            CompoundTag entry = coversTag.getCompound(sideKey);
            ResourceLocation id = ResourceLocation.tryParse(entry.getString(KEY_COVER_ITEM));
            if (id == null) {
                continue;
            }
            if (entry.contains(KEY_COVER_ITEM_NBT, Tag.TAG_COMPOUND)) {
                sampleNbts.putIfAbsent(id, entry.getCompound(KEY_COVER_ITEM_NBT));
            }
            counts.merge(id, 1, Integer::sum);
        }
        List<ConsumableRequirement> out = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Integer> e : counts.entrySet()) {
            out.add(new ConsumableRequirement(
                COVER_SLOT_PREFIX + ":" + e.getKey(),
                e.getKey(),
                false,
                e.getValue(),
                sampleNbts.get(e.getKey()),
                false
            ));
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // Relative Facing, Diffing, and Summary Helpers
    // -------------------------------------------------------------------------

    private static CompoundTag resolveEffectiveConfigTag(
        BrushContext ctx,
        ResolvedTarget resolved,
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

        if (options.relativeFacing() && resolved.isMachine()) {
            Direction sourceFacing = parseDirection(payload.getString(KEY_SOURCE_FACING));
            Direction targetFacing = ReflectiveBridge.invoke(resolved.target(), "getFrontFacing")
                .filter(Direction.class::isInstance)
                .map(Direction.class::cast)
                .or(() -> ctx.targetHorizontalFacing())
                .orElse(null);
            if (sourceFacing != null && targetFacing != null && sourceFacing != targetFacing) {
                desired.putString(KEY_FACING, targetFacing.getName());
                remapDirectionField(desired, KEY_ITEM_OUTPUT_SIDE, sourceFacing, targetFacing);
                remapDirectionField(desired, KEY_FLUID_OUTPUT_SIDE, sourceFacing, targetFacing);
                if (desired.contains(KEY_COVER, Tag.TAG_COMPOUND)) {
                    desired.put(KEY_COVER, remapCoverSides(desired.getCompound(KEY_COVER), sourceFacing, targetFacing));
                }
            }
        }
        return desired;
    }

    private static CompoundTag remapCoverSides(CompoundTag covers, Direction sourceFacing, Direction targetFacing) {
        CompoundTag remapped = new CompoundTag();
        for (String sideKey : covers.getAllKeys()) {
            Direction side = parseDirection(sideKey);
            if (side == null) {
                continue;
            }
            Direction rotated = RelativeFacingUtil.remap(side, sourceFacing, targetFacing);
            remapped.put(rotated.getName(), covers.get(sideKey).copy());
        }
        return remapped;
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

    private static Map<String, String> buildSummary(boolean isMachine, CompoundTag tag, int coverCount) {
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
            if (tag.contains(KEY_DISTINCT)) {
                summary.put("distinct", String.valueOf(tag.getBoolean(KEY_DISTINCT)));
            }
        } else {
            if (tag.contains(KEY_PIPE_CONNECTIONS)) {
                summary.put("connections", Integer.toBinaryString(tag.getInt(KEY_PIPE_CONNECTIONS)));
            }
        }
        if (coverCount > 0) {
            summary.put("covers", String.valueOf(coverCount));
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
            if (KEY_COVER.equals(key) && desired.contains(KEY_COVER, Tag.TAG_COMPOUND)) {
                CompoundTag wantCovers = desired.getCompound(KEY_COVER);
                CompoundTag curCovers = current.contains(KEY_COVER, Tag.TAG_COMPOUND)
                    ? current.getCompound(KEY_COVER)
                    : new CompoundTag();
                for (String side : wantCovers.getAllKeys()) {
                    CompoundTag w = wantCovers.getCompound(side);
                    boolean hasCur = curCovers.contains(side, Tag.TAG_COMPOUND);
                    if (!hasCur) {
                        if (compareCovers) {
                            changes.add(new ConfigDiff.DiffEntry("cover." + side, "none", "blueprint"));
                        }
                        continue;
                    }
                    CompoundTag c = curCovers.getCompound(side);
                    if (w.getString(KEY_COVER_ITEM).equals(c.getString(KEY_COVER_ITEM))
                        && !Objects.equals(c.getCompound(KEY_COVER_CONFIG), w.getCompound(KEY_COVER_CONFIG))) {
                        changes.add(new ConfigDiff.DiffEntry("cover." + side, "current", "blueprint"));
                    }
                }
                continue;
            }
            // Only diff keys that the target machine actually supports (present in current)
            if (!current.contains(key)) {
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
