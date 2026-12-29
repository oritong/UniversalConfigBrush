package com.oritong.configbrush.compat.modded.mi;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import com.oritong.configbrush.compat.modded.util.UpgradeSyncHelper;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Native soft-compat adapter for Modern Industrialization 1.21.1
 * (verified directly against Modern-Industrialization-1.21.x source).
 *
 * <p>Supports {@code MachineBlockEntity} and {@code PipeBlockEntity}:
 * <ul>
 *   <li>Virtual: {@code OrientationComponent} (output facing with relative facing, auto-extract items/fluids),
 *       {@code ConfigurableItemStack} / {@code ConfigurableFluidStack} slot locks &amp; adjusted capacity caps,
 *       Redstone module polarity via {@code RedstoneControlModuleItem#isRequiresLowSignal/setRequiresLowSignal},
 *       item/fluid pipe priorities, whitelist/blacklist &amp; ghost filters (counts stripped to 1).</li>
 *   <li>Physical consumables (anti-dupe, real extraction on undo): {@code UpgradeComponent},
 *       {@code RedstoneControlComponent}, {@code OverdriveComponent}, {@code CasingComponent},
 *       and item pipe {@code upgradeStack}.</li>
 * </ul>
 */
public final class ModernIndustrializationAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "modern_industrialization");

    private static final String CLS_MACHINE_BE = "aztech.modern_industrialization.machines.MachineBlockEntity";
    private static final String CLS_PIPE_BE = "aztech.modern_industrialization.pipes.impl.PipeBlockEntity";
    private static final String CLS_PIPE_NODE = "aztech.modern_industrialization.pipes.api.PipeNetworkNode";
    private static final String CLS_PIPE_BLOCK = "aztech.modern_industrialization.pipes.impl.PipeBlock";
    private static final String CLS_ITEM_NODE = "aztech.modern_industrialization.pipes.item.ItemNetworkNode";
    private static final String CLS_FLUID_NODE = "aztech.modern_industrialization.pipes.fluid.FluidNetworkNode";
    private static final String CLS_UPGRADE_COMP = "aztech.modern_industrialization.machines.components.UpgradeComponent";
    private static final String CLS_REDSTONE_COMP = "aztech.modern_industrialization.machines.components.RedstoneControlComponent";
    private static final String CLS_OVERDRIVE_COMP = "aztech.modern_industrialization.machines.components.OverdriveComponent";
    private static final String CLS_CASING_COMP = "aztech.modern_industrialization.machines.components.CasingComponent";
    private static final String CLS_ACTIVE_SHAPE_COMP = "aztech.modern_industrialization.machines.components.ActiveShapeComponent";
    private static final String CLS_REDSTONE_ITEM = "aztech.modern_industrialization.items.RedstoneControlModuleItem";
    private static final String CLS_PIPE_ENDPOINT = "aztech.modern_industrialization.pipes.api.PipeEndpointType";

    private static final String SLOT_UPGRADE_PREFIX = "mi_upgrade";
    private static final String SLOT_REDSTONE = "mi_redstone_module";
    private static final String SLOT_OVERDRIVE = "mi_overdrive_module";
    private static final String SLOT_CASING = "mi_casing_upgrade";
    private static final String SLOT_PIPE_UPGRADE_PREFIX = "mi_pipe_upgrade";

    private static final String KEY_KIND = "kind";
    private static final String KIND_MACHINE = "machine";
    private static final String KIND_PIPE = "pipe";
    private static final String KEY_SOURCE_FACING = "source_facing";
    private static final String KEY_OUTPUT_DIR = "output_dir";
    private static final String KEY_EXTRACT_ITEMS = "extract_items";
    private static final String KEY_EXTRACT_FLUIDS = "extract_fluids";
    private static final String KEY_ITEM_SLOTS = "item_slots";
    private static final String KEY_FLUID_SLOTS = "fluid_slots";
    private static final String KEY_REDSTONE_LOW = "redstone_low_signal";
    private static final String KEY_UPGRADE_ITEM = "upgrade_item";
    private static final String KEY_UPGRADE_COUNT = "upgrade_count";
    private static final String KEY_REDSTONE_MODULE = "redstone_module";
    private static final String KEY_OVERDRIVE_MODULE = "overdrive_module";
    private static final String KEY_CASING_ITEM = "casing_item";
    private static final String KEY_ACTIVE_SHAPE = "active_shape";
    private static final String KEY_PIPE_KIND = "pipe_kind";
    private static final String PIPE_KIND_ITEM = "item";
    private static final String PIPE_KIND_FLUID = "fluid";
    private static final String KEY_PIPE_HEAD = "pipe_head";
    private static final String KEY_ITEM_PIPES = "item_pipes";
    private static final String KEY_FLUID_PIPES = "fluid_pipes";
    private static final double HIT_SURFACE_EPS_SQ = 1.0E-4D;
    private static final double HIT_NEARBY_EPS_SQ = 0.0625D * 0.0625D;

    /**
     * Pure geometric candidate corresponding to one MI {@code PipeVoxelShape} in block-local space.
     * Exposed package-privately for deterministic unit testing without MI on the test classpath.
     */
    record PipePartCandidate(
        Object rawPartShape,
        @Nullable Object pipeType,
        @Nullable String pipeTypeId,
        @Nullable Direction direction,
        boolean opensGui,
        List<AABB> localBoxes,
        AABB localBounds
    ) {
        double boundsVolume() {
            return localBounds.getXsize() * localBounds.getYsize() * localBounds.getZsize();
        }
    }

    /**
     * Resolved sub-block target inside a {@code PipeBlockEntity} following MI's own
     * multi-pipe stacking geometry ({@code getPartShapes()} / {@code PipeBlock.getHitPart}).
     */
    record ResolvedPipeTarget(
        @Nullable Object pipeType,
        @Nullable String pipeTypeId,
        @Nullable Object node,
        @Nullable Object connection,
        @Nullable Direction direction,
        boolean opensGui,
        boolean itemPipe,
        boolean fluidPipe,
        List<AABB> worldBoxes
    ) {
        boolean isConfigurableHead() {
            return opensGui && direction != null && (itemPipe || fluidPipe);
        }

        @Nullable String pipeKind() {
            if (itemPipe) return PIPE_KIND_ITEM;
            if (fluidPipe) return PIPE_KIND_FLUID;
            return null;
        }
    }

    private static final Set<String> MI_ECOSYSTEM_NAMESPACES = Set.of(
        "modern_industrialization",
        "extended_industrialization",
        "industrialization_overdrive"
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
        if (be == null) {
            return false;
        }
        return ReflectiveBridge.isInstance(be, CLS_MACHINE_BE)
            || ReflectiveBridge.isInstance(be, CLS_PIPE_BE);
    }

    @Override
    public List<AABB> getPreviewBoxes(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !ReflectiveBridge.isInstance(be, CLS_PIPE_BE)) {
            return List.of();
        }
        ResolvedPipeTarget target = resolvePipeTarget(ctx, be, null);
        if (target != null && !target.worldBoxes().isEmpty()) {
            return target.worldBoxes();
        }
        return List.of();
    }

    @Override
    public @Nullable Object previewTargetKey(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !ReflectiveBridge.isInstance(be, CLS_PIPE_BE)) {
            return null;
        }
        ResolvedPipeTarget target = resolvePipeTarget(ctx, be, null);
        if (target == null) {
            return "mi_pipe:none";
        }
        String typeKey = target.pipeTypeId() != null ? target.pipeTypeId() : "unknown";
        String dirKey = target.direction() != null ? target.direction().getSerializedName() : "center";
        return "mi_pipe:" + typeKey + ":" + dirKey + ":" + target.opensGui();
    }

    @Override
    public boolean canCapturePreview(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return false;
        }
        if (ReflectiveBridge.isInstance(be, CLS_MACHINE_BE)) {
            return true;
        }
        if (ReflectiveBridge.isInstance(be, CLS_PIPE_BE)) {
            ResolvedPipeTarget target = resolvePipeTarget(ctx, be, null);
            return target != null && target.isConfigurableHead();
        }
        return false;
    }

    @Override
    public String previewTargetLabel(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be != null && ReflectiveBridge.isInstance(be, CLS_PIPE_BE)) {
            ResolvedPipeTarget target = resolvePipeTarget(ctx, be, null);
            if (target != null && target.isConfigurableHead()) {
                return resolvePipeDisplayName(ctx, target);
            }
        }
        return IConfigAdapter.super.previewTargetLabel(ctx);
    }

    @Override
    public boolean isCompatibleNamespace(String targetNamespace, String sourceNamespace) {
        if (IConfigAdapter.super.isCompatibleNamespace(targetNamespace, sourceNamespace)) {
            return true;
        }
        return MI_ECOSYSTEM_NAMESPACES.contains(targetNamespace)
            && MI_ECOSYSTEM_NAMESPACES.contains(sourceNamespace);
    }

    @Override
    public boolean isCompatibleTarget(BrushContext targetCtx, BrushConfigData data) {
        if (!IConfigAdapter.super.isCompatibleTarget(targetCtx, data)) {
            return false;
        }
        BlockEntity be = targetCtx.blockEntity();
        if (be == null) {
            return false;
        }
        String kind = data.virtualPayload().getString(KEY_KIND);
        if (KIND_PIPE.equals(kind)) {
            return ReflectiveBridge.isInstance(be, CLS_PIPE_BE);
        }
        if (KIND_MACHINE.equals(kind)) {
            return ReflectiveBridge.isInstance(be, CLS_MACHINE_BE);
        }
        return false;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        if (ReflectiveBridge.isInstance(be, CLS_PIPE_BE)) {
            return capturePipe(ctx, be);
        }
        return captureMachine(ctx, be);
    }

    private Optional<BrushConfigData> captureMachine(BrushContext ctx, BlockEntity be) {
        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_KIND, KIND_MACHINE);
        Map<String, String> summary = new LinkedHashMap<>();
        List<ConsumableRequirement> consumables = new ArrayList<>();

        // 1. OrientationComponent
        Object orientation = ReflectiveBridge.getField(be, "orientation").orElse(null);
        if (orientation != null) {
            Object facing = ReflectiveBridge.getField(orientation, "facingDirection").orElse(null);
            if (facing instanceof Direction dir) {
                payload.putString(KEY_SOURCE_FACING, dir.getSerializedName());
            }
            Object params = ReflectiveBridge.getField(orientation, "params").orElse(null);
            boolean hasOutput = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(params, "hasOutput").orElse(false), false);
            if (hasOutput) {
                Object outDir = ReflectiveBridge.getField(orientation, "outputDirection").orElse(null);
                if (outDir instanceof Direction dir) {
                    payload.putString(KEY_OUTPUT_DIR, dir.getSerializedName());
                    summary.put("output", dir.getSerializedName());
                }
            }
            boolean hasExtItems = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(params, "hasExtractItems").orElse(false), false);
            boolean hasExtFluids = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(params, "hasExtractFluids").orElse(false), false);
            if (hasExtItems) {
                boolean ext = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(orientation, "extractItems").orElse(false), false);
                payload.putBoolean(KEY_EXTRACT_ITEMS, ext);
                summary.put("auto_items", String.valueOf(ext));
            }
            if (hasExtFluids) {
                boolean ext = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(orientation, "extractFluids").orElse(false), false);
                payload.putBoolean(KEY_EXTRACT_FLUIDS, ext);
                summary.put("auto_fluids", String.valueOf(ext));
            }
        }

        // 2. ConfigurableItemStack / ConfigurableFluidStack slot locks & capacity limits (pure virtual!)
        Object miInv = ReflectiveBridge.invoke(be, "getInventory").orElse(null);
        if (miInv != null) {
            Object itemStacksObj = ReflectiveBridge.invoke(miInv, "getItemStacks").orElse(null);
            if (itemStacksObj instanceof List<?> stacks) {
                ListTag list = new ListTag();
                int lockedCount = 0;
                for (int i = 0; i < stacks.size(); i++) {
                    Object slot = stacks.get(i);
                    CompoundTag entry = new CompoundTag();
                    entry.putInt("slot", i);
                    boolean locked = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(slot, "playerLocked").orElse(false), false);
                    entry.putBoolean("locked", locked);
                    Object inst = ReflectiveBridge.getField(slot, "lockedInstance").orElse(null);
                    if (locked && inst instanceof Item item) {
                        entry.putString("item", BuiltInRegistries.ITEM.getKey(item).toString());
                        lockedCount++;
                    }
                    int adjCap = ReflectiveBridge.asInt(ReflectiveBridge.getField(slot, "adjustedCapacity").orElse(64), 64);
                    entry.putInt("adj_cap", adjCap);
                    list.add(entry);
                }
                if (!list.isEmpty()) {
                    payload.put(KEY_ITEM_SLOTS, list);
                    if (lockedCount > 0) summary.put("locked_items", String.valueOf(lockedCount));
                }
            }
            Object fluidStacksObj = ReflectiveBridge.invoke(miInv, "getFluidStacks").orElse(null);
            if (fluidStacksObj instanceof List<?> stacks) {
                ListTag list = new ListTag();
                int lockedCount = 0;
                for (int i = 0; i < stacks.size(); i++) {
                    Object slot = stacks.get(i);
                    CompoundTag entry = new CompoundTag();
                    entry.putInt("slot", i);
                    boolean locked = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(slot, "playerLocked").orElse(false), false);
                    entry.putBoolean("locked", locked);
                    Object inst = ReflectiveBridge.getField(slot, "lockedInstance").orElse(null);
                    if (locked && inst instanceof Fluid fluid) {
                        entry.putString("fluid", BuiltInRegistries.FLUID.getKey(fluid).toString());
                        lockedCount++;
                    }
                    list.add(entry);
                }
                if (!list.isEmpty()) {
                    payload.put(KEY_FLUID_SLOTS, list);
                    if (lockedCount > 0) summary.put("locked_fluids", String.valueOf(lockedCount));
                }
            }
        }

        // 3. Physical components (Upgrade, RedstoneControl, Overdrive, Casing)
        ItemStack upgStack = getDropStack(be, CLS_UPGRADE_COMP);
        ResourceLocation upgId = ReflectiveBridge.itemId(upgStack);
        if (upgId != null && !upgStack.isEmpty()) {
            payload.putString(KEY_UPGRADE_ITEM, upgId.toString());
            payload.putInt(KEY_UPGRADE_COUNT, upgStack.getCount());
            consumables.add(new ConsumableRequirement(
                UpgradeSyncHelper.encodeSlotKey(SLOT_UPGRADE_PREFIX, upgId),
                upgId, false, upgStack.getCount(), null, true
            ));
            summary.put("upgrades", upgStack.getCount() + "x " + upgId.getPath());
        }

        ItemStack rsStack = getDropStack(be, CLS_REDSTONE_COMP);
        ResourceLocation rsId = ReflectiveBridge.itemId(rsStack);
        if (rsId != null && !rsStack.isEmpty()) {
            payload.putString(KEY_REDSTONE_MODULE, rsId.toString());
            boolean lowSig = ReflectiveBridge.asBoolean(
                ReflectiveBridge.invokeStatic(CLS_REDSTONE_ITEM, "isRequiresLowSignal", new Class<?>[]{ItemStack.class}, rsStack).orElse(false),
                false
            );
            payload.putBoolean(KEY_REDSTONE_LOW, lowSig);
            consumables.add(new ConsumableRequirement(SLOT_REDSTONE, rsId, false, 1, null, true));
            summary.put("redstone", lowSig ? "LOW" : "HIGH");
        }

        ItemStack odStack = getDropStack(be, CLS_OVERDRIVE_COMP);
        ResourceLocation odId = ReflectiveBridge.itemId(odStack);
        if (odId != null && !odStack.isEmpty()) {
            payload.putString(KEY_OVERDRIVE_MODULE, odId.toString());
            consumables.add(new ConsumableRequirement(SLOT_OVERDRIVE, odId, false, 1, null, true));
            summary.put("overdrive", "yes");
        }

        ItemStack casingStack = getDropStack(be, CLS_CASING_COMP);
        ResourceLocation casingId = ReflectiveBridge.itemId(casingStack);
        if (casingId != null && !casingStack.isEmpty()) {
            payload.putString(KEY_CASING_ITEM, casingId.toString());
            consumables.add(new ConsumableRequirement(SLOT_CASING, casingId, false, 1, null, true));
            summary.put("hull", casingId.getPath());
        }

        // Extended Industrialization / MI multiblock active shape (pure virtual)
        Object shapeComp = getComponent(be, CLS_ACTIVE_SHAPE_COMP);
        if (shapeComp != null) {
            int activeShape = ReflectiveBridge.asInt(ReflectiveBridge.invoke(shapeComp, "getActiveShapeIndex").orElse(-1), -1);
            if (activeShape >= 0) {
                payload.putInt(KEY_ACTIVE_SHAPE, activeShape);
                summary.put("active_shape", String.valueOf(activeShape));
            }
        }

        BrushConfigData candidate = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            consumables,
            summary
        );
        if (!candidate.hasEffectiveConfig()) {
            return Optional.empty();
        }
        return Optional.of(candidate);
    }

    private Optional<BrushConfigData> capturePipe(BrushContext ctx, BlockEntity be) {
        ResolvedPipeTarget target = resolvePipeTarget(ctx, be, null);
        if (target == null || !target.isConfigurableHead() || target.connection() == null) {
            return Optional.empty();
        }

        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_KIND, KIND_PIPE);
        Map<String, String> summary = new LinkedHashMap<>();
        List<ConsumableRequirement> consumables = new ArrayList<>();

        Object conn = target.connection();
        CompoundTag headTag = new CompoundTag();
        if (target.direction() != null) {
            headTag.putString("dir", target.direction().getSerializedName());
        }
        String capturedType = readPipeEndpointName(be, target, conn);
        if (capturedType != null && !capturedType.isEmpty()) {
            headTag.putString("type", capturedType);
            summary.put("mode", capturedType.toLowerCase(Locale.ROOT));
        }

        if (target.itemPipe()) {
            payload.putString(KEY_PIPE_KIND, PIPE_KIND_ITEM);
            boolean whitelist = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(conn, "whitelist").orElse(true), true);
            int insertPriority = ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "insertPriority").orElse(0), 0);
            int extractPriority = ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "extractPriority").orElse(-10), -10);
            headTag.putBoolean("whitelist", whitelist);
            headTag.putInt("insert_priority", insertPriority);
            headTag.putInt("extract_priority", extractPriority);
            summary.put("filter_mode", whitelist ? "whitelist" : "blacklist");
            summary.put("priority", insertPriority + "/" + extractPriority);

            Object stacksObj = ReflectiveBridge.getField(conn, "stacks").orElse(null);
            if (stacksObj instanceof ItemStack[] arr) {
                ListTag filterList = new ListTag();
                int configuredFilters = 0;
                for (int i = 0; i < arr.length; i++) {
                    ItemStack ghost = ReflectiveBridge.stripToGhost(arr[i]);
                    CompoundTag ft = new CompoundTag();
                    ft.putInt("slot", i);
                    if (!ghost.isEmpty()) {
                        ft.put("item", ghost.save(ctx.level().registryAccess()));
                        configuredFilters++;
                    }
                    filterList.add(ft);
                }
                headTag.put("filters", filterList);
                if (configuredFilters > 0) {
                    summary.put("filters", String.valueOf(configuredFilters));
                }
            }
            Object upgObj = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null);
            if (upgObj instanceof ItemStack upg && !upg.isEmpty()) {
                ResourceLocation upgId = ReflectiveBridge.itemId(upg);
                if (upgId != null) {
                    headTag.putString("upgrade_item", upgId.toString());
                    headTag.putInt("upgrade_count", upg.getCount());
                    consumables.add(new ConsumableRequirement(
                        UpgradeSyncHelper.encodeSlotKey(SLOT_PIPE_UPGRADE_PREFIX, upgId),
                        upgId, false, upg.getCount(), null, true
                    ));
                    summary.put("upgrades", upg.getCount() + "x " + upgId.getPath());
                }
            }
        } else if (target.fluidPipe()) {
            payload.putString(KEY_PIPE_KIND, PIPE_KIND_FLUID);
            int priority = ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "priority").orElse(0), 0);
            headTag.putInt("priority", priority);
            summary.put("priority", String.valueOf(priority));
        } else {
            return Optional.empty();
        }

        payload.put(KEY_PIPE_HEAD, headTag);
        String displayLabel = resolvePipeDisplayName(ctx, target);
        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            displayLabel,
            payload,
            consumables,
            summary
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Modern Industrialization target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a Modern Industrialization machine or pipe");
        }
        CompoundTag payload = data.virtualPayload();
        String kind = payload.getString(KEY_KIND);
        if (KIND_PIPE.equals(kind) && ReflectiveBridge.isInstance(be, CLS_PIPE_BE)) {
            return previewPipe(ctx, payload, options);
        }
        if (KIND_MACHINE.equals(kind) && ReflectiveBridge.isInstance(be, CLS_MACHINE_BE)) {
            return previewMachine(ctx, be, payload, options);
        }
        return ConfigDiff.incompatible("MI target type mismatch (" + kind + ")");
    }

    private ConfigDiff previewMachine(BrushContext ctx, BlockEntity be, CompoundTag payload, ApplyOptions options) {
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
        boolean comparedAny = false;

        Object orientation = ReflectiveBridge.getField(be, "orientation").orElse(null);
        if (orientation != null) {
            Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
            Direction tgtFacing = ReflectiveBridge.getField(orientation, "facingDirection").orElse(null) instanceof Direction d ? d : null;
            Object params = ReflectiveBridge.getField(orientation, "params").orElse(null);

            if (payload.contains(KEY_OUTPUT_DIR) && ReflectiveBridge.asBoolean(ReflectiveBridge.getField(params, "hasOutput").orElse(false), false)) {
                Direction rawOut = ReflectiveBridge.parseDirection(payload.getString(KEY_OUTPUT_DIR));
                if (rawOut != null) {
                    comparedAny = true;
                    Direction wantOut = options.relativeFacing() && srcFacing != null && tgtFacing != null
                        ? com.oritong.configbrush.api.RelativeFacingUtil.remap(rawOut, srcFacing, tgtFacing)
                        : rawOut;
                    Direction curOut = ReflectiveBridge.getField(orientation, "outputDirection").orElse(null) instanceof Direction d ? d : null;
                    if (curOut != wantOut) {
                        changes.add(new ConfigDiff.DiffEntry("output_dir", curOut == null ? "none" : curOut.getSerializedName(), wantOut.getSerializedName()));
                    }
                }
            }
            if (payload.contains(KEY_EXTRACT_ITEMS) && ReflectiveBridge.asBoolean(ReflectiveBridge.getField(params, "hasExtractItems").orElse(false), false)) {
                comparedAny = true;
                boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(orientation, "extractItems").orElse(false), false);
                boolean want = payload.getBoolean(KEY_EXTRACT_ITEMS);
                if (cur != want) changes.add(new ConfigDiff.DiffEntry("auto_extract_items", String.valueOf(cur), String.valueOf(want)));
            }
            if (payload.contains(KEY_EXTRACT_FLUIDS) && ReflectiveBridge.asBoolean(ReflectiveBridge.getField(params, "hasExtractFluids").orElse(false), false)) {
                comparedAny = true;
                boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(orientation, "extractFluids").orElse(false), false);
                boolean want = payload.getBoolean(KEY_EXTRACT_FLUIDS);
                if (cur != want) changes.add(new ConfigDiff.DiffEntry("auto_extract_fluids", String.valueOf(cur), String.valueOf(want)));
            }
        }

        if (payload.contains(KEY_ITEM_SLOTS, Tag.TAG_LIST)) {
            comparedAny = true;
            changes.add(new ConfigDiff.DiffEntry("item_slot_locks", "current", "blueprint"));
        }
        if (payload.contains(KEY_FLUID_SLOTS, Tag.TAG_LIST)) {
            comparedAny = true;
            changes.add(new ConfigDiff.DiffEntry("fluid_slot_locks", "current", "blueprint"));
        }
        if (payload.contains(KEY_ACTIVE_SHAPE)) {
            Object shapeComp = getComponent(be, CLS_ACTIVE_SHAPE_COMP);
            if (shapeComp != null) {
                int curShape = ReflectiveBridge.asInt(ReflectiveBridge.invoke(shapeComp, "getActiveShapeIndex").orElse(-1), -1);
                int wantShape = payload.getInt(KEY_ACTIVE_SHAPE);
                if (curShape >= 0 && isValidActiveShape(shapeComp, wantShape)) {
                    comparedAny = true;
                    if (curShape != wantShape) {
                        changes.add(new ConfigDiff.DiffEntry("active_shape", String.valueOf(curShape), String.valueOf(wantShape)));
                    }
                }
            }
        }

        if (options.applyConsumables()) {
            comparedAny |= previewSingleUpgrade(be, CLS_UPGRADE_COMP, SLOT_UPGRADE_PREFIX,
                ResourceLocation.tryParse(payload.getString(KEY_UPGRADE_ITEM)), payload.getInt(KEY_UPGRADE_COUNT),
                preview, changes, missing);
            comparedAny |= previewSingleSlot(be, CLS_REDSTONE_COMP, SLOT_REDSTONE, "redstone_module",
                ResourceLocation.tryParse(payload.getString(KEY_REDSTONE_MODULE)), preview, changes, missing);
            comparedAny |= previewSingleSlot(be, CLS_OVERDRIVE_COMP, SLOT_OVERDRIVE, "overdrive_module",
                ResourceLocation.tryParse(payload.getString(KEY_OVERDRIVE_MODULE)), preview, changes, missing);
            comparedAny |= previewSingleSlot(be, CLS_CASING_COMP, SLOT_CASING, "casing",
                ResourceLocation.tryParse(payload.getString(KEY_CASING_ITEM)), preview, changes, missing);
        }

        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.incompatible("MI machine has no matching config fields");
        }
        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("MI machine configuration already matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing MI modules/upgrades");
        }
        return ConfigDiff.compatible(changes, "MI configuration ready (" + changes.size() + " changes)");
    }

    private ConfigDiff previewPipe(BrushContext ctx, CompoundTag payload, ApplyOptions options) {
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("MI pipe unavailable");
        }
        String wantPipeKind = extractPayloadPipeKind(payload);
        CompoundTag wantHead = extractPayloadPipeHead(payload, wantPipeKind);
        if (wantPipeKind == null || wantHead == null) {
            return ConfigDiff.incompatible("Invalid MI pipe blueprint");
        }

        ResolvedPipeTarget target = resolvePipeTarget(ctx, be, wantPipeKind);
        if (target == null || !target.isConfigurableHead()) {
            return ConfigDiff.incompatible("Aim at an MI pipe connection head");
        }
        if (!wantPipeKind.equals(target.pipeKind())) {
            return ConfigDiff.incompatible("MI pipe type mismatch");
        }

        Object conn = target.connection();
        if (conn == null) {
            // Client-side fallback when MI only syncs PartShapes geometry and not full connection internals.
            if (ctx.level().isClientSide()) {
                return ConfigDiff.compatible(
                    List.of(new ConfigDiff.DiffEntry(
                        PIPE_KIND_ITEM.equals(wantPipeKind) ? "item_pipe_head" : "fluid_pipe_head",
                        "current",
                        "blueprint"
                    )),
                    "MI pipe head ready"
                );
            }
            return ConfigDiff.incompatible("MI pipe connection unavailable");
        }

        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());

        String wantType = wantHead.getString("type");
        if (!wantType.isEmpty()) {
            Object curTypeObj = ReflectiveBridge.getField(conn, "type").orElse(null);
            String curType = curTypeObj instanceof Enum<?> e ? e.name() : "";
            if (!wantType.equals(curType)) {
                changes.add(new ConfigDiff.DiffEntry("pipe_mode", curType.isEmpty() ? "none" : curType, wantType));
            }
        }

        if (PIPE_KIND_ITEM.equals(wantPipeKind)) {
            boolean curWhitelist = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(conn, "whitelist").orElse(true), true);
            boolean wantWhitelist = wantHead.getBoolean("whitelist");
            if (curWhitelist != wantWhitelist) {
                changes.add(new ConfigDiff.DiffEntry(
                    "filter_mode",
                    curWhitelist ? "whitelist" : "blacklist",
                    wantWhitelist ? "whitelist" : "blacklist"
                ));
            }

            int curInsPri = ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "insertPriority").orElse(0), 0);
            int wantInsPri = wantHead.getInt("insert_priority");
            if (curInsPri != wantInsPri) {
                changes.add(new ConfigDiff.DiffEntry("insert_priority", String.valueOf(curInsPri), String.valueOf(wantInsPri)));
            }

            int curExtPri = ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "extractPriority").orElse(-10), -10);
            int wantExtPri = wantHead.getInt("extract_priority");
            if (curExtPri != wantExtPri) {
                changes.add(new ConfigDiff.DiffEntry("extract_priority", String.valueOf(curExtPri), String.valueOf(wantExtPri)));
            }

            if (wantHead.contains("filters", Tag.TAG_LIST) && ReflectiveBridge.getField(conn, "stacks").orElse(null) instanceof ItemStack[] arr) {
                int filterDiffs = countFilterDifferences(ctx, arr, wantHead.getList("filters", Tag.TAG_COMPOUND));
                if (filterDiffs > 0) {
                    changes.add(new ConfigDiff.DiffEntry("filters", "current", filterDiffs + " slots"));
                }
            }

            if (options.applyConsumables()) {
                ResourceLocation wantUpgId = wantHead.contains("upgrade_item")
                    ? ResourceLocation.tryParse(wantHead.getString("upgrade_item"))
                    : null;
                int wantUpgCount = wantHead.getInt("upgrade_count");
                ItemStack curUpg = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null) instanceof ItemStack s
                    ? s
                    : ItemStack.EMPTY;
                Map<ResourceLocation, Integer> curMap = new LinkedHashMap<>();
                ResourceLocation curUpgId = ReflectiveBridge.itemId(curUpg);
                if (curUpgId != null && !curUpg.isEmpty()) {
                    curMap.put(curUpgId, curUpg.getCount());
                }
                Map<ResourceLocation, Integer> wantMap = new LinkedHashMap<>();
                if (wantUpgId != null && wantUpgCount > 0) {
                    wantMap.put(wantUpgId, wantUpgCount);
                }
                UpgradeSyncHelper.appendDiffAndMissing(
                    SLOT_PIPE_UPGRADE_PREFIX,
                    "pipe_upgrade",
                    wantMap,
                    curMap,
                    true,
                    preview,
                    changes,
                    missing
                );
            }
        } else if (PIPE_KIND_FLUID.equals(wantPipeKind)) {
            int curPri = ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "priority").orElse(0), 0);
            int wantPri = wantHead.getInt("priority");
            if (curPri != wantPri) {
                changes.add(new ConfigDiff.DiffEntry("priority", String.valueOf(curPri), String.valueOf(wantPri)));
            }
        }

        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("MI pipe head already matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing MI pipe upgrades");
        }
        return ConfigDiff.compatible(changes, "MI pipe head ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Modern Industrialization target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a Modern Industrialization machine or pipe");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        String kind = payload.getString(KEY_KIND);
        if (KIND_PIPE.equals(kind) && ReflectiveBridge.isInstance(be, CLS_PIPE_BE)) {
            return applyPipe(ctx, be, previous, payload, options, consumables);
        }
        if (KIND_MACHINE.equals(kind) && ReflectiveBridge.isInstance(be, CLS_MACHINE_BE)) {
            return applyMachine(ctx, be, previous, payload, options, consumables);
        }
        return ApplyResult.incompatible("MI target type mismatch");
    }

    private ApplyResult applyMachine(
        BrushContext ctx,
        BlockEntity be,
        @Nullable BrushConfigData previous,
        CompoundTag payload,
        ApplyOptions options,
        IConsumableProvider consumables
    ) {
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        // 1. OrientationComponent
        Object orientation = ReflectiveBridge.getField(be, "orientation").orElse(null);
        if (orientation != null) {
            Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
            Direction tgtFacing = ReflectiveBridge.getField(orientation, "facingDirection").orElse(null) instanceof Direction d ? d : null;
            Object params = ReflectiveBridge.getField(orientation, "params").orElse(null);

            if (payload.contains(KEY_OUTPUT_DIR) && ReflectiveBridge.asBoolean(ReflectiveBridge.getField(params, "hasOutput").orElse(false), false)) {
                Direction rawOut = ReflectiveBridge.parseDirection(payload.getString(KEY_OUTPUT_DIR));
                if (rawOut != null) {
                    comparedAny = true;
                    Direction wantOut = options.relativeFacing() && srcFacing != null && tgtFacing != null
                        ? com.oritong.configbrush.api.RelativeFacingUtil.remap(rawOut, srcFacing, tgtFacing)
                        : rawOut;
                    Direction curOut = ReflectiveBridge.getField(orientation, "outputDirection").orElse(null) instanceof Direction d ? d : null;
                    if (curOut != wantOut && ReflectiveBridge.setField(orientation, "outputDirection", wantOut)) {
                        be.invalidateCapabilities();
                        modified = true;
                    }
                }
            }
            if (payload.contains(KEY_EXTRACT_ITEMS) && ReflectiveBridge.asBoolean(ReflectiveBridge.getField(params, "hasExtractItems").orElse(false), false)) {
                comparedAny = true;
                boolean want = payload.getBoolean(KEY_EXTRACT_ITEMS);
                boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(orientation, "extractItems").orElse(false), false);
                if (cur != want && ReflectiveBridge.setField(orientation, "extractItems", want)) {
                    modified = true;
                }
            }
            if (payload.contains(KEY_EXTRACT_FLUIDS) && ReflectiveBridge.asBoolean(ReflectiveBridge.getField(params, "hasExtractFluids").orElse(false), false)) {
                comparedAny = true;
                boolean want = payload.getBoolean(KEY_EXTRACT_FLUIDS);
                boolean cur = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(orientation, "extractFluids").orElse(false), false);
                if (cur != want && ReflectiveBridge.setField(orientation, "extractFluids", want)) {
                    modified = true;
                }
            }
        }

        // 2. ConfigurableItemStack / ConfigurableFluidStack locks & capacity caps
        Object miInv = ReflectiveBridge.invoke(be, "getInventory").orElse(null);
        if (miInv != null) {
            if (payload.contains(KEY_ITEM_SLOTS, Tag.TAG_LIST)) {
                Object listObj = ReflectiveBridge.invoke(miInv, "getItemStacks").orElse(null);
                if (listObj instanceof List<?> stacks) {
                    comparedAny = true;
                    ListTag list = payload.getList(KEY_ITEM_SLOTS, Tag.TAG_COMPOUND);
                    for (int i = 0; i < list.size(); i++) {
                        CompoundTag entry = list.getCompound(i);
                        int idx = entry.getInt("slot");
                        if (idx < 0 || idx >= stacks.size()) continue;
                        Object slot = stacks.get(idx);
                        boolean lockable = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(slot, "playerLockable").orElse(true), true);
                        if (lockable) {
                            boolean wantLocked = entry.getBoolean("locked");
                            Item lockItem = wantLocked && entry.contains("item")
                                ? BuiltInRegistries.ITEM.get(ResourceLocation.tryParse(entry.getString("item")))
                                : null;
                            ReflectiveBridge.setField(slot, "playerLocked", wantLocked && lockItem != null);
                            ReflectiveBridge.setField(slot, "lockedInstance", wantLocked ? lockItem : null);
                            modified = true;
                        }
                        if (entry.contains("adj_cap")) {
                            int cap = Math.max(0, Math.min(64, entry.getInt("adj_cap")));
                            int curCap = ReflectiveBridge.asInt(ReflectiveBridge.getField(slot, "adjustedCapacity").orElse(64), 64);
                            if (curCap != cap) {
                                ReflectiveBridge.setField(slot, "adjustedCapacity", cap);
                                modified = true;
                            }
                        }
                    }
                }
            }
            if (payload.contains(KEY_FLUID_SLOTS, Tag.TAG_LIST)) {
                Object listObj = ReflectiveBridge.invoke(miInv, "getFluidStacks").orElse(null);
                if (listObj instanceof List<?> stacks) {
                    comparedAny = true;
                    ListTag list = payload.getList(KEY_FLUID_SLOTS, Tag.TAG_COMPOUND);
                    for (int i = 0; i < list.size(); i++) {
                        CompoundTag entry = list.getCompound(i);
                        int idx = entry.getInt("slot");
                        if (idx < 0 || idx >= stacks.size()) continue;
                        Object slot = stacks.get(idx);
                        boolean lockable = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(slot, "playerLockable").orElse(true), true);
                        if (lockable) {
                            boolean wantLocked = entry.getBoolean("locked");
                            Fluid lockFluid = wantLocked && entry.contains("fluid")
                                ? BuiltInRegistries.FLUID.get(ResourceLocation.tryParse(entry.getString("fluid")))
                                : null;
                            ReflectiveBridge.setField(slot, "playerLocked", wantLocked && lockFluid != null);
                            ReflectiveBridge.setField(slot, "lockedInstance", wantLocked ? lockFluid : null);
                            modified = true;
                        }
                    }
                }
            }
        }

        // 2b. ActiveShapeComponent (Extended Industrialization / MI multiblocks, pure virtual)
        if (payload.contains(KEY_ACTIVE_SHAPE)) {
            Object shapeComp = getComponent(be, CLS_ACTIVE_SHAPE_COMP);
            if (shapeComp != null) {
                int wantShape = payload.getInt(KEY_ACTIVE_SHAPE);
                int curShape = ReflectiveBridge.asInt(ReflectiveBridge.invoke(shapeComp, "getActiveShapeIndex").orElse(-1), -1);
                if (curShape >= 0 && isValidActiveShape(shapeComp, wantShape)) {
                    comparedAny = true;
                    if (curShape != wantShape && ReflectiveBridge.setField(shapeComp, "activeShape", wantShape)) {
                        modified = true;
                    }
                }
            }
        }

        // 3. Physical consumables (anti-dupe!)
        if (options.applyConsumables() && !options.dryRun()) {
            // UpgradeComponent (stackable single item type)
            ResourceLocation wantUpg = payload.contains(KEY_UPGRADE_ITEM) ? ResourceLocation.tryParse(payload.getString(KEY_UPGRADE_ITEM)) : null;
            int wantUpgCount = payload.getInt(KEY_UPGRADE_COUNT);
            Object upgComp = getComponent(be, CLS_UPGRADE_COMP);
            if (upgComp != null) {
                ItemStack curStack = getDropStack(be, CLS_UPGRADE_COMP);
                Map<ResourceLocation, Integer> curMap = new LinkedHashMap<>();
                ResourceLocation curId = ReflectiveBridge.itemId(curStack);
                if (curId != null && !curStack.isEmpty()) curMap.put(curId, curStack.getCount());
                Map<ResourceLocation, Integer> wantMap = new LinkedHashMap<>();
                if (wantUpg != null && wantUpgCount > 0) wantMap.put(wantUpg, wantUpgCount);
                if (UpgradeSyncHelper.syncUpgrades(
                    SLOT_UPGRADE_PREFIX, wantMap, curMap, consumables,
                    (id, stack) -> insertMiUpgrade(be, upgComp, stack),
                    (id, max) -> extractMiUpgrade(be, upgComp, id, max),
                    missing
                )) {
                    modified = true;
                }
            }

            // RedstoneControlComponent + polarity
            Object rsComp = getComponent(be, CLS_REDSTONE_COMP);
            if (rsComp != null) {
                ResourceLocation wantRs = payload.contains(KEY_REDSTONE_MODULE) ? ResourceLocation.tryParse(payload.getString(KEY_REDSTONE_MODULE)) : null;
                ItemStack curRs = getDropStack(be, CLS_REDSTONE_COMP);
                if (UpgradeSyncHelper.syncSingleSlot(
                    SLOT_REDSTONE, wantRs, curRs, consumables,
                    stack -> ReflectiveBridge.invokeAny(rsComp, "setStackServer", be, stack),
                    missing
                )) {
                    modified = true;
                }
                ItemStack afterRs = getDropStack(be, CLS_REDSTONE_COMP);
                if (!afterRs.isEmpty() && payload.contains(KEY_REDSTONE_LOW)) {
                    boolean wantLow = payload.getBoolean(KEY_REDSTONE_LOW);
                    boolean curLow = ReflectiveBridge.asBoolean(
                        ReflectiveBridge.invokeStatic(CLS_REDSTONE_ITEM, "isRequiresLowSignal", new Class<?>[]{ItemStack.class}, afterRs).orElse(false),
                        false
                    );
                    if (curLow != wantLow) {
                        ReflectiveBridge.invokeStatic(CLS_REDSTONE_ITEM, "setRequiresLowSignal", new Class<?>[]{ItemStack.class, boolean.class}, afterRs, wantLow);
                        modified = true;
                    }
                }
            }

            // OverdriveComponent
            Object odComp = getComponent(be, CLS_OVERDRIVE_COMP);
            if (odComp != null) {
                ResourceLocation wantOd = payload.contains(KEY_OVERDRIVE_MODULE) ? ResourceLocation.tryParse(payload.getString(KEY_OVERDRIVE_MODULE)) : null;
                if (UpgradeSyncHelper.syncSingleSlot(
                    SLOT_OVERDRIVE, wantOd, getDropStack(be, CLS_OVERDRIVE_COMP), consumables,
                    stack -> ReflectiveBridge.invokeAny(odComp, "setStackServer", be, stack),
                    missing
                )) {
                    modified = true;
                }
            }

            // CasingComponent
            Object casingComp = getComponent(be, CLS_CASING_COMP);
            if (casingComp != null) {
                ResourceLocation wantCasing = payload.contains(KEY_CASING_ITEM) ? ResourceLocation.tryParse(payload.getString(KEY_CASING_ITEM)) : null;
                if (UpgradeSyncHelper.syncSingleSlot(
                    SLOT_CASING, wantCasing, getDropStack(be, CLS_CASING_COMP), consumables,
                    stack -> ReflectiveBridge.invokeAny(casingComp, "setCasingServer", be, stack),
                    missing
                )) {
                    modified = true;
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) {
            return ApplyResult.incompatible("MI machine has no matching config fields");
        }
        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("MI machine configuration unchanged");
        }
        ReflectiveBridge.invoke(be, "sync");
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied MI config (missing modules)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied MI machine configuration");
    }

    private ApplyResult applyPipe(
        BrushContext ctx,
        BlockEntity be,
        @Nullable BrushConfigData previous,
        CompoundTag payload,
        ApplyOptions options,
        IConsumableProvider consumables
    ) {
        String wantPipeKind = extractPayloadPipeKind(payload);
        CompoundTag wantHead = extractPayloadPipeHead(payload, wantPipeKind);
        if (wantPipeKind == null || wantHead == null) {
            return ApplyResult.incompatible("Invalid MI pipe blueprint");
        }

        ResolvedPipeTarget target = resolvePipeTarget(ctx, be, wantPipeKind);
        if (target == null || !target.isConfigurableHead() || target.connection() == null) {
            return ApplyResult.incompatible("Aim at an MI pipe connection head");
        }
        if (!wantPipeKind.equals(target.pipeKind())) {
            return ApplyResult.incompatible("MI pipe type mismatch");
        }

        Object conn = target.connection();
        boolean modified = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        String wantType = wantHead.getString("type");
        boolean endpointChanged = false;
        if (!wantType.isEmpty()) {
            String curType = readPipeEndpointName(be, target, conn);
            if (!wantType.equals(curType) && setPipeEndpoint(conn, wantType)) {
                modified = true;
                endpointChanged = true;
            }
        }

        if (PIPE_KIND_ITEM.equals(wantPipeKind)) {
            boolean curWhitelist = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(conn, "whitelist").orElse(true), true);
            boolean wantWhitelist = wantHead.getBoolean("whitelist");
            if (curWhitelist != wantWhitelist && ReflectiveBridge.setField(conn, "whitelist", wantWhitelist)) {
                modified = true;
            }

            int curInsPri = ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "insertPriority").orElse(0), 0);
            int wantInsPri = wantHead.getInt("insert_priority");
            if (curInsPri != wantInsPri && ReflectiveBridge.setField(conn, "insertPriority", wantInsPri)) {
                modified = true;
            }

            int curExtPri = ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "extractPriority").orElse(-10), -10);
            int wantExtPri = wantHead.getInt("extract_priority");
            if (curExtPri != wantExtPri && ReflectiveBridge.setField(conn, "extractPriority", wantExtPri)) {
                modified = true;
            }

            if (wantHead.contains("filters", Tag.TAG_LIST) && ReflectiveBridge.getField(conn, "stacks").orElse(null) instanceof ItemStack[] arr) {
                ListTag fList = wantHead.getList("filters", Tag.TAG_COMPOUND);
                boolean filtersChanged = false;
                for (int s = 0; s < fList.size(); s++) {
                    CompoundTag ft = fList.getCompound(s);
                    int idx = ft.getInt("slot");
                    if (idx < 0 || idx >= arr.length) continue;
                    ItemStack wantGhost = ft.contains("item", Tag.TAG_COMPOUND)
                        ? ReflectiveBridge.stripToGhost(ItemStack.parseOptional(ctx.level().registryAccess(), ft.getCompound("item")))
                        : ItemStack.EMPTY;
                    ItemStack curGhost = ReflectiveBridge.stripToGhost(arr[idx]);
                    if (!sameGhostStack(curGhost, wantGhost)) {
                        arr[idx] = wantGhost;
                        filtersChanged = true;
                    }
                }
                if (filtersChanged) {
                    ReflectiveBridge.invoke(conn, "refreshStacksCache");
                    modified = true;
                }
            }

            if (options.applyConsumables() && !options.dryRun()) {
                ResourceLocation wantId = wantHead.contains("upgrade_item")
                    ? ResourceLocation.tryParse(wantHead.getString("upgrade_item"))
                    : null;
                int wantCount = wantHead.getInt("upgrade_count");
                ItemStack curUpg = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null) instanceof ItemStack s
                    ? s
                    : ItemStack.EMPTY;
                Map<ResourceLocation, Integer> curMap = new LinkedHashMap<>();
                ResourceLocation curId = ReflectiveBridge.itemId(curUpg);
                if (curId != null && !curUpg.isEmpty()) {
                    curMap.put(curId, curUpg.getCount());
                }
                Map<ResourceLocation, Integer> wantMap = new LinkedHashMap<>();
                if (wantId != null && wantCount > 0) {
                    wantMap.put(wantId, wantCount);
                }
                if (UpgradeSyncHelper.syncUpgrades(
                    SLOT_PIPE_UPGRADE_PREFIX,
                    wantMap,
                    curMap,
                    consumables,
                    (id, stack) -> insertPipeUpgrade(conn, stack),
                    (id, max) -> extractPipeUpgrade(conn, id, max),
                    missing
                )) {
                    modified = true;
                }
            }
        } else if (PIPE_KIND_FLUID.equals(wantPipeKind)) {
            int curPri = ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "priority").orElse(0), 0);
            int wantPri = wantHead.getInt("priority");
            if (curPri != wantPri && ReflectiveBridge.setField(conn, "priority", wantPri)) {
                modified = true;
            }
        }

        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("MI pipe head unchanged");
        }
        if (endpointChanged) {
            updateClientConnectionsMap(be, target.pipeType(), target.direction(), wantType);
        }
        syncPipeBlockEntity(ctx, be, endpointChanged);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied MI pipe head config (missing upgrades)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied MI pipe head configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || deltas == null || deltas.isEmpty()) {
            return List.of();
        }
        List<ItemStack> out = new ArrayList<>();
        if (ReflectiveBridge.isInstance(be, CLS_MACHINE_BE)) {
            Object upgComp = getComponent(be, CLS_UPGRADE_COMP);
            if (upgComp != null) {
                out.addAll(UpgradeSyncHelper.extractForUndo(
                    SLOT_UPGRADE_PREFIX, deltas, (id, max) -> extractMiUpgrade(be, upgComp, id, max)));
            }
            for (ConsumedDelta delta : deltas) {
                if (!delta.hasInsertedItem()) continue;
                switch (delta.slotKey()) {
                    case SLOT_REDSTONE -> extractSingleComponent(be, CLS_REDSTONE_COMP, "setStackServer", delta, out);
                    case SLOT_OVERDRIVE -> extractSingleComponent(be, CLS_OVERDRIVE_COMP, "setStackServer", delta, out);
                    case SLOT_CASING -> extractSingleComponent(be, CLS_CASING_COMP, "setCasingServer", delta, out);
                    default -> {
                    }
                }
            }
            if (!out.isEmpty()) {
                ReflectiveBridge.invoke(be, "sync");
                markDirtyAndSync(ctx);
            }
        } else if (ReflectiveBridge.isInstance(be, CLS_PIPE_BE)) {
            ResolvedPipeTarget target = resolvePipeTarget(ctx, be, PIPE_KIND_ITEM);
            if (target != null && target.itemPipe() && target.connection() != null) {
                Object conn = target.connection();
                out.addAll(UpgradeSyncHelper.extractForUndo(
                    SLOT_PIPE_UPGRADE_PREFIX,
                    deltas,
                    (id, max) -> extractPipeUpgrade(conn, id, max)
                ));
            }
            if (!out.isEmpty()) {
                ReflectiveBridge.invoke(be, "sync");
                markDirtyAndSync(ctx);
            }
        }
        return out;
    }

    private static boolean isValidActiveShape(Object shapeComp, int index) {
        if (index < 0) return false;
        Object shapesObj = ReflectiveBridge.getField(shapeComp, "shapeTemplates").orElse(null);
        if (shapesObj instanceof Object[] arr) {
            return index < arr.length;
        }
        return false;
    }

    private static void extractSingleComponent(BlockEntity be, String compClass, String setter, ConsumedDelta delta, List<ItemStack> out) {
        Object comp = getComponent(be, compClass);
        if (comp == null) return;
        ItemStack current = getDropStack(be, compClass);
        ResourceLocation wantId = ReflectiveBridge.itemId(delta.removedFromPlayer());
        if (!current.isEmpty() && wantId != null && wantId.equals(ReflectiveBridge.itemId(current))) {
            out.add(current.copy());
            ReflectiveBridge.invokeAny(comp, setter, be, ItemStack.EMPTY);
        }
    }

    private static int insertMiUpgrade(BlockEntity be, Object upgComp, ItemStack stack) {
        if (stack.isEmpty()) return 0;
        ItemStack current = ReflectiveBridge.invoke(upgComp, "getDrop").orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
        if (current.isEmpty()) {
            ReflectiveBridge.invokeAny(upgComp, "setStackServer", be, stack.copy());
            return stack.getCount();
        }
        if (ItemStack.isSameItemSameComponents(current, stack)) {
            int add = Math.min(stack.getCount(), current.getMaxStackSize() - current.getCount());
            if (add > 0) {
                ItemStack next = current.copy();
                next.grow(add);
                ReflectiveBridge.invokeAny(upgComp, "setStackServer", be, next);
            }
            return add;
        }
        return 0;
    }

    private static ItemStack extractMiUpgrade(BlockEntity be, Object upgComp, ResourceLocation itemId, int maxCount) {
        ItemStack current = ReflectiveBridge.invoke(upgComp, "getDrop").orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
        if (current.isEmpty() || !itemId.equals(ReflectiveBridge.itemId(current)) || maxCount <= 0) {
            return ItemStack.EMPTY;
        }
        int take = Math.min(current.getCount(), maxCount);
        ItemStack removed = current.copyWithCount(take);
        ItemStack remaining = take >= current.getCount() ? ItemStack.EMPTY : current.copyWithCount(current.getCount() - take);
        ReflectiveBridge.invokeAny(upgComp, "setStackServer", be, remaining);
        return removed;
    }

    private static @Nullable Object getComponent(BlockEntity be, String componentClassName) {
        Object storage = ReflectiveBridge.getField(be, "components").orElse(null);
        Class<?> compClass = ReflectiveBridge.findClass(componentClassName).orElse(null);
        if (storage == null || compClass == null) {
            return null;
        }
        return ReflectiveBridge.invoke(storage, "getNullable", new Class<?>[]{Class.class}, compClass).orElse(null);
    }

    private static ItemStack getDropStack(BlockEntity be, String componentClassName) {
        Object comp = getComponent(be, componentClassName);
        if (comp == null) {
            return ItemStack.EMPTY;
        }
        Object stack = ReflectiveBridge.invoke(comp, "getDrop").orElse(null);
        return stack instanceof ItemStack s ? s.copy() : ItemStack.EMPTY;
    }

    private static @Nullable String readPipeEndpointName(BlockEntity be, ResolvedPipeTarget target, @Nullable Object conn) {
        if (conn != null) {
            Object typeObj = ReflectiveBridge.getField(conn, "type").orElse(null);
            if (typeObj instanceof Enum<?> e) {
                return e.name();
            }
        }
        return readEndpointNameFromClientMap(be, target.pipeType(), target.direction());
    }

    private static @Nullable String readEndpointNameFromClientMap(
        BlockEntity be,
        @Nullable Object pipeType,
        @Nullable Direction direction
    ) {
        if (pipeType == null || direction == null) {
            return null;
        }
        Object mapObj = ReflectiveBridge.getField(be, "connections").orElse(null);
        if (!(mapObj instanceof Map<?, ?> map)) {
            return null;
        }
        Object endpoints = map.get(pipeType);
        if (endpoints != null && endpoints.getClass().isArray()) {
            int idx = direction.get3DDataValue();
            if (idx >= 0 && idx < Array.getLength(endpoints)) {
                Object val = Array.get(endpoints, idx);
                if (val instanceof Enum<?> e) {
                    return e.name();
                }
            }
        }
        return null;
    }

    private static Optional<Object> resolveEndpointEnum(Class<?> enumClass, String typeName) {
        if (enumClass == null || !enumClass.isEnum() || typeName == null || typeName.isEmpty()) {
            return Optional.empty();
        }
        Optional<Object> exact = ReflectiveBridge.findEnumConstant(enumClass, typeName);
        if (exact.isPresent()) {
            return exact;
        }
        String upper = typeName.toUpperCase(Locale.ROOT);
        String alias = switch (upper) {
            case "INSERT" -> "BLOCK_IN";
            case "EXTRACT" -> "BLOCK_OUT";
            case "IN_OUT", "BOTH" -> "BLOCK_IN_OUT";
            case "BLOCK_IN" -> "INSERT";
            case "BLOCK_OUT" -> "EXTRACT";
            case "BLOCK_IN_OUT" -> "IN_OUT";
            default -> null;
        };
        if (alias != null) {
            return ReflectiveBridge.findEnumConstant(enumClass, alias);
        }
        return Optional.empty();
    }

    static boolean setPipeEndpoint(Object conn, String typeName) {
        if (conn == null || typeName == null || typeName.isEmpty()) {
            return false;
        }
        // Prefer the actual runtime enum class of conn.type (avoids hardcoding package/class assumptions).
        Optional<Field> fieldOpt = ReflectiveBridge.findField(conn.getClass(), "type");
        if (fieldOpt.isPresent() && fieldOpt.get().getType().isEnum()) {
            Optional<Object> enumVal = resolveEndpointEnum(fieldOpt.get().getType(), typeName);
            if (enumVal.isPresent()) {
                return ReflectiveBridge.setField(conn, "type", enumVal.get());
            }
        }
        Class<?> cls = ReflectiveBridge.findClass(CLS_PIPE_ENDPOINT).orElse(null);
        if (cls == null) {
            return false;
        }
        Optional<Object> enumVal = resolveEndpointEnum(cls, typeName);
        if (enumVal.isEmpty()) {
            return false;
        }
        return ReflectiveBridge.setField(conn, "type", enumVal.get());
    }

    static boolean updateClientConnectionsMap(
        Object be,
        @Nullable Object pipeType,
        @Nullable Direction direction,
        @Nullable String typeName
    ) {
        if (be == null || pipeType == null || direction == null || typeName == null || typeName.isEmpty()) {
            return false;
        }
        Object mapObj = ReflectiveBridge.getField(be, "connections").orElse(null);
        if (!(mapObj instanceof Map<?, ?> map)) {
            return false;
        }
        Object endpoints = map.get(pipeType);
        if (endpoints == null || !endpoints.getClass().isArray()) {
            return false;
        }
        int idx = direction.get3DDataValue();
        if (idx < 0 || idx >= Array.getLength(endpoints)) {
            return false;
        }
        Class<?> elemType = endpoints.getClass().getComponentType();
        Optional<Object> enumVal = resolveEndpointEnum(elemType, typeName);
        if (enumVal.isEmpty()) {
            return false;
        }
        Array.set(endpoints, idx, enumVal.get());
        return true;
    }

    private void syncPipeBlockEntity(BrushContext ctx, BlockEntity be, boolean endpointChanged) {
        if (endpointChanged) {
            // In MI PipeBlockEntity, onConnectionsChanged() rebuilds the synced connections map from nodes,
            // clears cached partShapes, marks dirty, and triggers client sync + model data refresh.
            ReflectiveBridge.invoke(be, "onConnectionsChanged");
            ReflectiveBridge.setField(be, "partShapes", null);
            ReflectiveBridge.invoke(be, "requestModelDataUpdate");
        }
        ReflectiveBridge.invoke(be, "sync");
        markDirtyAndSync(ctx);
        if (endpointChanged && !ctx.level().isClientSide()) {
            ctx.level().updateNeighborsAt(ctx.pos(), ctx.state().getBlock());
        }
    }

    private static int insertPipeUpgrade(Object conn, ItemStack stack) {
        ItemStack existing = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null) instanceof ItemStack s
            ? s
            : ItemStack.EMPTY;
        if (existing.isEmpty()) {
            ReflectiveBridge.setField(conn, "upgradeStack", stack.copy());
            return stack.getCount();
        }
        if (ItemStack.isSameItemSameComponents(existing, stack)) {
            int add = Math.min(stack.getCount(), existing.getMaxStackSize() - existing.getCount());
            if (add > 0) {
                existing.grow(add);
            }
            return add;
        }
        return 0;
    }

    private static ItemStack extractPipeUpgrade(Object conn, ResourceLocation id, int max) {
        ItemStack existing = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null) instanceof ItemStack s
            ? s
            : ItemStack.EMPTY;
        if (existing.isEmpty() || !id.equals(ReflectiveBridge.itemId(existing)) || max <= 0) {
            return ItemStack.EMPTY;
        }
        int take = Math.min(max, existing.getCount());
        ItemStack removed = existing.copyWithCount(take);
        if (take >= existing.getCount()) {
            ReflectiveBridge.setField(conn, "upgradeStack", ItemStack.EMPTY);
        } else {
            existing.shrink(take);
        }
        return removed;
    }

    private static boolean sameGhostStack(ItemStack a, ItemStack b) {
        if (a.isEmpty() && b.isEmpty()) {
            return true;
        }
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        return ItemStack.isSameItemSameComponents(a, b);
    }

    private static int countFilterDifferences(BrushContext ctx, ItemStack[] currentArr, ListTag wantFilters) {
        int diffs = 0;
        for (int s = 0; s < wantFilters.size(); s++) {
            CompoundTag ft = wantFilters.getCompound(s);
            int idx = ft.getInt("slot");
            if (idx < 0 || idx >= currentArr.length) continue;
            ItemStack wantGhost = ft.contains("item", Tag.TAG_COMPOUND)
                ? ReflectiveBridge.stripToGhost(ItemStack.parseOptional(ctx.level().registryAccess(), ft.getCompound("item")))
                : ItemStack.EMPTY;
            ItemStack curGhost = ReflectiveBridge.stripToGhost(currentArr[idx]);
            if (!sameGhostStack(curGhost, wantGhost)) {
                diffs++;
            }
        }
        return diffs;
    }

    /**
     * Extracts the pipe kind ({@code "item"} or {@code "fluid"}) from either the new single-head
     * payload format or legacy list-based payloads saved by earlier versions of the brush.
     */
    static @Nullable String extractPayloadPipeKind(CompoundTag payload) {
        if (payload == null) {
            return null;
        }
        if (payload.contains(KEY_PIPE_KIND, Tag.TAG_STRING)) {
            String kind = payload.getString(KEY_PIPE_KIND);
            if (PIPE_KIND_ITEM.equals(kind) || PIPE_KIND_FLUID.equals(kind)) {
                return kind;
            }
        }
        if (payload.contains(KEY_ITEM_PIPES, Tag.TAG_LIST) && !payload.getList(KEY_ITEM_PIPES, Tag.TAG_COMPOUND).isEmpty()) {
            return PIPE_KIND_ITEM;
        }
        if (payload.contains(KEY_FLUID_PIPES, Tag.TAG_LIST) && !payload.getList(KEY_FLUID_PIPES, Tag.TAG_COMPOUND).isEmpty()) {
            return PIPE_KIND_FLUID;
        }
        return null;
    }

    static @Nullable CompoundTag extractPayloadPipeHead(CompoundTag payload, @Nullable String pipeKind) {
        if (payload == null || pipeKind == null) {
            return null;
        }
        if (payload.contains(KEY_PIPE_HEAD, Tag.TAG_COMPOUND)) {
            return payload.getCompound(KEY_PIPE_HEAD);
        }
        if (PIPE_KIND_ITEM.equals(pipeKind) && payload.contains(KEY_ITEM_PIPES, Tag.TAG_LIST)) {
            ListTag list = payload.getList(KEY_ITEM_PIPES, Tag.TAG_COMPOUND);
            return list.isEmpty() ? null : list.getCompound(0);
        }
        if (PIPE_KIND_FLUID.equals(pipeKind) && payload.contains(KEY_FLUID_PIPES, Tag.TAG_LIST)) {
            ListTag list = payload.getList(KEY_FLUID_PIPES, Tag.TAG_COMPOUND);
            return list.isEmpty() ? null : list.getCompound(0);
        }
        return null;
    }

    private static String resolvePipeDisplayName(BrushContext ctx, ResolvedPipeTarget target) {
        if (target.pipeTypeId() != null) {
            ResourceLocation id = ResourceLocation.tryParse(target.pipeTypeId());
            if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                Item item = BuiltInRegistries.ITEM.get(id);
                if (item != null) {
                    String name = item.getDescription().getString();
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        }
        return ctx.state().getBlock().getName().getString();
    }

    /**
     * Resolves the exact pipe segment or connection head inside an MI {@code PipeBlockEntity}
     * according to MI's own stacked-pipe geometry ({@code PipeBlock.getHitPart} / {@code getPartShapes}).
     */
    private static @Nullable ResolvedPipeTarget resolvePipeTarget(
        BrushContext ctx,
        BlockEntity be,
        @Nullable String fallbackPipeKind
    ) {
        BlockPos pos = ctx.pos();
        Vec3 hitLocation = ctx.hitLocation();

        // 1. Try MI's native PipeBlock.getHitPart when we have an exact hitLocation.
        if (hitLocation != null) {
            Object hitPart = invokeNativeGetHitPart(ctx);
            if (hitPart != null) {
                PipePartCandidate candidate = toPipePartCandidate(hitPart);
                if (candidate != null) {
                    return buildResolvedPipeTarget(be, pos, candidate);
                }
            }
        }

        // 2. Inspect PipeBlockEntity.getPartShapes() directly (handles up to 3 stacked pipes).
        List<PipePartCandidate> candidates = readPartShapeCandidates(be);
        if (!candidates.isEmpty()) {
            if (hitLocation != null) {
                Vec3 localHit = hitLocation.subtract(pos.getX(), pos.getY(), pos.getZ());
                PipePartCandidate best = selectBestPartShape(candidates, localHit, ctx.clickedFace());
                if (best != null) {
                    return buildResolvedPipeTarget(be, pos, best);
                }
            } else {
                // Box-select / legacy undo without hitLocation: match clickedFace + optional desired pipe kind.
                PipePartCandidate best = selectCandidateWithoutHitLocation(be, candidates, ctx.clickedFace(), fallbackPipeKind);
                if (best != null) {
                    return buildResolvedPipeTarget(be, pos, best);
                }
            }
        }

        // 3. Last-resort fallback if getPartShapes() is unavailable in an exotic MI build.
        return resolvePipeTargetFallbackFromNodes(be, ctx.clickedFace(), fallbackPipeKind);
    }

    private static @Nullable Object invokeNativeGetHitPart(BrushContext ctx) {
        Vec3 hitLocation = ctx.hitLocation();
        if (hitLocation == null) {
            return null;
        }
        Direction face = ctx.clickedFace() != null ? ctx.clickedFace() : Direction.UP;
        BlockHitResult hitResult = new BlockHitResult(hitLocation, face, ctx.pos(), false);
        Optional<Object> hit = ReflectiveBridge.invokeStatic(
            CLS_PIPE_BLOCK,
            "getHitPart",
            new Class<?>[]{Level.class, BlockPos.class, BlockHitResult.class},
            ctx.level(),
            ctx.pos(),
            hitResult
        );
        if (hit.isPresent()) {
            return hit.get();
        }
        return ReflectiveBridge.invokeStatic(
            CLS_PIPE_BLOCK,
            "getHitPart",
            new Class<?>[]{BlockGetter.class, BlockPos.class, BlockHitResult.class},
            ctx.level(),
            ctx.pos(),
            hitResult
        ).orElse(null);
    }

    private static List<PipePartCandidate> readPartShapeCandidates(BlockEntity be) {
        Object shapesObj = ReflectiveBridge.invoke(be, "getPartShapes").orElse(null);
        if (!(shapesObj instanceof Collection<?> shapes) || shapes.isEmpty()) {
            return List.of();
        }
        List<PipePartCandidate> out = new ArrayList<>(shapes.size());
        for (Object partShape : shapes) {
            PipePartCandidate candidate = toPipePartCandidate(partShape);
            if (candidate != null) {
                out.add(candidate);
            }
        }
        return out;
    }

    private static @Nullable PipePartCandidate toPipePartCandidate(Object partShape) {
        if (partShape == null) {
            return null;
        }
        Object shapeObj = ReflectiveBridge.getField(partShape, "shape").orElse(null);
        if (!(shapeObj instanceof VoxelShape voxelShape) || voxelShape.isEmpty()) {
            return null;
        }
        List<AABB> boxes = voxelShape.toAabbs();
        if (boxes.isEmpty()) {
            return null;
        }
        AABB bounds = voxelShape.bounds();
        Object pipeType = ReflectiveBridge.getField(partShape, "type").orElse(null);
        String pipeTypeId = resolvePipeTypeId(pipeType);
        Object dirObj = ReflectiveBridge.getField(partShape, "direction").orElse(null);
        Direction dir = dirObj instanceof Direction d ? d : null;
        boolean opensGui = ReflectiveBridge.asBoolean(ReflectiveBridge.getField(partShape, "opensGui").orElse(false), false);
        return new PipePartCandidate(partShape, pipeType, pipeTypeId, dir, opensGui, boxes, bounds);
    }

    private static @Nullable String resolvePipeTypeId(@Nullable Object pipeType) {
        if (pipeType == null) {
            return null;
        }
        Object idObj = ReflectiveBridge.invoke(pipeType, "getIdentifier").orElse(null);
        if (idObj == null) {
            idObj = ReflectiveBridge.getField(pipeType, "identifier").orElse(null);
        }
        if (idObj instanceof ResourceLocation rl) {
            return rl.toString();
        }
        return idObj != null ? idObj.toString() : pipeType.toString();
    }

    private static ResolvedPipeTarget buildResolvedPipeTarget(BlockEntity be, BlockPos pos, PipePartCandidate candidate) {
        Object node = findNodeForPipeType(be, candidate.pipeType(), candidate.pipeTypeId());
        boolean isItem = node != null
            ? ReflectiveBridge.isInstance(node, CLS_ITEM_NODE)
            : isItemPipeTypeId(candidate.pipeTypeId());
        boolean isFluid = node != null
            ? ReflectiveBridge.isInstance(node, CLS_FLUID_NODE)
            : isFluidPipeTypeId(candidate.pipeTypeId());
        Object conn = (node != null && candidate.direction() != null && (isItem || isFluid))
            ? findConnectionForDirection(node, candidate.direction())
            : null;
        boolean opensGui = candidate.opensGui()
            || conn != null
            || isBlockEndpointInClientMap(be, candidate.pipeType(), candidate.direction());
        List<AABB> worldBoxes = List.of(candidate.localBounds().move(pos));
        return new ResolvedPipeTarget(
            candidate.pipeType(),
            candidate.pipeTypeId(),
            node,
            conn,
            candidate.direction(),
            opensGui,
            isItem,
            isFluid,
            worldBoxes
        );
    }

    private static boolean isItemPipeTypeId(@Nullable String typeId) {
        return typeId != null && typeId.toLowerCase(Locale.ROOT).contains("item_pipe");
    }

    private static boolean isFluidPipeTypeId(@Nullable String typeId) {
        return typeId != null && typeId.toLowerCase(Locale.ROOT).contains("fluid_pipe");
    }

    private static boolean isPipeNodeInstance(@Nullable Object obj) {
        if (obj == null) {
            return false;
        }
        return ReflectiveBridge.isInstance(obj, CLS_ITEM_NODE)
            || ReflectiveBridge.isInstance(obj, CLS_FLUID_NODE)
            || ReflectiveBridge.isInstance(obj, CLS_PIPE_NODE);
    }

    /**
     * In MI's {@code PipeBlockEntity}, {@code connections} is {@code SortedMap<PipeNetworkType, PipeEndpointType[]>}
     * (synced to clients for rendering/shapes), whereas {@code nodes} is {@code SortedMap<PipeNetworkType, PipeNetworkNode>}
     * (server-side network nodes). Never return a {@code PipeEndpointType[]} array as a node.
     */
    static @Nullable Object findNodeForPipeType(Object be, @Nullable Object pipeType, @Nullable String pipeTypeId) {
        if (be == null || pipeType == null) {
            return null;
        }
        // 1. Direct PipeBlockEntity.nodes map (SortedMap<PipeNetworkType, PipeNetworkNode>)
        Object nodesMapObj = ReflectiveBridge.getField(be, "nodes").orElse(null);
        if (nodesMapObj instanceof Map<?, ?> map) {
            Object found = map.get(pipeType);
            if (isPipeNodeInstance(found)) {
                return found;
            }
        }
        // 2. Direct getter if available
        Optional<Object> direct = ReflectiveBridge.invokeAny(be, "getNode", pipeType);
        if (direct.isPresent() && isPipeNodeInstance(direct.get())) {
            return direct.get();
        }
        // 3. Scan PipeBlockEntity.getNodes() matching by PipeNetworkNode.getType() / network.manager.getType()
        Object nodesObj = ReflectiveBridge.invoke(be, "getNodes").orElse(null);
        if (nodesObj instanceof Collection<?> nodes) {
            Object singleKindMatch = null;
            int kindMatches = 0;
            boolean wantItem = isItemPipeTypeId(pipeTypeId);
            boolean wantFluid = isFluidPipeTypeId(pipeTypeId);
            for (Object node : nodes) {
                Object nodeType = resolveNodePipeType(node);
                if (Objects.equals(pipeType, nodeType)) {
                    return node;
                }
                if (pipeTypeId != null && nodeType != null && pipeTypeId.equals(resolvePipeTypeId(nodeType))) {
                    return node;
                }
                if ((wantItem && ReflectiveBridge.isInstance(node, CLS_ITEM_NODE))
                    || (wantFluid && ReflectiveBridge.isInstance(node, CLS_FLUID_NODE))) {
                    singleKindMatch = node;
                    kindMatches++;
                }
            }
            if (kindMatches == 1) {
                return singleKindMatch;
            }
        }
        return null;
    }

    private static @Nullable Object resolveNodePipeType(Object node) {
        Object t = ReflectiveBridge.invoke(node, "getType").orElse(null);
        if (t != null) {
            return t;
        }
        t = ReflectiveBridge.getField(node, "type").orElse(null);
        if (t != null) {
            return t;
        }
        // MI 1.21.1 PipeNetworkNode: node.network.manager.getType() (or getNetwork() / manager.type)
        Object network = ReflectiveBridge.getField(node, "network")
            .or(() -> ReflectiveBridge.invoke(node, "getNetwork"))
            .orElse(null);
        if (network != null) {
            Object netType = ReflectiveBridge.invoke(network, "getType")
                .or(() -> ReflectiveBridge.getField(network, "type"))
                .orElse(null);
            if (netType != null) {
                return netType;
            }
            Object manager = ReflectiveBridge.getField(network, "manager")
                .or(() -> ReflectiveBridge.invoke(network, "getManager"))
                .orElse(null);
            if (manager != null) {
                Object mgrType = ReflectiveBridge.invoke(manager, "getType")
                    .or(() -> ReflectiveBridge.getField(manager, "type"))
                    .orElse(null);
                if (mgrType != null) {
                    return mgrType;
                }
            }
        }
        return null;
    }

    private static boolean isBlockEndpointInClientMap(
        BlockEntity be,
        @Nullable Object pipeType,
        @Nullable Direction direction
    ) {
        if (pipeType == null || direction == null) {
            return false;
        }
        Object mapObj = ReflectiveBridge.getField(be, "connections").orElse(null);
        if (!(mapObj instanceof Map<?, ?> map)) {
            return false;
        }
        Object endpoints = map.get(pipeType);
        if (endpoints instanceof Enum<?>[] arr) {
            int idx = direction.get3DDataValue();
            if (idx >= 0 && idx < arr.length && arr[idx] != null) {
                return !"PIPE".equals(arr[idx].name());
            }
        }
        return false;
    }

    private static @Nullable Object findConnectionForDirection(Object node, Direction direction) {
        Object connsObj = ReflectiveBridge.getField(node, "connections").orElse(null);
        if (!(connsObj instanceof List<?> conns)) {
            return null;
        }
        for (Object conn : conns) {
            if (ReflectiveBridge.getField(conn, "direction").orElse(null) == direction) {
                return conn;
            }
        }
        return null;
    }

    /**
     * Selects the exact {@link PipePartCandidate} aimed at by {@code localHit} in block-local space.
     * When {@code localHit} lies on the seam between a pipe arm and a connection head, prefers
     * the configurable connection head ({@code opensGui == true}) and smaller tight bounding volume.
     */
    static @Nullable PipePartCandidate selectBestPartShape(
        List<PipePartCandidate> candidates,
        Vec3 localHit,
        @Nullable Direction clickedFace
    ) {
        if (candidates == null || candidates.isEmpty() || localHit == null) {
            return null;
        }
        PipePartCandidate bestSurface = null;
        double bestSurfaceDistSq = Double.MAX_VALUE;

        PipePartCandidate bestNearby = null;
        double bestNearbyDistSq = Double.MAX_VALUE;

        PipePartCandidate bestAny = null;
        double bestAnyDistSq = Double.MAX_VALUE;

        for (PipePartCandidate c : candidates) {
            double distSq = minDistanceSqToBoxes(localHit, c.localBoxes());
            if (distSq <= HIT_SURFACE_EPS_SQ) {
                if (isBetterHitCandidate(c, distSq, bestSurface, bestSurfaceDistSq, clickedFace)) {
                    bestSurface = c;
                    bestSurfaceDistSq = distSq;
                }
            }
            if (distSq <= HIT_NEARBY_EPS_SQ) {
                if (isBetterHitCandidate(c, distSq, bestNearby, bestNearbyDistSq, clickedFace)) {
                    bestNearby = c;
                    bestNearbyDistSq = distSq;
                }
            }
            if (distSq < bestAnyDistSq) {
                bestAny = c;
                bestAnyDistSq = distSq;
            }
        }
        if (bestSurface != null) {
            return bestSurface;
        }
        if (bestNearby != null) {
            return bestNearby;
        }
        return bestAny;
    }

    private static boolean isBetterHitCandidate(
        PipePartCandidate candidate,
        double candidateDistSq,
        @Nullable PipePartCandidate currentBest,
        double currentBestDistSq,
        @Nullable Direction clickedFace
    ) {
        if (currentBest == null) {
            return true;
        }
        // Prefer configurable connection heads on shared seams between pipe arm and connection plate.
        if (candidate.opensGui() != currentBest.opensGui()) {
            return candidate.opensGui();
        }
        if (Math.abs(candidateDistSq - currentBestDistSq) > 1.0E-6D) {
            return candidateDistSq < currentBestDistSq;
        }
        boolean candFaceMatch = clickedFace != null && candidate.direction() == clickedFace;
        boolean bestFaceMatch = clickedFace != null && currentBest.direction() == clickedFace;
        if (candFaceMatch != bestFaceMatch) {
            return candFaceMatch;
        }
        return candidate.boundsVolume() < currentBest.boundsVolume();
    }

    static double minDistanceSqToBoxes(Vec3 point, List<AABB> boxes) {
        double minDistSq = Double.MAX_VALUE;
        for (AABB box : boxes) {
            double dx = point.x < box.minX ? box.minX - point.x : (point.x > box.maxX ? point.x - box.maxX : 0.0D);
            double dy = point.y < box.minY ? box.minY - point.y : (point.y > box.maxY ? point.y - box.maxY : 0.0D);
            double dz = point.z < box.minZ ? box.minZ - point.z : (point.z > box.maxZ ? point.z - box.maxZ : 0.0D);
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq < minDistSq) {
                minDistSq = distSq;
            }
        }
        return minDistSq;
    }

    private static @Nullable PipePartCandidate selectCandidateWithoutHitLocation(
        BlockEntity be,
        List<PipePartCandidate> candidates,
        @Nullable Direction clickedFace,
        @Nullable String desiredPipeKind
    ) {
        PipePartCandidate fallbackAnyHead = null;
        for (PipePartCandidate c : candidates) {
            if (!c.opensGui() || c.direction() == null) {
                continue;
            }
            if (clickedFace != null && c.direction() != clickedFace) {
                continue;
            }
            if (desiredPipeKind != null) {
                Object node = findNodeForPipeType(be, c.pipeType(), c.pipeTypeId());
                boolean isItem = node != null ? ReflectiveBridge.isInstance(node, CLS_ITEM_NODE) : isItemPipeTypeId(c.pipeTypeId());
                boolean isFluid = node != null ? ReflectiveBridge.isInstance(node, CLS_FLUID_NODE) : isFluidPipeTypeId(c.pipeTypeId());
                if (PIPE_KIND_ITEM.equals(desiredPipeKind) && isItem) {
                    return c;
                }
                if (PIPE_KIND_FLUID.equals(desiredPipeKind) && isFluid) {
                    return c;
                }
            } else if (fallbackAnyHead == null) {
                fallbackAnyHead = c;
            }
        }
        return fallbackAnyHead;
    }

    private static @Nullable ResolvedPipeTarget resolvePipeTargetFallbackFromNodes(
        BlockEntity be,
        @Nullable Direction clickedFace,
        @Nullable String desiredPipeKind
    ) {
        Object nodesObj = ReflectiveBridge.invoke(be, "getNodes").orElse(null);
        if (!(nodesObj instanceof Collection<?> nodes) || nodes.isEmpty()) {
            return null;
        }
        for (Object node : nodes) {
            boolean isItem = ReflectiveBridge.isInstance(node, CLS_ITEM_NODE);
            boolean isFluid = ReflectiveBridge.isInstance(node, CLS_FLUID_NODE);
            if (!isItem && !isFluid) {
                continue;
            }
            if (PIPE_KIND_ITEM.equals(desiredPipeKind) && !isItem) {
                continue;
            }
            if (PIPE_KIND_FLUID.equals(desiredPipeKind) && !isFluid) {
                continue;
            }
            Object connsObj = ReflectiveBridge.getField(node, "connections").orElse(null);
            if (!(connsObj instanceof List<?> conns)) {
                continue;
            }
            for (Object conn : conns) {
                Object dirObj = ReflectiveBridge.getField(conn, "direction").orElse(null);
                if (!(dirObj instanceof Direction dir)) {
                    continue;
                }
                if (clickedFace != null && dir != clickedFace) {
                    continue;
                }
                return new ResolvedPipeTarget(
                    null,
                    isItem ? "modern_industrialization:item_pipe" : "modern_industrialization:fluid_pipe",
                    node,
                    conn,
                    dir,
                    true,
                    isItem,
                    isFluid,
                    List.of()
                );
            }
        }
        return null;
    }

    private static boolean previewSingleUpgrade(
        BlockEntity be, String compClass, String prefix, @Nullable ResourceLocation wantId, int wantCount,
        IConsumableProvider preview, List<ConfigDiff.DiffEntry> changes, List<ConfigDiff.MissingConsumable> missing
    ) {
        if (getComponent(be, compClass) == null || (wantId == null && wantCount <= 0)) return false;
        ItemStack cur = getDropStack(be, compClass);
        Map<ResourceLocation, Integer> curMap = new LinkedHashMap<>();
        ResourceLocation curId = ReflectiveBridge.itemId(cur);
        if (curId != null && !cur.isEmpty()) curMap.put(curId, cur.getCount());
        Map<ResourceLocation, Integer> wantMap = new LinkedHashMap<>();
        if (wantId != null && wantCount > 0) wantMap.put(wantId, wantCount);
        UpgradeSyncHelper.appendDiffAndMissing(prefix, "upgrade", wantMap, curMap, true, preview, changes, missing);
        return true;
    }

    private static boolean previewSingleSlot(
        BlockEntity be, String compClass, String slotKey, String label, @Nullable ResourceLocation wantId,
        IConsumableProvider preview, List<ConfigDiff.DiffEntry> changes, List<ConfigDiff.MissingConsumable> missing
    ) {
        if (getComponent(be, compClass) == null || wantId == null) return false;
        ResourceLocation curId = ReflectiveBridge.itemId(getDropStack(be, compClass));
        if (wantId.equals(curId)) return true;
        changes.add(new ConfigDiff.DiffEntry(label, curId == null ? "none" : curId.getPath(), wantId.getPath()));
        ConsumableRequirement req = new ConsumableRequirement(slotKey, wantId, false, 1, null, true);
        int available = preview.countAvailable(req);
        if (available < 1) {
            missing.add(new ConfigDiff.MissingConsumable(req, available, 1));
        }
        return true;
    }
}
