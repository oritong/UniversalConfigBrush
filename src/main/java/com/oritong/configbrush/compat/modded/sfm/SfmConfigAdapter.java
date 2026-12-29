package com.oritong.configbrush.compat.modded.sfm;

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
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Dedicated soft-compat adapter for Super Factory Manager 1.21.1 ({@code sfm}).
 *
 * <p>Bridges verified {@code TeamDman/SuperFactoryManager} 1.21.1 NeoForge APIs:
 * <ul>
 *   <li><b>Factory Manager</b> ({@code ManagerBlockEntity}): copies SFML program string, optional
 *       program name, and label positions converted to relative {@code (dx, dy, dz)} offsets.
 *       Applies translated/rotated labels and recompiles immediately via
 *       {@code DiskItem.setProgram}, {@code LabelPositionHolder.save}, and
 *       {@code ManagerBlockEntity.rebuildProgramAndUpdateDisk}. Empty target managers require one
 *       real {@code sfm:disk} in survival mode (anti-dupe physical extraction on undo).</li>
 *   <li><b>Cable Facades</b> ({@code IFacadableBlock} / {@code IFacadeBlockEntity}): copies and
 *       applies {@code FacadeData} ({@code block_state}, {@code direction}, {@code texture_mode})
 *       and {@code FacadeTransparency} / {@code LightBlock.LEVEL}, swapping between facade and
 *       non-facade cable blocks when needed.</li>
 * </ul>
 */
public final class SfmConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "sfm");
    public static final ResourceLocation DISK_ITEM_ID = new ResourceLocation("sfm", "disk");
    public static final String SLOT_DISK = "sfm_disk";

    private static final String CLS_MANAGER_BE = "ca.teamdman.sfm.common.blockentity.ManagerBlockEntity";
    private static final String CLS_DISK_ITEM = "ca.teamdman.sfm.common.item.DiskItem";
    private static final String CLS_LABEL_HOLDER = "ca.teamdman.sfm.common.label.LabelPositionHolder";
    private static final String CLS_FACADABLE_BLOCK = "ca.teamdman.sfm.common.block.IFacadableBlock";
    private static final String CLS_FACADE_BE = "ca.teamdman.sfm.common.blockentity.IFacadeBlockEntity";
    private static final String CLS_FACADE_DATA = "ca.teamdman.sfm.common.facade.FacadeData";
    private static final String CLS_FACADE_TRANSPARENCY = "ca.teamdman.sfm.common.facade.FacadeTransparency";

    private static final String KEY_KIND = "kind";
    private static final String KIND_MANAGER = "manager";
    private static final String KIND_FACADE = "facade";

    private static final String KEY_HAS_DISK = "has_disk";
    private static final String KEY_PROGRAM = "program";
    private static final String KEY_PROGRAM_NAME = "program_name";
    private static final String KEY_LABELS = "labels";
    private static final String KEY_SOURCE_FACING = "source_facing";

    private static final String KEY_HAS_FACADE = "has_facade";
    private static final String KEY_FACADE_DATA = "facade_data";
    private static final String KEY_FACADE_TRANSPARENCY = "facade_transparency";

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
        if (be != null && ReflectiveBridge.isInstance(be, CLS_MANAGER_BE)) {
            return true;
        }
        return ReflectiveBridge.isInstance(ctx.state().getBlock(), CLS_FACADABLE_BLOCK)
            || (be != null && ReflectiveBridge.isInstance(be, CLS_FACADE_BE));
    }

    @Override
    public boolean isCompatibleTarget(BrushContext targetCtx, BrushConfigData data) {
        if (!IConfigAdapter.super.isCompatibleTarget(targetCtx, data)) {
            return false;
        }
        String kind = data.virtualPayload().getString(KEY_KIND);
        BlockEntity be = targetCtx.blockEntity();
        if (KIND_MANAGER.equals(kind)) {
            return be != null && ReflectiveBridge.isInstance(be, CLS_MANAGER_BE);
        }
        if (KIND_FACADE.equals(kind)) {
            return ReflectiveBridge.isInstance(targetCtx.state().getBlock(), CLS_FACADABLE_BLOCK)
                || (be != null && ReflectiveBridge.isInstance(be, CLS_FACADE_BE));
        }
        return false;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be != null && ReflectiveBridge.isInstance(be, CLS_MANAGER_BE)) {
            return captureManager(ctx, be);
        }
        if (ReflectiveBridge.isInstance(ctx.state().getBlock(), CLS_FACADABLE_BLOCK)
            || (be != null && ReflectiveBridge.isInstance(be, CLS_FACADE_BE))) {
            return captureFacade(ctx, be);
        }
        return Optional.empty();
    }

    private Optional<BrushConfigData> captureManager(BrushContext ctx, BlockEntity manager) {
        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_KIND, KIND_MANAGER);
        Map<String, String> summary = new LinkedHashMap<>();

        ctx.targetHorizontalFacing().ifPresent(dir -> payload.putString(KEY_SOURCE_FACING, dir.getSerializedName()));

        ItemStack disk = getManagerDisk(manager);
        if (disk.isEmpty()) {
            payload.putBoolean(KEY_HAS_DISK, false);
            return Optional.empty();
        }

        payload.putBoolean(KEY_HAS_DISK, true);
        String program = getDiskProgram(disk);
        String programName = getDiskProgramName(disk);
        CompoundTag labelsTag = readRelativeLabels(disk, ctx.pos());

        if (program.isBlank() && labelsTag.isEmpty() && programName.isBlank()) {
            return Optional.empty();
        }
        payload.putString(KEY_PROGRAM, program);
        if (!programName.isBlank()) {
            payload.putString(KEY_PROGRAM_NAME, programName);
            summary.put("program", programName);
        } else if (!program.isBlank()) {
            summary.put("program", program.length() + " chars");
        }
        if (!labelsTag.isEmpty()) {
            payload.put(KEY_LABELS, labelsTag);
            summary.put("labels", String.valueOf(labelsTag.size()));
        }

        List<ConsumableRequirement> reqs = List.of(createDiskRequirement());
        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            reqs,
            summary
        ));
    }

    private Optional<BrushConfigData> captureSnapshotForUndo(BrushContext ctx, BlockEntity manager) {
        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_KIND, KIND_MANAGER);
        ctx.targetHorizontalFacing().ifPresent(dir -> payload.putString(KEY_SOURCE_FACING, dir.getSerializedName()));

        ItemStack disk = getManagerDisk(manager);
        if (disk.isEmpty()) {
            payload.putBoolean(KEY_HAS_DISK, false);
        } else {
            payload.putBoolean(KEY_HAS_DISK, true);
            payload.putString(KEY_PROGRAM, getDiskProgram(disk));
            String name = getDiskProgramName(disk);
            if (!name.isBlank()) {
                payload.putString(KEY_PROGRAM_NAME, name);
            }
            CompoundTag labelsTag = readRelativeLabels(disk, ctx.pos());
            if (!labelsTag.isEmpty()) {
                payload.put(KEY_LABELS, labelsTag);
            }
        }
        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            List.of(),
            Map.of()
        ));
    }

    private Optional<BrushConfigData> captureFacade(BrushContext ctx, @Nullable BlockEntity be) {
        CompoundTag payload = new CompoundTag();
        payload.putString(KEY_KIND, KIND_FACADE);
        Map<String, String> summary = new LinkedHashMap<>();

        Object facadeData = be != null ? ReflectiveBridge.invoke(be, "getFacadeData").orElse(null) : null;
        if (facadeData == null) {
            payload.putBoolean(KEY_HAS_FACADE, false);
            summary.put("facade", "none");
        } else {
            CompoundTag dataTag = new CompoundTag();
            ReflectiveBridge.invoke(facadeData, "save", new Class<?>[]{CompoundTag.class}, dataTag);
            if (!dataTag.contains("sfm:facade", Tag.TAG_COMPOUND)) {
                return Optional.empty();
            }
            payload.putBoolean(KEY_HAS_FACADE, true);
            payload.put(KEY_FACADE_DATA, dataTag);

            String transparency = readTransparencyProperty(ctx.state());
            if (transparency != null) {
                payload.putString(KEY_FACADE_TRANSPARENCY, transparency);
            }
            CompoundTag bsTag = dataTag.getCompound("sfm:facade").getCompound("block_state");
            String blockName = bsTag.getString("Name");
            if (!blockName.isEmpty()) {
                summary.put("facade", blockName);
            }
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
            return ConfigDiff.incompatible("Incompatible SFM target");
        }
        CompoundTag payload = data.virtualPayload();
        String kind = payload.getString(KEY_KIND);
        BlockEntity be = ctx.blockEntity();

        if (KIND_MANAGER.equals(kind)) {
            if (be == null || !ReflectiveBridge.isInstance(be, CLS_MANAGER_BE)) {
                return ConfigDiff.incompatible("Not an SFM Factory Manager");
            }
            return previewManagerDiff(ctx, be, payload, options);
        }
        if (KIND_FACADE.equals(kind)) {
            if (!ReflectiveBridge.isInstance(ctx.state().getBlock(), CLS_FACADABLE_BLOCK)) {
                return ConfigDiff.incompatible("Not an SFM facadable cable");
            }
            return previewFacadeDiff(ctx, be, payload, options);
        }
        return ConfigDiff.incompatible("Unknown SFM blueprint kind");
    }

    private ConfigDiff previewManagerDiff(
        BrushContext ctx,
        BlockEntity manager,
        CompoundTag payload,
        ApplyOptions options
    ) {
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        boolean wantDisk = payload.getBoolean(KEY_HAS_DISK);
        ItemStack curDisk = getManagerDisk(manager);

        if (!wantDisk) {
            return curDisk.isEmpty()
                ? ConfigDiff.noChange("Manager is already empty")
                : ConfigDiff.compatible(List.of(new ConfigDiff.DiffEntry("disk", "present", "empty")), "Clear SFM manager");
        }

        if (curDisk.isEmpty()) {
            changes.add(new ConfigDiff.DiffEntry("disk", "empty", "sfm:disk"));
            if (options.applyConsumables()) {
                ConsumableRequirement req = createDiskRequirement();
                IConsumableProvider preview = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode());
                int available = preview.countAvailable(req);
                if (available < 1) {
                    missing.add(new ConfigDiff.MissingConsumable(req, available, 1));
                }
            }
        }

        String wantProgram = normalizeProgram(payload.getString(KEY_PROGRAM));
        String curProgram = curDisk.isEmpty() ? "" : normalizeProgram(getDiskProgram(curDisk));
        if (!wantProgram.equals(curProgram)) {
            changes.add(new ConfigDiff.DiffEntry(
                "program",
                curProgram.isBlank() ? "empty" : curProgram.length() + " chars",
                wantProgram.isBlank() ? "empty" : wantProgram.length() + " chars"
            ));
        }

        String wantName = payload.getString(KEY_PROGRAM_NAME);
        String curName = curDisk.isEmpty() ? "" : getDiskProgramName(curDisk);
        if (!wantName.isEmpty() && !wantName.equals(curName)) {
            changes.add(new ConfigDiff.DiffEntry("program_name", curName.isEmpty() ? "unnamed" : curName, wantName));
        }

        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);
        CompoundTag wantLabels = payload.getCompound(KEY_LABELS);
        CompoundTag translatedWant = translateLabelsTag(wantLabels, ctx.pos(), srcFacing, tgtFacing, options.relativeFacing());
        CompoundTag curLabelsAbs = curDisk.isEmpty() ? new CompoundTag() : readAbsoluteLabels(curDisk);
        if (!translatedWant.equals(curLabelsAbs)) {
            changes.add(new ConfigDiff.DiffEntry("labels", String.valueOf(curLabelsAbs.size()), String.valueOf(translatedWant.size())));
        }

        if (changes.isEmpty() && missing.isEmpty()) {
            return ConfigDiff.noChange("SFM manager config matches");
        }
        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Missing sfm:disk for empty Factory Manager");
        }
        return ConfigDiff.compatible(changes, "SFM manager ready (" + changes.size() + " changes)");
    }

    private ConfigDiff previewFacadeDiff(
        BrushContext ctx,
        @Nullable BlockEntity be,
        CompoundTag payload,
        ApplyOptions options
    ) {
        boolean wantFacade = payload.getBoolean(KEY_HAS_FACADE);
        Object curFacade = be != null ? ReflectiveBridge.invoke(be, "getFacadeData").orElse(null) : null;

        if (!wantFacade) {
            if (curFacade == null) {
                return ConfigDiff.noChange("SFM cable has no facade");
            }
            return ConfigDiff.compatible(
                List.of(new ConfigDiff.DiffEntry("facade", "applied", "none")),
                "Clear SFM cable facade"
            );
        }

        CompoundTag wantDataTag = payload.getCompound(KEY_FACADE_DATA);
        CompoundTag curDataTag = new CompoundTag();
        if (curFacade != null) {
            ReflectiveBridge.invoke(curFacade, "save", new Class<?>[]{CompoundTag.class}, curDataTag);
        }
        String wantTrans = payload.getString(KEY_FACADE_TRANSPARENCY);
        String curTrans = Objects.requireNonNullElse(readTransparencyProperty(ctx.state()), "");

        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        if (!wantDataTag.equals(curDataTag)) {
            String wantName = wantDataTag.getCompound("sfm:facade").getCompound("block_state").getString("Name");
            String curName = curDataTag.getCompound("sfm:facade").getCompound("block_state").getString("Name");
            changes.add(new ConfigDiff.DiffEntry("facade", curName.isEmpty() ? "none" : curName, wantName));
        }
        if (!wantTrans.isEmpty() && !wantTrans.equals(curTrans)) {
            changes.add(new ConfigDiff.DiffEntry("transparency", curTrans.isEmpty() ? "default" : curTrans, wantTrans));
        }

        if (changes.isEmpty()) {
            return ConfigDiff.noChange("SFM cable facade matches");
        }
        return ConfigDiff.compatible(changes, "SFM cable facade ready (" + changes.size() + " changes)");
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
            return ApplyResult.incompatible("Incompatible SFM target");
        }
        CompoundTag payload = data.virtualPayload();
        String kind = payload.getString(KEY_KIND);
        BlockEntity be = ctx.blockEntity();

        if (KIND_MANAGER.equals(kind)) {
            if (be == null || !ReflectiveBridge.isInstance(be, CLS_MANAGER_BE)) {
                return ApplyResult.incompatible("Not an SFM Factory Manager");
            }
            return applyManager(ctx, be, payload, options, consumables);
        }
        if (KIND_FACADE.equals(kind)) {
            if (!ReflectiveBridge.isInstance(ctx.state().getBlock(), CLS_FACADABLE_BLOCK)) {
                return ApplyResult.incompatible("Not an SFM facadable cable");
            }
            return applyFacade(ctx, be, payload);
        }
        return ApplyResult.incompatible("Unknown SFM blueprint kind");
    }

    private ApplyResult applyManager(
        BrushContext ctx,
        BlockEntity manager,
        CompoundTag payload,
        ApplyOptions options,
        IConsumableProvider consumables
    ) {
        BrushConfigData previous = captureSnapshotForUndo(ctx, manager).orElse(null);
        boolean wantDisk = payload.getBoolean(KEY_HAS_DISK);
        ItemStack disk = getManagerDisk(manager);

        if (!wantDisk) {
            if (disk.isEmpty()) {
                return ApplyResult.noChange("Manager is already empty");
            }
            return ApplyResult.noChange("Manager empty-snapshot state restored");
        }

        boolean insertedNewDisk = false;
        if (disk.isEmpty()) {
            if (!options.applyConsumables() && !options.creativeMode()) {
                List<ConfigDiff.MissingConsumable> missing = List.of(
                    new ConfigDiff.MissingConsumable(createDiskRequirement(), 0, 1)
                );
                return ApplyResult.partial(previous, List.of(), missing, "Requires sfm:disk for empty manager");
            }
            List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
            ItemStack acquired = acquireDiskForEmptyManager(consumables, missing);
            if (acquired.isEmpty()) {
                return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Missing sfm:disk");
            }
            disk = acquired.copyWithCount(1);
            insertedNewDisk = true;
        }

        String wantProgram = normalizeProgram(payload.getString(KEY_PROGRAM));
        String wantName = payload.getString(KEY_PROGRAM_NAME);
        Direction srcFacing = ReflectiveBridge.parseDirection(payload.getString(KEY_SOURCE_FACING));
        Direction tgtFacing = ctx.targetHorizontalFacing().orElse(null);
        CompoundTag wantLabels = payload.getCompound(KEY_LABELS);
        CompoundTag translatedAbs = translateLabelsTag(wantLabels, ctx.pos(), srcFacing, tgtFacing, options.relativeFacing());

        boolean changed = insertedNewDisk;
        if (!wantProgram.equals(normalizeProgram(getDiskProgram(disk)))) {
            setDiskProgram(disk, wantProgram);
            changed = true;
        }
        if (!wantName.isEmpty() && !wantName.equals(getDiskProgramName(disk))) {
            setDiskProgramName(disk, wantName);
            changed = true;
        }
        CompoundTag curAbs = readAbsoluteLabels(disk);
        if (!translatedAbs.equals(curAbs)) {
            writeAbsoluteLabels(disk, translatedAbs);
            changed = true;
        }

        if (!changed) {
            return ApplyResult.noChange("SFM manager config unchanged");
        }

        if (insertedNewDisk) {
            if (!setManagerDisk(manager, disk)) {
                consumables.returnItem(disk);
                return ApplyResult.incompatible("Failed to insert SFM disk into manager");
            }
            ReflectiveBridge.invoke(manager, "ensureRebuildWarnings");
            ReflectiveBridge.invoke(manager, "rebuildProgramAndUpdateDisk");
            consumables.recordDelta(ConsumedDelta.inserted(SLOT_DISK, disk.copy()));
        } else {
            // Recompile program immediately and update client/menu state without opening GUI.
            ReflectiveBridge.invoke(manager, "ensureRebuildWarnings");
            ReflectiveBridge.invoke(manager, "rebuildProgramAndUpdateDisk");
        }
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied SFM manager configuration");
    }

    private ApplyResult applyFacade(BrushContext ctx, @Nullable BlockEntity be, CompoundTag payload) {
        BrushConfigData previous = captureFacade(ctx, be).orElse(null);
        Level level = ctx.level();
        BlockPos pos = ctx.pos();
        Block block = ctx.state().getBlock();
        boolean wantFacade = payload.getBoolean(KEY_HAS_FACADE);

        if (!wantFacade) {
            Object curFacade = be != null ? ReflectiveBridge.invoke(be, "getFacadeData").orElse(null) : null;
            if (curFacade == null) {
                return ApplyResult.noChange("SFM cable has no facade");
            }
            Object nonFacadeBlock = ReflectiveBridge.invoke(block, "getNonFacadeBlock").orElse(null);
            if (nonFacadeBlock == null) {
                return ApplyResult.incompatible("Cannot resolve non-facade SFM cable block");
            }
            Object nextStateObj = ReflectiveBridge.invoke(
                nonFacadeBlock,
                "getStateForPlacementByFacadePlan",
                new Class<?>[]{LevelAccessor.class, BlockPos.class},
                level, pos
            ).orElse(null);
            if (!(nextStateObj instanceof BlockState nextState)) {
                return ApplyResult.incompatible("Cannot construct non-facade SFM cable state");
            }
            level.setBlock(pos, nextState, Block.UPDATE_IMMEDIATE | Block.UPDATE_CLIENTS);
            markDirtyAndSync(ctx.refreshed());
            return ApplyResult.success(previous, "Cleared SFM cable facade");
        }

        CompoundTag dataTag = payload.getCompound(KEY_FACADE_DATA);
        Object newFacadeData = ReflectiveBridge.invokeStatic(
            CLS_FACADE_DATA,
            "load",
            new Class<?>[]{Level.class, CompoundTag.class},
            level, dataTag.copy()
        ).orElse(null);
        if (newFacadeData == null) {
            return ApplyResult.incompatible("Invalid SFM facade data");
        }

        BlockState facadeRenderState = readBlockStateFromFacadeTag(dataTag, level);
        String wantTrans = payload.getString(KEY_FACADE_TRANSPARENCY);
        if (wantTrans.isEmpty()) {
            wantTrans = facadeRenderState.isSolidRender(level, pos) ? "OPAQUE" : "TRANSLUCENT";
        }

        Object facadeBlock = ReflectiveBridge.invoke(block, "getFacadeBlock").orElse(null);
        if (facadeBlock == null) {
            return ApplyResult.incompatible("Cannot resolve SFM facade cable block");
        }
        Object nextStateObj = ReflectiveBridge.invoke(
            facadeBlock,
            "getStateForPlacementByFacadePlan",
            new Class<?>[]{LevelAccessor.class, BlockPos.class},
            level, pos
        ).orElse(null);
        if (!(nextStateObj instanceof BlockState nextState)) {
            return ApplyResult.incompatible("Cannot construct SFM facade cable state");
        }

        nextState = applyTransparencyProperty(nextState, wantTrans);
        if (nextState.hasProperty(LightBlock.LEVEL)) {
            nextState = nextState.setValue(LightBlock.LEVEL, facadeRenderState.getLightEmission(level, pos));
        }

        level.setBlock(pos, nextState, Block.UPDATE_IMMEDIATE | Block.UPDATE_CLIENTS);
        BlockEntity updatedBe = level.getBlockEntity(pos);
        if (updatedBe == null || !ReflectiveBridge.isInstance(updatedBe, CLS_FACADE_BE)) {
            return ApplyResult.incompatible("Updated SFM cable does not provide IFacadeBlockEntity");
        }
        ReflectiveBridge.invoke(
            updatedBe,
            "updateFacadeData",
            new Class<?>[]{newFacadeData.getClass()},
            newFacadeData
        );
        markDirtyAndSync(ctx.refreshed());
        return ApplyResult.success(previous, "Applied SFM cable facade");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !ReflectiveBridge.isInstance(be, CLS_MANAGER_BE) || deltas == null || deltas.isEmpty()) {
            return List.of();
        }
        boolean insertedDisk = deltas.stream()
            .anyMatch(d -> SLOT_DISK.equals(d.slotKey()) && d.hasInsertedItem());
        if (!insertedDisk) {
            return List.of();
        }
        ItemStack removed = extractDiskFromManager(be);
        if (removed.isEmpty()) {
            return List.of();
        }
        markDirtyAndSync(ctx);
        return List.of(removed);
    }

    @Override
    public boolean restoreFromUndo(
        BrushContext ctx,
        @Nullable BrushConfigData previousConfig,
        List<ConsumedDelta> deltas,
        Consumer<ItemStack> refundConsumer
    ) {
        if (deltas != null && !deltas.isEmpty()) {
            List<ItemStack> extracted = extractConsumablesForUndo(ctx, deltas);
            for (ItemStack stack : extracted) {
                if (stack != null && !stack.isEmpty()) {
                    refundConsumer.accept(stack);
                }
            }
        }
        if (previousConfig == null) {
            return true;
        }
        // Restore using exact world positions (virtualOnly sets relativeFacing = false).
        ApplyResult restored = apply(
            ctx.refreshed(),
            previousConfig,
            ApplyOptions.virtualOnly(ctx.clickedFace()),
            IConsumableProvider.empty()
        );
        return restored.status() != CompatibilityStatus.INCOMPATIBLE
            && restored.status() != CompatibilityStatus.REJECTED_NO_PERMISSION;
    }

    /**
     * Requirement for a single {@code sfm:disk} when applying a program to an empty manager.
     */
    public static ConsumableRequirement createDiskRequirement() {
        return new ConsumableRequirement(SLOT_DISK, DISK_ITEM_ID, false, 1, null, false);
    }

    /**
     * Anti-dupe acquisition helper for empty Factory Managers.
     * Returns empty stack and populates {@code missingOut} if player lacks {@code sfm:disk} in survival.
     */
    public static ItemStack acquireDiskForEmptyManager(
        IConsumableProvider provider,
        List<ConfigDiff.MissingConsumable> missingOut
    ) {
        ConsumableRequirement req = createDiskRequirement();
        int available = provider.countAvailable(req);
        ItemStack taken = provider.consume(req, 1);
        if (taken == null || taken.isEmpty()) {
            missingOut.add(new ConfigDiff.MissingConsumable(req, available, 1));
            return ItemStack.EMPTY;
        }
        if (taken.getCount() > 1) {
            provider.returnItem(taken.copyWithCount(taken.getCount() - 1));
        }
        return taken.copyWithCount(1);
    }

    /**
     * Transforms a relative label offset {@code (dx, dy, dz)} from source manager space to target
     * manager space. When {@code relativeFacing} is {@code true} and both facings are horizontal,
     * rotates {@code (dx, dz)} clockwise by the delta from {@code sourceFacing} to {@code targetFacing}.
     */
    public static BlockPos transformOffset(
        int dx,
        int dy,
        int dz,
        @Nullable Direction sourceFacing,
        @Nullable Direction targetFacing,
        boolean relativeFacing
    ) {
        if (!relativeFacing
            || sourceFacing == null
            || targetFacing == null
            || sourceFacing.getAxis().isVertical()
            || targetFacing.getAxis().isVertical()
            || sourceFacing == targetFacing) {
            return new BlockPos(dx, dy, dz);
        }
        int deltaCw = Math.floorMod(targetFacing.get2DDataValue() - sourceFacing.get2DDataValue(), 4);
        return switch (deltaCw) {
            case 1 -> new BlockPos(-dz, dy, dx);   // 90 deg CW
            case 2 -> new BlockPos(-dx, dy, -dz);  // 180 deg
            case 3 -> new BlockPos(dz, dy, -dx);   // 270 deg CW (90 deg CCW)
            default -> new BlockPos(dx, dy, dz);
        };
    }

    /**
     * Translates relative label offsets stored in {@code relativeLabelsTag} into absolute
     * {@link BlockPos} entries anchored at {@code targetManagerPos}.
     */
    public static CompoundTag translateLabelsTag(
        CompoundTag relativeLabelsTag,
        BlockPos targetManagerPos,
        @Nullable Direction sourceFacing,
        @Nullable Direction targetFacing,
        boolean relativeFacing
    ) {
        CompoundTag abs = new CompoundTag();
        if (relativeLabelsTag == null || relativeLabelsTag.isEmpty()) {
            return abs;
        }
        for (String label : relativeLabelsTag.getAllKeys()) {
            ListTag relList = relativeLabelsTag.getList(label, Tag.TAG_COMPOUND);
            List<BlockPos> sorted = new ArrayList<>(relList.size());
            for (int i = 0; i < relList.size(); i++) {
                CompoundTag rel = relList.getCompound(i);
                BlockPos rotated = transformOffset(
                    rel.getInt("dx"),
                    rel.getInt("dy"),
                    rel.getInt("dz"),
                    sourceFacing,
                    targetFacing,
                    relativeFacing
                );
                sorted.add(targetManagerPos.offset(rotated));
            }
            sorted.sort(BLOCK_POS_ORDER);
            ListTag absList = new ListTag();
            for (BlockPos worldPos : sorted) {
                CompoundTag p = new CompoundTag();
                p.putInt("x", worldPos.getX());
                p.putInt("y", worldPos.getY());
                p.putInt("z", worldPos.getZ());
                absList.add(p);
            }
            if (!absList.isEmpty()) {
                abs.put(label, absList);
            }
        }
        return abs;
    }

    private static final Comparator<BlockPos> BLOCK_POS_ORDER = Comparator
        .comparingInt((BlockPos p) -> p.getX())
        .thenComparingInt(p -> p.getY())
        .thenComparingInt(p -> p.getZ());

    private static String normalizeProgram(String program) {
        return program == null ? "" : program.replace("\r", "");
    }

    private static ItemStack getManagerDisk(BlockEntity manager) {
        Object disk = ReflectiveBridge.invoke(manager, "getDisk").orElse(null);
        if (disk instanceof ItemStack stack && !stack.isEmpty()) {
            return stack;
        }
        if (manager instanceof Container container && container.getContainerSize() > 0) {
            ItemStack slot0 = container.getItem(0);
            if (!slot0.isEmpty()) {
                return slot0;
            }
        }
        return ItemStack.EMPTY;
    }

    private static boolean setManagerDisk(BlockEntity manager, ItemStack disk) {
        // ManagerBlockEntity implements vanilla Container (SRG-obfuscated in 1.20.1 prod); cast directly!
        if (manager instanceof Container container && container.getContainerSize() > 0) {
            container.setItem(0, disk);
            return !container.getItem(0).isEmpty() || !getManagerDisk(manager).isEmpty();
        }
        var m = ReflectiveBridge.findMethod(manager.getClass(), "setItem", int.class, ItemStack.class);
        if (m.isPresent()) {
            ReflectiveBridge.invokeMethod(m.get(), manager, 0, disk);
            return !getManagerDisk(manager).isEmpty();
        }
        return false;
    }

    private static ItemStack extractDiskFromManager(BlockEntity manager) {
        if (manager instanceof Container container && container.getContainerSize() > 0) {
            ItemStack current = container.getItem(0);
            if (current.isEmpty()) {
                return ItemStack.EMPTY;
            }
            ItemStack removed = container.removeItem(0, 1);
            return removed.isEmpty() ? ItemStack.EMPTY : removed;
        }
        Object current = ReflectiveBridge.invoke(manager, "getItem", new Class<?>[]{int.class}, 0).orElse(null);
        if (!(current instanceof ItemStack stack) || stack.isEmpty()) {
            return ItemStack.EMPTY;
        }
        Object removed = ReflectiveBridge.invoke(
            manager, "removeItem", new Class<?>[]{int.class, int.class}, 0, 1
        ).orElse(ItemStack.EMPTY);
        return removed instanceof ItemStack ext && !ext.isEmpty() ? ext : ItemStack.EMPTY;
    }

    private static String getDiskProgram(ItemStack disk) {
        Object res = ReflectiveBridge.invokeStatic(
            CLS_DISK_ITEM, "getProgramStringReadOnly", new Class<?>[]{ItemStack.class}, disk
        ).or(() -> ReflectiveBridge.invokeStatic(
            CLS_DISK_ITEM, "getProgramString", new Class<?>[]{ItemStack.class}, disk
        )).or(() -> ReflectiveBridge.invokeStatic(
            CLS_DISK_ITEM, "getProgram", new Class<?>[]{ItemStack.class}, disk
        )).orElse(null);
        if (res instanceof String s && !s.isEmpty()) {
            return s;
        }
        CompoundTag tag = disk.getTag();
        if (tag != null && tag.contains("sfm:program", Tag.TAG_STRING)) {
            return tag.getString("sfm:program");
        }
        return res instanceof String s ? s : "";
    }

    private static void setDiskProgram(ItemStack disk, String program) {
        String safeProgram = program == null ? "" : program;
        boolean invoked = ReflectiveBridge.findClass(CLS_DISK_ITEM)
            .flatMap(cls -> ReflectiveBridge.findMethod(cls, "setProgram", ItemStack.class, String.class))
            .map(m -> {
                ReflectiveBridge.invokeMethod(m, null, disk, safeProgram);
                return true;
            })
            .orElse(false);
        if (!invoked || (!safeProgram.isEmpty() && getDiskProgram(disk).isEmpty())) {
            disk.getOrCreateTag().putString("sfm:program", safeProgram);
        }
    }

    private static String getDiskProgramName(ItemStack disk) {
        Object res = ReflectiveBridge.invokeStatic(
            CLS_DISK_ITEM, "getProgramNameReadOnly", new Class<?>[]{ItemStack.class}, disk
        ).or(() -> ReflectiveBridge.invokeStatic(
            CLS_DISK_ITEM, "getProgramName", new Class<?>[]{ItemStack.class}, disk
        )).orElse(null);
        if (res instanceof String s && !s.isEmpty()) {
            return s;
        }
        CompoundTag tag = disk.getTag();
        if (tag != null && tag.contains("sfm:name", Tag.TAG_STRING)) {
            return tag.getString("sfm:name");
        }
        return res instanceof String s ? s : "";
    }

    private static void setDiskProgramName(ItemStack disk, String name) {
        String safeName = name == null ? "" : name;
        boolean invoked = ReflectiveBridge.findClass(CLS_DISK_ITEM)
            .flatMap(cls -> ReflectiveBridge.findMethod(cls, "setProgramName", ItemStack.class, String.class))
            .map(m -> {
                ReflectiveBridge.invokeMethod(m, null, disk, safeName);
                return true;
            })
            .orElse(false);
        if (!invoked || (!safeName.isEmpty() && getDiskProgramName(disk).isEmpty())) {
            disk.getOrCreateTag().putString("sfm:name", safeName);
        }
    }

    private static CompoundTag readRelativeLabels(ItemStack disk, BlockPos origin) {
        return collectLabels(disk, origin, true);
    }

    private static CompoundTag readAbsoluteLabels(ItemStack disk) {
        return collectLabels(disk, BlockPos.ZERO, false);
    }

    /**
     * Reads labels via {@code LabelPositionHolder#forEach(BiConsumer)} because SFM's
     * {@code BlockPosSet} extends fastutil {@code LongOpenHashSet} (iterating it as a raw
     * {@code Set<?>} yields boxed {@code Long}s, not {@code BlockPos} instances).
     */
    private static CompoundTag collectLabels(ItemStack disk, BlockPos origin, boolean relative) {
        CompoundTag out = new CompoundTag();
        Object holder = ReflectiveBridge.invokeStatic(
            CLS_LABEL_HOLDER, "fromReadOnly", new Class<?>[]{ItemStack.class}, disk
        ).or(() -> ReflectiveBridge.invokeStatic(
            CLS_LABEL_HOLDER, "from", new Class<?>[]{ItemStack.class}, disk
        )).orElse(null);
        if (holder == null) {
            return out;
        }
        Map<String, List<BlockPos>> collected = new TreeMap<>();
        BiConsumer<String, BlockPos> consumer = (label, pos) -> {
            if (label == null || label.isBlank() || pos == null) {
                return;
            }
            BlockPos entry = relative
                ? new BlockPos(pos.getX() - origin.getX(), pos.getY() - origin.getY(), pos.getZ() - origin.getZ())
                : pos.immutable();
            collected.computeIfAbsent(label, k -> new ArrayList<>()).add(entry);
        };
        ReflectiveBridge.invoke(holder, "forEach", new Class<?>[]{BiConsumer.class}, consumer);
        for (Map.Entry<String, List<BlockPos>> entry : collected.entrySet()) {
            List<BlockPos> positions = entry.getValue();
            positions.sort(BLOCK_POS_ORDER);
            ListTag list = new ListTag();
            for (BlockPos p : positions) {
                CompoundTag tag = new CompoundTag();
                if (relative) {
                    tag.putInt("dx", p.getX());
                    tag.putInt("dy", p.getY());
                    tag.putInt("dz", p.getZ());
                } else {
                    tag.putInt("x", p.getX());
                    tag.putInt("y", p.getY());
                    tag.putInt("z", p.getZ());
                }
                list.add(tag);
            }
            if (!list.isEmpty()) {
                out.put(entry.getKey(), list);
            }
        }
        return out;
    }

    private static void writeAbsoluteLabels(ItemStack disk, CompoundTag absLabels) {
        if (absLabels.isEmpty()) {
            ReflectiveBridge.invokeStatic(
                CLS_LABEL_HOLDER, "clear", new Class<?>[]{ItemStack.class}, disk
            );
            return;
        }
        Object holder = ReflectiveBridge.invokeStatic(CLS_LABEL_HOLDER, "empty", new Class<?>[0]).orElse(null);
        if (holder == null) {
            return;
        }
        for (String label : absLabels.getAllKeys()) {
            ListTag list = absLabels.getList(label, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag p = list.getCompound(i);
                BlockPos pos = new BlockPos(p.getInt("x"), p.getInt("y"), p.getInt("z"));
                ReflectiveBridge.invoke(
                    holder, "add", new Class<?>[]{String.class, BlockPos.class}, label, pos
                );
            }
        }
        ReflectiveBridge.invoke(holder, "save", new Class<?>[]{ItemStack.class}, disk);
    }

    @Nullable
    private static String readTransparencyProperty(BlockState state) {
        Object propObj = ReflectiveBridge.getStaticField(CLS_FACADE_TRANSPARENCY, "FACADE_TRANSPARENCY_PROPERTY").orElse(null);
        if (propObj instanceof Property<?> prop && state.hasProperty(prop)) {
            Comparable<?> val = state.getValue(prop);
            return val instanceof Enum<?> e ? e.name() : String.valueOf(val);
        }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState applyTransparencyProperty(BlockState state, String transparencyName) {
        Object propObj = ReflectiveBridge.getStaticField(CLS_FACADE_TRANSPARENCY, "FACADE_TRANSPARENCY_PROPERTY").orElse(null);
        Class<?> enumCls = ReflectiveBridge.findClass(CLS_FACADE_TRANSPARENCY).orElse(null);
        if (propObj instanceof Property prop && enumCls != null && state.hasProperty(prop)) {
            Object constant = ReflectiveBridge.findEnumConstant(enumCls, transparencyName).orElse(null);
            if (constant instanceof Comparable c) {
                return state.setValue(prop, c);
            }
        }
        return state;
    }

    private static BlockState readBlockStateFromFacadeTag(CompoundTag dataTag, Level level) {
        CompoundTag bsTag = dataTag.getCompound("sfm:facade").getCompound("block_state");
        HolderGetter<Block> getter = level.holderLookup(Registries.BLOCK);
        return NbtUtils.readBlockState(getter, bsTag);
    }
}
