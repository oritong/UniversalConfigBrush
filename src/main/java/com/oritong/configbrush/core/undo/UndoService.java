package com.oritong.configbrush.core.undo;

import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.api.ConfigAdapterRegistry;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.config.ConfigBrushServerConfig;
import com.oritong.configbrush.core.security.BrushPermissionGuard;
import com.oritong.configbrush.core.transaction.ItemReturnHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Unified undo executor handling both {@link WorldBatchUndo} and {@link BrushStateUndo}.
 * Refunded items are only taken from stacks physically extracted by
 * {@link IConfigAdapter#extractConsumablesForUndo} (and skipped for creative-mode edits).
 */
public final class UndoService {
    public enum UndoOutcome {
        EMPTY,
        SUCCESS,
        PARTIAL,
        SKIPPED
    }

    public record UndoResult(
        UndoOutcome outcome,
        int restoredCount,
        int skippedCount,
        int refundedItems,
        List<BlockPos> restoredPositions,
        boolean stateRestored
    ) {
        public static UndoResult empty() {
            return new UndoResult(UndoOutcome.EMPTY, 0, 0, 0, List.of(), false);
        }

        public static UndoResult stateRestoredResult() {
            return new UndoResult(UndoOutcome.SUCCESS, 1, 0, 0, List.of(), true);
        }
    }

    /**
     * World operations abstraction allowing unit tests to exercise {@link #executeWorldUndo}
     * with the exact same validation and anti-dupe guarantees as live {@link ServerLevel}s.
     */
    public interface UndoTargetOps {
        ResourceKey<Level> dimension();

        boolean isChunkLoaded(BlockPos pos);

        @Nullable ResourceLocation blockIdAt(BlockPos pos);

        boolean canUndoAt(BlockPos pos, ResourceLocation currentBlockId);

        boolean restoreSnapshot(UndoSnapshot snapshot, Consumer<ItemStack> refundConsumer);
    }

    private UndoService() {
    }

    public static void pushWorldBatch(
        ServerPlayer player,
        ServerLevel level,
        String summary,
        List<UndoSnapshot> snapshots
    ) {
        if (player == null || level == null || snapshots == null || snapshots.isEmpty()) {
            return;
        }
        WorldBatchUndo batch = new WorldBatchUndo(
            UUID.randomUUID(),
            level.dimension(),
            level.getGameTime(),
            summary,
            snapshots
        );
        UndoAttachments.getHistory(player).push(
            batch,
            level.getGameTime(),
            ConfigBrushServerConfig.undoHistorySize(),
            ConfigBrushServerConfig.undoExpireTicks()
        );
    }

    public static void pushBrushState(
        ServerPlayer player,
        InteractionHand hand,
        com.oritong.configbrush.core.component.BrushStorageComponent previousState,
        String summary
    ) {
        if (player == null || hand == null || previousState == null) {
            return;
        }
        long now = player.level().getGameTime();
        BrushStateUndo stateUndo = new BrushStateUndo(
            UUID.randomUUID(),
            now,
            hand,
            previousState,
            summary
        );
        UndoAttachments.getHistory(player).push(
            stateUndo,
            now,
            ConfigBrushServerConfig.undoHistorySize(),
            ConfigBrushServerConfig.undoExpireTicks()
        );
    }

    public static UndoResult undoLatest(ServerPlayer player, InteractionHand requestedHand) {
        PlayerUndoHistory history = UndoAttachments.getHistory(player);
        long now = player.level().getGameTime();
        Optional<UndoEntry> entryOpt = history.popLatestValid(now, ConfigBrushServerConfig.undoExpireTicks());
        if (entryOpt.isEmpty()) {
            return UndoResult.empty();
        }
        UndoEntry entry = entryOpt.get();
        if (entry instanceof BrushStateUndo stateUndo) {
            return executeBrushStateUndo(player, requestedHand, stateUndo);
        }
        if (entry instanceof WorldBatchUndo worldUndo) {
            return executeWorldUndo(
                worldUndo,
                new ServerLevelUndoOps(player, player.serverLevel()),
                stack -> ItemReturnHelper.giveOrDrop(player, stack)
            );
        }
        throw new IllegalStateException("Unsupported undo entry: " + entry.getClass().getName());
    }

    public static UndoResult executeBrushStateUndo(
        ServerPlayer player,
        InteractionHand requestedHand,
        BrushStateUndo stateUndo
    ) {
        ItemStack target = player.getItemInHand(stateUndo.hand());
        if (!BrushItemAccess.isBrush(target)) {
            target = player.getItemInHand(requestedHand);
        }
        if (!BrushItemAccess.isBrush(target)) {
            target = BrushItemAccess.findHeldBrushStack(player);
        }
        if (!BrushItemAccess.isBrush(target)) {
            return new UndoResult(UndoOutcome.SKIPPED, 0, 1, 0, List.of(), false);
        }
        BrushComponents.set(target, stateUndo.previousState());
        return UndoResult.stateRestoredResult();
    }

    public static UndoResult executeWorldUndo(
        WorldBatchUndo batch,
        UndoTargetOps ops,
        Consumer<ItemStack> refundConsumer
    ) {
        Objects.requireNonNull(batch, "batch must not be null");
        Objects.requireNonNull(ops, "ops must not be null");
        Objects.requireNonNull(refundConsumer, "refundConsumer must not be null");

        if (!ops.dimension().equals(batch.dimension())) {
            return new UndoResult(UndoOutcome.SKIPPED, 0, batch.snapshots().size(), 0, List.of(), false);
        }

        int restored = 0;
        int skipped = 0;
        int[] refundedItems = {0};
        List<BlockPos> restoredPositions = new ArrayList<>();

        List<UndoSnapshot> snapshots = batch.snapshots();
        for (int i = snapshots.size() - 1; i >= 0; i--) {
            UndoSnapshot snapshot = snapshots.get(i);
            BlockPos pos = snapshot.pos();
            if (!ops.isChunkLoaded(pos)) {
                skipped++;
                continue;
            }
            ResourceLocation currentBlockId = ops.blockIdAt(pos);
            if (currentBlockId == null || !currentBlockId.equals(snapshot.expectedBlockId())) {
                skipped++;
                continue;
            }
            if (!ops.canUndoAt(pos, currentBlockId)) {
                skipped++;
                continue;
            }

            Consumer<ItemStack> guardedRefund = stack -> {
                if (snapshot.creativeApplied() || stack == null || stack.isEmpty()) {
                    return;
                }
                refundedItems[0] += stack.getCount();
                refundConsumer.accept(stack.copy());
            };

            boolean ok;
            try {
                ok = ops.restoreSnapshot(snapshot, guardedRefund);
            } catch (Throwable ignored) {
                ok = false;
            }
            if (ok) {
                restored++;
                restoredPositions.add(pos.immutable());
            } else {
                skipped++;
            }
        }

        UndoOutcome outcome;
        if (restored == 0 && skipped > 0) {
            outcome = UndoOutcome.SKIPPED;
        } else if (restored > 0 && skipped > 0) {
            outcome = UndoOutcome.PARTIAL;
        } else if (restored > 0) {
            outcome = UndoOutcome.SUCCESS;
        } else {
            outcome = UndoOutcome.EMPTY;
        }
        return new UndoResult(outcome, restored, skipped, refundedItems[0], List.copyOf(restoredPositions), false);
    }

    /**
     * Convenience helper invoking a specific {@link IConfigAdapter#restoreFromUndo} while enforcing
     * the creative-mode refund guard.
     */
    public static boolean restoreWithAdapter(
        BrushContext ctx,
        UndoSnapshot snapshot,
        IConfigAdapter adapter,
        Consumer<ItemStack> refundConsumer
    ) {
        Consumer<ItemStack> guarded = stack -> {
            if (snapshot.creativeApplied() || stack == null || stack.isEmpty()) {
                return;
            }
            refundConsumer.accept(stack.copy());
        };
        return adapter.restoreFromUndo(ctx, snapshot.previousConfig(), snapshot.itemDeltas(), guarded);
    }

    private static final class ServerLevelUndoOps implements UndoTargetOps {
        private final ServerPlayer player;
        private final ServerLevel level;

        private ServerLevelUndoOps(ServerPlayer player, ServerLevel level) {
            this.player = player;
            this.level = level;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return level.dimension();
        }

        @Override
        public boolean isChunkLoaded(BlockPos pos) {
            return level.isLoaded(pos);
        }

        @Override
        public @Nullable ResourceLocation blockIdAt(BlockPos pos) {
            return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
        }

        @Override
        public boolean canUndoAt(BlockPos pos, ResourceLocation currentBlockId) {
            return BrushPermissionGuard.canUndo(player, level, pos);
        }

        @Override
        public boolean restoreSnapshot(UndoSnapshot snapshot, Consumer<ItemStack> refundConsumer) {
            Optional<IConfigAdapter> adapterOpt = ConfigAdapterRegistry.get().getById(snapshot.adapterId());
            if (adapterOpt.isEmpty()) {
                return false;
            }
            BrushContext ctx = BrushContext.of(
                level, snapshot.pos(), player, snapshot.clickedFace(), snapshot.hitLocation()
            );
            return adapterOpt.get().restoreFromUndo(ctx, snapshot.previousConfig(), snapshot.itemDeltas(), refundConsumer);
        }
    }
}
