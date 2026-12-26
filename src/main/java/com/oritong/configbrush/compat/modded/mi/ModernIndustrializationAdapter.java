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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluid;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private static final String KEY_ITEM_PIPES = "item_pipes";
    private static final String KEY_FLUID_PIPES = "fluid_pipes";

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
        Object nodesObj = ReflectiveBridge.invoke(be, "getNodes").orElse(null);
        if (!(nodesObj instanceof Set<?> nodes) || nodes.isEmpty()) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_KIND, KIND_PIPE);
        Map<String, String> summary = new LinkedHashMap<>();
        List<ConsumableRequirement> consumables = new ArrayList<>();

        ListTag itemPipes = new ListTag();
        ListTag fluidPipes = new ListTag();
        for (Object node : nodes) {
            if (ReflectiveBridge.isInstance(node, CLS_ITEM_NODE)) {
                Object connsObj = ReflectiveBridge.getField(node, "connections").orElse(null);
                if (connsObj instanceof List<?> conns) {
                    for (Object conn : conns) {
                        Object dirObj = ReflectiveBridge.getField(conn, "direction").orElse(null);
                        if (!(dirObj instanceof Direction dir)) continue;
                        if (ctx.clickedFace() != null && dir != ctx.clickedFace()) continue;
                        CompoundTag ct = new CompoundTag();
                        ct.putString("dir", dir.getSerializedName());
                        Object typeObj = ReflectiveBridge.getField(conn, "type").orElse(null);
                        if (typeObj instanceof Enum<?> e) ct.putString("type", e.name());
                        ct.putBoolean("whitelist", ReflectiveBridge.asBoolean(ReflectiveBridge.getField(conn, "whitelist").orElse(true), true));
                        ct.putInt("insert_priority", ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "insertPriority").orElse(0), 0));
                        ct.putInt("extract_priority", ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "extractPriority").orElse(-10), -10));
                        Object stacksObj = ReflectiveBridge.getField(conn, "stacks").orElse(null);
                        if (stacksObj instanceof ItemStack[] arr) {
                            ListTag filterList = new ListTag();
                            for (int i = 0; i < arr.length; i++) {
                                ItemStack ghost = ReflectiveBridge.stripToGhost(arr[i]);
                                CompoundTag ft = new CompoundTag();
                                ft.putInt("slot", i);
                                if (!ghost.isEmpty()) {
                                    ft.put("item", ghost.save(ctx.level().registryAccess()));
                                }
                                filterList.add(ft);
                            }
                            ct.put("filters", filterList);
                        }
                        Object upgObj = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null);
                        if (upgObj instanceof ItemStack upg && !upg.isEmpty()) {
                            ResourceLocation upgId = ReflectiveBridge.itemId(upg);
                            if (upgId != null) {
                                ct.putString("upgrade_item", upgId.toString());
                                ct.putInt("upgrade_count", upg.getCount());
                                consumables.add(new ConsumableRequirement(
                                    UpgradeSyncHelper.encodeSlotKey(SLOT_PIPE_UPGRADE_PREFIX, upgId),
                                    upgId, false, upg.getCount(), null, true
                                ));
                            }
                        }
                        itemPipes.add(ct);
                    }
                }
            } else if (ReflectiveBridge.isInstance(node, CLS_FLUID_NODE)) {
                Object connsObj = ReflectiveBridge.getField(node, "connections").orElse(null);
                if (connsObj instanceof List<?> conns) {
                    for (Object conn : conns) {
                        Object dirObj = ReflectiveBridge.getField(conn, "direction").orElse(null);
                        if (!(dirObj instanceof Direction dir)) continue;
                        if (ctx.clickedFace() != null && dir != ctx.clickedFace()) continue;
                        CompoundTag ct = new CompoundTag();
                        ct.putString("dir", dir.getSerializedName());
                        Object typeObj = ReflectiveBridge.getField(conn, "type").orElse(null);
                        if (typeObj instanceof Enum<?> e) ct.putString("type", e.name());
                        ct.putInt("priority", ReflectiveBridge.asInt(ReflectiveBridge.getField(conn, "priority").orElse(0), 0));
                        fluidPipes.add(ct);
                    }
                }
            }
        }
        if (!itemPipes.isEmpty()) {
            payload.put(KEY_ITEM_PIPES, itemPipes);
            summary.put("item_pipe_faces", String.valueOf(itemPipes.size()));
        }
        if (!fluidPipes.isEmpty()) {
            payload.put(KEY_FLUID_PIPES, fluidPipes);
            summary.put("fluid_pipe_faces", String.valueOf(fluidPipes.size()));
        }
        if (itemPipes.isEmpty() && fluidPipes.isEmpty()) {
            return Optional.empty();
        }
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
        Object nodesObj = be != null ? ReflectiveBridge.invoke(be, "getNodes").orElse(null) : null;
        if (!(nodesObj instanceof Set<?> nodes)) {
            return ConfigDiff.incompatible("MI pipe nodes unavailable");
        }
        boolean hasItemNode = nodes.stream().anyMatch(n -> ReflectiveBridge.isInstance(n, CLS_ITEM_NODE));
        boolean hasFluidNode = nodes.stream().anyMatch(n -> ReflectiveBridge.isInstance(n, CLS_FLUID_NODE));
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        if (hasItemNode && payload.contains(KEY_ITEM_PIPES, Tag.TAG_LIST)) {
            changes.add(new ConfigDiff.DiffEntry("item_pipe_config", "current", "blueprint"));
        }
        if (hasFluidNode && payload.contains(KEY_FLUID_PIPES, Tag.TAG_LIST)) {
            changes.add(new ConfigDiff.DiffEntry("fluid_pipe_config", "current", "blueprint"));
        }
        if (changes.isEmpty()) {
            return ConfigDiff.incompatible("MI pipe type mismatch");
        }
        return ConfigDiff.compatible(changes, "MI pipe configuration ready");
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
        Object nodesObj = ReflectiveBridge.invoke(be, "getNodes").orElse(null);
        if (!(nodesObj instanceof Set<?> nodes)) {
            return ApplyResult.incompatible("MI pipe nodes unavailable");
        }
        boolean modified = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        for (Object node : nodes) {
            if (ReflectiveBridge.isInstance(node, CLS_ITEM_NODE) && payload.contains(KEY_ITEM_PIPES, Tag.TAG_LIST)) {
                Object connsObj = ReflectiveBridge.getField(node, "connections").orElse(null);
                if (connsObj instanceof List<?> conns) {
                    ListTag list = payload.getList(KEY_ITEM_PIPES, Tag.TAG_COMPOUND);
                    for (int i = 0; i < list.size(); i++) {
                        CompoundTag ct = list.getCompound(i);
                        Direction wantDir = ctx.clickedFace() != null ? ctx.clickedFace() : ReflectiveBridge.parseDirection(ct.getString("dir"));
                        if (wantDir == null) continue;
                        for (Object conn : conns) {
                            if (ReflectiveBridge.getField(conn, "direction").orElse(null) != wantDir) continue;
                            setPipeEndpoint(conn, ct.getString("type"));
                            ReflectiveBridge.setField(conn, "whitelist", ct.getBoolean("whitelist"));
                            ReflectiveBridge.setField(conn, "insertPriority", ct.getInt("insert_priority"));
                            ReflectiveBridge.setField(conn, "extractPriority", ct.getInt("extract_priority"));
                            if (ct.contains("filters", Tag.TAG_LIST) && ReflectiveBridge.getField(conn, "stacks").orElse(null) instanceof ItemStack[] arr) {
                                ListTag fList = ct.getList("filters", Tag.TAG_COMPOUND);
                                for (int s = 0; s < fList.size(); s++) {
                                    CompoundTag ft = fList.getCompound(s);
                                    int idx = ft.getInt("slot");
                                    if (idx < 0 || idx >= arr.length) continue;
                                    arr[idx] = ft.contains("item", Tag.TAG_COMPOUND)
                                        ? ReflectiveBridge.stripToGhost(ItemStack.parseOptional(ctx.level().registryAccess(), ft.getCompound("item")))
                                        : ItemStack.EMPTY;
                                }
                                ReflectiveBridge.invoke(conn, "refreshStacksCache");
                            }
                            if (options.applyConsumables() && !options.dryRun() && ct.contains("upgrade_item")) {
                                ResourceLocation wantId = ResourceLocation.tryParse(ct.getString("upgrade_item"));
                                int wantCount = ct.getInt("upgrade_count");
                                ItemStack curUpg = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                                Map<ResourceLocation, Integer> curMap = new LinkedHashMap<>();
                                ResourceLocation curId = ReflectiveBridge.itemId(curUpg);
                                if (curId != null && !curUpg.isEmpty()) curMap.put(curId, curUpg.getCount());
                                Map<ResourceLocation, Integer> wantMap = new LinkedHashMap<>();
                                if (wantId != null && wantCount > 0) wantMap.put(wantId, wantCount);
                                UpgradeSyncHelper.syncUpgrades(
                                    SLOT_PIPE_UPGRADE_PREFIX, wantMap, curMap, consumables,
                                    (id, stack) -> {
                                        ItemStack existing = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                                        if (existing.isEmpty()) {
                                            ReflectiveBridge.setField(conn, "upgradeStack", stack.copy());
                                            return stack.getCount();
                                        }
                                        if (ItemStack.isSameItemSameComponents(existing, stack)) {
                                            int add = Math.min(stack.getCount(), existing.getMaxStackSize() - existing.getCount());
                                            existing.grow(add);
                                            return add;
                                        }
                                        return 0;
                                    },
                                    (id, max) -> {
                                        ItemStack existing = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                                        if (existing.isEmpty() || !id.equals(ReflectiveBridge.itemId(existing))) return ItemStack.EMPTY;
                                        int take = Math.min(max, existing.getCount());
                                        ItemStack removed = existing.copyWithCount(take);
                                        if (take >= existing.getCount()) {
                                            ReflectiveBridge.setField(conn, "upgradeStack", ItemStack.EMPTY);
                                        } else {
                                            existing.shrink(take);
                                        }
                                        return removed;
                                    },
                                    missing
                                );
                            }
                            modified = true;
                        }
                    }
                }
            } else if (ReflectiveBridge.isInstance(node, CLS_FLUID_NODE) && payload.contains(KEY_FLUID_PIPES, Tag.TAG_LIST)) {
                Object connsObj = ReflectiveBridge.getField(node, "connections").orElse(null);
                if (connsObj instanceof List<?> conns) {
                    ListTag list = payload.getList(KEY_FLUID_PIPES, Tag.TAG_COMPOUND);
                    for (int i = 0; i < list.size(); i++) {
                        CompoundTag ct = list.getCompound(i);
                        Direction wantDir = ctx.clickedFace() != null ? ctx.clickedFace() : ReflectiveBridge.parseDirection(ct.getString("dir"));
                        if (wantDir == null) continue;
                        for (Object conn : conns) {
                            if (ReflectiveBridge.getField(conn, "direction").orElse(null) != wantDir) continue;
                            setPipeEndpoint(conn, ct.getString("type"));
                            ReflectiveBridge.setField(conn, "priority", ct.getInt("priority"));
                            modified = true;
                        }
                    }
                }
            }
        }
        if (!modified && missing.isEmpty()) {
            return ApplyResult.noChange("MI pipe configuration unchanged");
        }
        ReflectiveBridge.invoke(be, "sync");
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied MI pipe config (missing upgrades)");
        }
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied MI pipe configuration");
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
            Object nodesObj = ReflectiveBridge.invoke(be, "getNodes").orElse(null);
            if (nodesObj instanceof Set<?> nodes) {
                for (Object node : nodes) {
                    if (!ReflectiveBridge.isInstance(node, CLS_ITEM_NODE)) continue;
                    Object connsObj = ReflectiveBridge.getField(node, "connections").orElse(null);
                    if (!(connsObj instanceof List<?> conns)) continue;
                    for (Object conn : conns) {
                        if (ctx.clickedFace() != null && ReflectiveBridge.getField(conn, "direction").orElse(null) != ctx.clickedFace()) {
                            continue;
                        }
                        out.addAll(UpgradeSyncHelper.extractForUndo(
                            SLOT_PIPE_UPGRADE_PREFIX,
                            deltas,
                            (id, max) -> {
                                ItemStack existing = ReflectiveBridge.getField(conn, "upgradeStack").orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                                if (existing.isEmpty() || !id.equals(ReflectiveBridge.itemId(existing))) {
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
                        ));
                    }
                }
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

    private static void setPipeEndpoint(Object conn, String typeName) {
        Class<?> cls = ReflectiveBridge.findClass(CLS_PIPE_ENDPOINT).orElse(null);
        if (cls == null) return;
        ReflectiveBridge.findEnumConstant(cls, typeName).ifPresent(e -> ReflectiveBridge.setField(conn, "type", e));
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
