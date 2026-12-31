package com.oritong.configbrush.core.interaction;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.api.BrushSoundCue;
import com.oritong.configbrush.api.CompatibilityStatus;
import com.oritong.configbrush.api.ConfigAdapterRegistry;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import com.oritong.configbrush.core.config.ConfigBrushServerConfig;
import com.oritong.configbrush.core.security.BrushPermissionGuard;
import com.oritong.configbrush.core.transaction.ConsumableTransaction;
import com.oritong.configbrush.core.undo.UndoService;
import com.oritong.configbrush.core.undo.UndoSnapshot;
import com.oritong.configbrush.network.BrushNetwork;
import com.oritong.configbrush.network.C2SBoxApplyPacket;
import com.oritong.configbrush.network.C2SBrushActionPacket;
import com.oritong.configbrush.network.C2SDragPaintPacket;
import com.oritong.configbrush.network.C2SUndoPacket;
import com.oritong.configbrush.network.S2CBrushFeedbackPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Server-authoritative orchestration service for brush capture, single/drag/box application,
 * preset/mode state mutations, and unified undo execution.
 */
public final class BrushInteractionService implements BrushNetwork.ServerPacketHandlers {
    private static final BrushInteractionService INSTANCE = new BrushInteractionService();

    private BrushInteractionService() {
    }

    public static BrushInteractionService get() {
        return INSTANCE;
    }

    public void captureBlock(ServerPlayer player, InteractionHand hand, BlockPos pos, Direction face) {
        captureBlock(player, hand, pos, face, null);
    }

    public void captureBlock(
        ServerPlayer player,
        InteractionHand hand,
        BlockPos pos,
        Direction face,
        @Nullable Vec3 hitLocation
    ) {
        ItemStack stack = player.getItemInHand(hand);
        if (!BrushItemAccess.isBrush(stack)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (!BrushPermissionGuard.canCapture(player, level, pos)) {
            sendFeedback(player, S2CBrushFeedbackPacket.singleBlock(
                BrushSoundCue.FAILED, 0, pos, CompatibilityStatus.REJECTED_NO_PERMISSION,
                "message.config_brush.no_permission"
            ));
            return;
        }

        BrushContext ctx = BrushContext.of(level, pos, player, face, hitLocation);
        Optional<IConfigAdapter> adapterOpt = ConfigAdapterRegistry.get()
            .findAdapter(ctx, ConfigBrushServerConfig::isAdapterDisabled);
        if (adapterOpt.isEmpty()) {
            sendFeedback(player, S2CBrushFeedbackPacket.singleBlock(
                BrushSoundCue.FAILED, 0, pos, CompatibilityStatus.INCOMPATIBLE,
                "message.config_brush.capture_unsupported"
            ));
            return;
        }

        IConfigAdapter adapter = adapterOpt.get();
        Optional<BrushConfigData> capturedOpt;
        try {
            capturedOpt = adapter.capture(ctx);
        } catch (Throwable ignored) {
            capturedOpt = Optional.empty();
        }
        if (capturedOpt.isEmpty() || !capturedOpt.get().hasEffectiveConfig()) {
            sendFeedback(player, S2CBrushFeedbackPacket.singleBlock(
                BrushSoundCue.FAILED, 0, pos, CompatibilityStatus.INCOMPATIBLE,
                "message.config_brush.capture_unsupported"
            ));
            return;
        }

        BrushConfigData captured = ensureSourceFacing(capturedOpt.get(), ctx);
        // Never overwrite the 8 preset slots on capture.
        BrushComponents.update(stack, current -> current
            .withActiveConfig(Optional.of(captured))
            .withBoxAnchorPos(Optional.empty()));

        AABB customBox = resolveFirstPreviewBox(adapter, ctx);
        String label = formatLabel(captured);
        sendFeedback(player, S2CBrushFeedbackPacket.singleBlock(
            BrushSoundCue.CAPTURE, 0, pos, CompatibilityStatus.COMPATIBLE, customBox,
            "message.config_brush.captured", label
        ));
    }

    public void clearActiveConfig(ServerPlayer player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!BrushItemAccess.isBrush(stack)) {
            return;
        }
        BrushStorageComponent current = BrushComponents.get(stack);
        if (!current.hasActiveConfig()) {
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.SKIP_NO_CHANGE,
                "message.config_brush.empty_config"
            ));
            return;
        }
        UndoService.pushBrushState(player, hand, current, "clear_active");
        // Never delete the 8 preset slots.
        BrushComponents.set(stack, current.clearActiveConfig());
        sendFeedback(player, S2CBrushFeedbackPacket.simple(
            BrushSoundCue.CLEAR_ACTIVE,
            "message.config_brush.cleared"
        ));
    }

    public void applySingle(ServerPlayer player, InteractionHand hand, BlockPos pos, Direction face) {
        applySingle(player, hand, pos, face, null);
    }

    public void applySingle(
        ServerPlayer player,
        InteractionHand hand,
        BlockPos pos,
        Direction face,
        @Nullable Vec3 hitLocation
    ) {
        ItemStack stack = player.getItemInHand(hand);
        if (!BrushItemAccess.isBrush(stack)) {
            return;
        }
        BrushStorageComponent storage = BrushComponents.get(stack);
        if (storage.activeConfig().isEmpty()) {
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.FAILED,
                "message.config_brush.empty_config"
            ));
            return;
        }

        ServerLevel level = player.serverLevel();
        if (!BrushPermissionGuard.canApplySingleOrDrag(player, level, pos)) {
            sendFeedback(player, S2CBrushFeedbackPacket.singleBlock(
                BrushSoundCue.FAILED, 0, pos, CompatibilityStatus.REJECTED_NO_PERMISSION,
                "message.config_brush.no_permission"
            ));
            return;
        }

        SingleApplyOutcome outcome = applyToTarget(
            player, level, storage, storage.activeConfig().get(), pos, face, hitLocation
        );
        if (outcome.snapshot() != null) {
            UndoService.pushWorldBatch(player, level, "apply_single", List.of(outcome.snapshot()));
        }

        BrushSoundCue cue = switch (outcome.status()) {
            case COMPATIBLE -> BrushSoundCue.APPLY_SINGLE;
            case PARTIAL_MISSING_ITEM -> BrushSoundCue.MISSING_CONSUMABLE;
            case NO_CHANGE -> BrushSoundCue.SKIP_NO_CHANGE;
            case INCOMPATIBLE, REJECTED_NO_PERMISSION -> BrushSoundCue.FAILED;
        };
        String messageKey = switch (outcome.status()) {
            case COMPATIBLE -> "message.config_brush.applied_single";
            case PARTIAL_MISSING_ITEM -> "message.config_brush.applied_partial";
            case NO_CHANGE -> "message.config_brush.no_change";
            case INCOMPATIBLE -> "message.config_brush.incompatible";
            case REJECTED_NO_PERMISSION -> "message.config_brush.no_permission";
        };
        String[] args = switch (outcome.status()) {
            case COMPATIBLE -> new String[]{formatLabel(storage.activeConfig().get())};
            case PARTIAL_MISSING_ITEM -> new String[]{"1"};
            default -> new String[0];
        };
        sendFeedback(player, S2CBrushFeedbackPacket.singleBlock(
            cue, 0, pos, outcome.status(), outcome.highlightBox(), messageKey, args
        ));
    }

    public void handleBoxAnchorClick(ServerPlayer player, InteractionHand hand, BlockPos pos, Direction face) {
        ItemStack stack = player.getItemInHand(hand);
        if (!BrushItemAccess.isBrush(stack)) {
            return;
        }
        BrushStorageComponent storage = BrushComponents.get(stack);
        if (storage.activeConfig().isEmpty()) {
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.FAILED,
                "message.config_brush.empty_config"
            ));
            return;
        }
        if (storage.boxAnchorPos().isEmpty()) {
            BrushComponents.set(stack, storage.withBoxAnchorPos(Optional.of(pos)));
            sendFeedback(player, S2CBrushFeedbackPacket.singleBlock(
                BrushSoundCue.BOX_ANCHOR_SET, 0, pos, CompatibilityStatus.COMPATIBLE,
                "message.config_brush.box_anchor_set",
                String.valueOf(pos.getX()), String.valueOf(pos.getY()), String.valueOf(pos.getZ())
            ));
            return;
        }
        BlockPos anchorA = storage.boxAnchorPos().get();
        BrushComponents.set(stack, storage.withBoxAnchorPos(Optional.empty()));
        handleBoxApply(player, new C2SBoxApplyPacket(hand, anchorA, pos, face));
    }

    public void cancelBoxAnchor(ServerPlayer player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!BrushItemAccess.isBrush(stack)) {
            return;
        }
        BrushStorageComponent storage = BrushComponents.get(stack);
        if (storage.boxAnchorPos().isPresent()) {
            BrushComponents.set(stack, storage.withBoxAnchorPos(Optional.empty()));
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.BOX_ANCHOR_CANCEL,
                "message.config_brush.box_anchor_cancelled"
            ));
        }
    }

    @Override
    public void handleBrushAction(ServerPlayer player, C2SBrushActionPacket packet) {
        InteractionHand hand = packet.hand();
        ItemStack stack = player.getItemInHand(hand);
        if (!BrushItemAccess.isBrush(stack)) {
            return;
        }
        BrushStorageComponent current = BrushComponents.get(stack);
        int slot = BrushStorageComponent.normalizeSlot(packet.slotIndex());

        switch (packet.action()) {
            case CYCLE_MODE -> {
                BrushStorageComponent next = current.withNextMode();
                BrushComponents.set(stack, next);
                sendFeedback(player, S2CBrushFeedbackPacket.simple(
                    BrushSoundCue.MODE_SWITCH,
                    "message.config_brush.mode_changed",
                    next.mode().getSerializedName()
                ));
            }
            case SCROLL_PRESET_NEXT -> loadPreset(player, stack, current, current.selectedPresetIndex() + 1);
            case SCROLL_PRESET_PREV -> loadPreset(player, stack, current, current.selectedPresetIndex() - 1);
            case SELECT_PRESET -> loadPreset(player, stack, current, slot);
            case SAVE_PRESET -> {
                if (current.activeConfig().isEmpty()) {
                    sendFeedback(player, S2CBrushFeedbackPacket.simple(
                        BrushSoundCue.FAILED,
                        "message.config_brush.preset_save_empty"
                    ));
                    return;
                }
                UndoService.pushBrushState(player, hand, current, "save_preset_" + slot);
                BrushStorageComponent next = current.saveActiveToPreset(slot);
                BrushComponents.set(stack, next);
                player.inventoryMenu.broadcastChanges();
                sendFeedback(player, S2CBrushFeedbackPacket.simple(
                    BrushSoundCue.PRESET_SAVE,
                    "message.config_brush.preset_saved",
                    String.valueOf(slot + 1),
                    formatLabel(current.activeConfig().get())
                ));
            }
            case DELETE_PRESET -> {
                if (current.presetAt(slot).isPresent()) {
                    UndoService.pushBrushState(player, hand, current, "delete_preset_" + slot);
                }
                BrushStorageComponent next = current.deletePreset(slot);
                BrushComponents.set(stack, next);
                player.inventoryMenu.broadcastChanges();
                sendFeedback(player, S2CBrushFeedbackPacket.simple(
                    BrushSoundCue.PRESET_DELETE,
                    "message.config_brush.preset_deleted",
                    String.valueOf(slot + 1)
                ));
            }
            case CLEAR_ACTIVE -> clearActiveConfig(player, hand);
            case CANCEL_BOX_ANCHOR -> cancelBoxAnchor(player, hand);
            case TOGGLE_CONSUMABLES -> {
                BrushStorageComponent next = current.withApplyConsumables(!current.applyConsumables());
                BrushComponents.set(stack, next);
                sendFeedback(player, S2CBrushFeedbackPacket.simple(
                    BrushSoundCue.MODE_SWITCH,
                    "message.config_brush.consumables_toggled",
                    next.applyConsumables() ? "ON" : "OFF"
                ));
            }
            case TOGGLE_RELATIVE_FACING -> {
                BrushStorageComponent next = current.withRelativeFacing(!current.relativeFacing());
                BrushComponents.set(stack, next);
                sendFeedback(player, S2CBrushFeedbackPacket.simple(
                    BrushSoundCue.MODE_SWITCH,
                    "message.config_brush.relative_facing_toggled",
                    next.relativeFacing() ? "ON" : "OFF"
                ));
            }
        }
    }

    private void loadPreset(ServerPlayer player, ItemStack stack, BrushStorageComponent current, int rawSlot) {
        int slot = BrushStorageComponent.normalizeSlot(rawSlot);
        BrushStorageComponent next = current.loadPresetToActive(slot);
        BrushComponents.set(stack, next);
        player.inventoryMenu.broadcastChanges();
        if (next.hasActiveConfig()) {
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.PRESET_SWITCH,
                "message.config_brush.preset_loaded",
                String.valueOf(slot + 1),
                formatLabel(next.activeConfig().get())
            ));
        } else {
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.PRESET_SWITCH,
                "message.config_brush.preset_loaded_empty",
                String.valueOf(slot + 1)
            ));
        }
    }

    @Override
    public void handleDragPaint(ServerPlayer player, C2SDragPaintPacket packet) {
        ServerLevel level = player.serverLevel();
        ItemStack stack = player.getItemInHand(packet.hand());
        if (!BrushItemAccess.isBrush(stack)) {
            DragStrokeManager.get().finishStroke(player, level, packet.strokeId());
            return;
        }
        BrushStorageComponent storage = BrushComponents.get(stack);
        if (storage.activeConfig().isEmpty()) {
            DragStrokeManager.get().finishStroke(player, level, packet.strokeId());
            if (packet.finishStroke()) {
                sendFeedback(player, S2CBrushFeedbackPacket.simple(
                    BrushSoundCue.FAILED,
                    "message.config_brush.empty_config"
                ));
            }
            return;
        }

        DragStrokeManager.ActiveStroke stroke = DragStrokeManager.get()
            .beginOrGet(player, level, packet.strokeId(), packet.hand());

        long now = level.getGameTime();
        int cooldown = ConfigBrushServerConfig.dragPaintTickCooldown();
        // Allow 1-tick network jitter and never silently drop the final targets of a finishing stroke.
        int effectiveCooldown = Math.max(0, cooldown - 1);
        boolean withinCooldown = !packet.finishStroke()
            && stroke.lastBatchGameTime != Long.MIN_VALUE
            && now >= stroke.lastBatchGameTime
            && (now - stroke.lastBatchGameTime) < effectiveCooldown;

        List<S2CBrushFeedbackPacket.HighlightEntry> highlights = new ArrayList<>();
        int appliedCount = 0;
        boolean hadPartial = false;
        boolean hadNoChange = false;
        boolean hadDenied = false;

        if (!withinCooldown && !packet.targets().isEmpty()) {
            BrushConfigData activeData = storage.activeConfig().get();
            stroke.lastBatchGameTime = now;

            for (C2SDragPaintPacket.Target target : packet.targets()) {
                BlockPos pos = target.pos();
                Object subKey = resolveSubTargetKey(level, player, pos, target.face(), target.hitLocation());
                if (!stroke.processed.add(new DragStrokeManager.ProcessedTarget(pos, subKey))) {
                    continue;
                }
                if (!BrushPermissionGuard.canApplySingleOrDrag(player, level, pos)) {
                    hadDenied = true;
                    highlights.add(new S2CBrushFeedbackPacket.HighlightEntry(
                        pos, CompatibilityStatus.REJECTED_NO_PERMISSION, S2CBrushFeedbackPacket.DEFAULT_HIGHLIGHT_TICKS
                    ));
                    continue;
                }
                SingleApplyOutcome outcome = applyToTarget(
                    player, level, storage, activeData, pos, target.face(), target.hitLocation()
                );
                highlights.add(new S2CBrushFeedbackPacket.HighlightEntry(
                    pos, outcome.status(), S2CBrushFeedbackPacket.DEFAULT_HIGHLIGHT_TICKS, outcome.highlightBox()
                ));
                if (outcome.snapshot() != null) {
                    stroke.snapshots.add(outcome.snapshot());
                    stroke.comboCount++;
                    appliedCount++;
                }
                if (outcome.status() == CompatibilityStatus.PARTIAL_MISSING_ITEM) {
                    hadPartial = true;
                } else if (outcome.status() == CompatibilityStatus.NO_CHANGE) {
                    hadNoChange = true;
                } else if (outcome.status() == CompatibilityStatus.REJECTED_NO_PERMISSION) {
                    hadDenied = true;
                }
            }
        }

        if (packet.finishStroke()) {
            DragStrokeManager.get().finishStroke(player, level, packet.strokeId());
        }

        if (!highlights.isEmpty()) {
            BrushSoundCue cue;
            String key;
            if (appliedCount > 0 && hadPartial) {
                cue = BrushSoundCue.MISSING_CONSUMABLE;
                key = "message.config_brush.applied_partial";
            } else if (appliedCount > 0) {
                cue = BrushSoundCue.APPLY_DRAG;
                key = "message.config_brush.applied_batch";
            } else if (hadDenied) {
                cue = BrushSoundCue.FAILED;
                key = "message.config_brush.no_permission";
            } else if (hadNoChange) {
                cue = BrushSoundCue.SKIP_NO_CHANGE;
                key = "message.config_brush.no_change";
            } else {
                cue = BrushSoundCue.FAILED;
                key = "message.config_brush.incompatible";
            }
            sendFeedback(player, new S2CBrushFeedbackPacket(
                cue,
                stroke.comboCount,
                highlights,
                key,
                appliedCount > 0 ? List.of(String.valueOf(appliedCount)) : List.of()
            ));
        }
    }

    @Override
    public void handleBoxApply(ServerPlayer player, C2SBoxApplyPacket packet) {
        ItemStack stack = player.getItemInHand(packet.hand());
        if (!BrushItemAccess.isBrush(stack)) {
            return;
        }
        BrushStorageComponent storage = BrushComponents.get(stack);
        if (storage.activeConfig().isEmpty()) {
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.FAILED,
                "message.config_brush.empty_config"
            ));
            return;
        }
        ServerLevel level = player.serverLevel();
        BlockPos a = packet.anchorA();
        BlockPos b = packet.anchorB();

        int sizeX = Math.abs(a.getX() - b.getX()) + 1;
        int sizeY = Math.abs(a.getY() - b.getY()) + 1;
        int sizeZ = Math.abs(a.getZ() - b.getZ()) + 1;
        long volume = (long) sizeX * sizeY * sizeZ;
        int maxSide = ConfigBrushServerConfig.maxBoxSideLength();
        int maxCount = ConfigBrushServerConfig.maxBatchBlockCount();
        if (sizeX > maxSide || sizeY > maxSide || sizeZ > maxSide || volume > maxCount) {
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.FAILED,
                "message.config_brush.box_too_large",
                String.valueOf(maxSide),
                String.valueOf(maxCount)
            ));
            return;
        }
        if (!BrushPermissionGuard.canUseBoxBounds(player, level, a, b)) {
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.FAILED,
                "message.config_brush.no_permission"
            ));
            return;
        }

        BrushConfigData activeData = storage.activeConfig().get();
        List<UndoSnapshot> snapshots = new ArrayList<>();
        List<S2CBrushFeedbackPacket.HighlightEntry> highlights = new ArrayList<>();
        boolean hadPartial = false;
        int maxHighlights = 128;

        for (BlockPos pos : BlockPos.betweenClosed(a, b)) {
            BlockPos immutable = pos.immutable();
            if (!BrushPermissionGuard.canApplyBoxBlock(player, level, immutable)) {
                continue;
            }
            SingleApplyOutcome outcome = applyToTarget(
                player, level, storage, activeData, immutable, packet.clickedFace(), null
            );
            if (outcome.snapshot() != null) {
                snapshots.add(outcome.snapshot());
                if (highlights.size() < maxHighlights) {
                    highlights.add(new S2CBrushFeedbackPacket.HighlightEntry(
                        immutable, outcome.status(), S2CBrushFeedbackPacket.DEFAULT_HIGHLIGHT_TICKS, outcome.highlightBox()
                    ));
                }
            }
            if (outcome.status() == CompatibilityStatus.PARTIAL_MISSING_ITEM) {
                hadPartial = true;
            }
        }

        if (!snapshots.isEmpty()) {
            UndoService.pushWorldBatch(player, level, "box_apply", snapshots);
            BrushSoundCue cue = hadPartial ? BrushSoundCue.MISSING_CONSUMABLE : BrushSoundCue.APPLY_BOX;
            String key = hadPartial ? "message.config_brush.applied_partial" : "message.config_brush.applied_batch";
            sendFeedback(player, new S2CBrushFeedbackPacket(
                cue,
                0,
                highlights,
                key,
                List.of(String.valueOf(snapshots.size()))
            ));
        } else {
            sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.SKIP_NO_CHANGE,
                "message.config_brush.no_change"
            ));
        }
    }

    @Override
    public void handleUndo(ServerPlayer player, C2SUndoPacket packet) {
        UndoService.UndoResult result = UndoService.undoLatest(player, packet.hand());
        switch (result.outcome()) {
            case EMPTY -> sendFeedback(player, S2CBrushFeedbackPacket.simple(
                BrushSoundCue.SKIP_NO_CHANGE,
                "message.config_brush.undo_empty"
            ));
            case SUCCESS -> {
                List<S2CBrushFeedbackPacket.HighlightEntry> highlights = toUndoHighlights(result.restoredPositions());
                sendFeedback(player, new S2CBrushFeedbackPacket(
                    BrushSoundCue.UNDO,
                    0,
                    highlights,
                    "message.config_brush.undo_success",
                    List.of(String.valueOf(result.restoredCount()), String.valueOf(result.refundedItems()))
                ));
            }
            case PARTIAL, SKIPPED -> {
                List<S2CBrushFeedbackPacket.HighlightEntry> highlights = toUndoHighlights(result.restoredPositions());
                sendFeedback(player, new S2CBrushFeedbackPacket(
                    result.restoredCount() > 0 ? BrushSoundCue.UNDO : BrushSoundCue.FAILED,
                    0,
                    highlights,
                    "message.config_brush.undo_partial",
                    List.of(String.valueOf(result.restoredCount()), String.valueOf(result.skippedCount()))
                ));
            }
        }
    }

    private List<S2CBrushFeedbackPacket.HighlightEntry> toUndoHighlights(List<BlockPos> positions) {
        int limit = Math.min(positions.size(), 128);
        List<S2CBrushFeedbackPacket.HighlightEntry> highlights = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            highlights.add(new S2CBrushFeedbackPacket.HighlightEntry(
                positions.get(i), CompatibilityStatus.COMPATIBLE, S2CBrushFeedbackPacket.DEFAULT_HIGHLIGHT_TICKS
            ));
        }
        return highlights;
    }

    private SingleApplyOutcome applyToTarget(
        ServerPlayer player,
        ServerLevel level,
        BrushStorageComponent storage,
        BrushConfigData data,
        BlockPos pos,
        Direction clickedFace,
        @Nullable Vec3 hitLocation
    ) {
        BrushContext baseCtx = BrushContext.of(level, pos, player, clickedFace, hitLocation);
        Direction sourceFacing = extractSourceFacing(data);
        BrushContext ctx = sourceFacing == null ? baseCtx : baseCtx.withSourceFacing(sourceFacing);

        boolean creative = player.getAbilities().instabuild;
        boolean allowConsumables = storage.applyConsumables() && ConfigBrushServerConfig.allowConsumableAutoInsert();
        ApplyOptions options = ApplyOptions.of(allowConsumables, storage.relativeFacing(), creative, clickedFace);

        ConsumableTransaction tx = ConsumableTransaction.forPlayer(player, creative, false);
        ConfigAdapterRegistry.DispatchApplyResult dispatch = ConfigAdapterRegistry.get().dispatchApply(
            ctx, data, options, tx, ConfigBrushServerConfig::isAdapterDisabled
        );
        ApplyResult result = dispatch.result();
        AABB highlightBox = dispatch.adapter() == null ? null : resolveFirstPreviewBox(dispatch.adapter(), ctx);

        if (!result.modified() || dispatch.adapter() == null) {
            tx.rollback();
            return new SingleApplyOutcome(result.status(), null, highlightBox);
        }
        tx.commit();

        ResourceLocation currentBlockId = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
        UndoSnapshot snapshot = new UndoSnapshot(
            pos.immutable(),
            currentBlockId,
            dispatch.adapter().id(),
            result.previousSnapshot(),
            result.consumedDeltas().isEmpty() ? tx.recordedDeltas() : result.consumedDeltas(),
            creative,
            clickedFace,
            hitLocation
        );
        return new SingleApplyOutcome(result.status(), snapshot, highlightBox);
    }

    private static @Nullable Object resolveSubTargetKey(
        ServerLevel level,
        ServerPlayer player,
        BlockPos pos,
        Direction face,
        @Nullable Vec3 hitLocation
    ) {
        BrushContext ctx = BrushContext.of(level, pos, player, face, hitLocation);
        Optional<IConfigAdapter> adapterOpt = ConfigAdapterRegistry.get()
            .findAdapter(ctx, ConfigBrushServerConfig::isAdapterDisabled);
        if (adapterOpt.isEmpty()) {
            return null;
        }
        try {
            return adapterOpt.get().previewTargetKey(ctx);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static @Nullable AABB resolveFirstPreviewBox(IConfigAdapter adapter, BrushContext ctx) {
        try {
            List<AABB> boxes = adapter.getPreviewBoxes(ctx);
            return boxes != null && !boxes.isEmpty() ? boxes.get(0) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static BrushConfigData ensureSourceFacing(BrushConfigData data, BrushContext ctx) {
        CompoundTag payload = data.virtualPayload();
        if (payload.contains("source_facing", Tag.TAG_STRING)) {
            return data;
        }
        Optional<Direction> facing = ctx.targetHorizontalFacing();
        if (facing.isEmpty()) {
            return data;
        }
        payload.putString("source_facing", facing.get().getSerializedName());
        return new BrushConfigData(
            data.schemaVersion(),
            data.adapterId(),
            data.sourceBlockId(),
            data.displayLabel(),
            payload,
            data.consumables(),
            data.previewSummary()
        );
    }

    private static String formatLabel(BrushConfigData data) {
        return data.displayLabel().isEmpty() ? data.sourceBlockId().toString() : data.displayLabel();
    }

    private static @Nullable Direction extractSourceFacing(BrushConfigData data) {
        CompoundTag payload = data.virtualPayload();
        if (payload.contains("source_facing", Tag.TAG_STRING)) {
            return Direction.byName(payload.getString("source_facing"));
        }
        return null;
    }

    private static void sendFeedback(ServerPlayer player, S2CBrushFeedbackPacket packet) {
        player.inventoryMenu.broadcastChanges();
        BrushNetwork.sendToPlayer(player, packet);
    }

    private record SingleApplyOutcome(
        CompatibilityStatus status,
        @Nullable UndoSnapshot snapshot,
        @Nullable AABB highlightBox
    ) {
    }
}
