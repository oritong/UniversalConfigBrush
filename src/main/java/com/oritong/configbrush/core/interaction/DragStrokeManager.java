package com.oritong.configbrush.core.interaction;

import com.oritong.configbrush.core.undo.UndoService;
import com.oritong.configbrush.core.undo.UndoSnapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Accumulates drag-paint mutations per player so an entire drag stroke commits as
 * a single {@link com.oritong.configbrush.core.undo.WorldBatchUndo} entry.
 */
public final class DragStrokeManager {
    private static final DragStrokeManager INSTANCE = new DragStrokeManager();

    public record ProcessedTarget(BlockPos pos, @Nullable Object subTargetKey) {
        public ProcessedTarget {
            pos = pos.immutable();
        }
    }

    public static final class ActiveStroke {
        public final long strokeId;
        public final InteractionHand hand;
        public final List<UndoSnapshot> snapshots = new ArrayList<>();
        public final Set<ProcessedTarget> processed = new HashSet<>();
        public int comboCount = 0;
        public long lastBatchGameTime = Long.MIN_VALUE;

        ActiveStroke(long strokeId, InteractionHand hand) {
            this.strokeId = strokeId;
            this.hand = hand;
        }
    }

    private final Map<UUID, ActiveStroke> activeStrokes = new ConcurrentHashMap<>();

    private DragStrokeManager() {
    }

    public static DragStrokeManager get() {
        return INSTANCE;
    }

    public ActiveStroke beginOrGet(ServerPlayer player, ServerLevel level, long strokeId, InteractionHand hand) {
        UUID playerId = player.getUUID();
        ActiveStroke existing = activeStrokes.get(playerId);
        if (existing != null && existing.strokeId == strokeId) {
            return existing;
        }
        if (existing != null && !existing.snapshots.isEmpty()) {
            UndoService.pushWorldBatch(player, level, "drag_paint", existing.snapshots);
        }
        ActiveStroke created = new ActiveStroke(strokeId, hand);
        activeStrokes.put(playerId, created);
        return created;
    }

    public void finishStroke(ServerPlayer player, ServerLevel level, long strokeId) {
        UUID playerId = player.getUUID();
        ActiveStroke existing = activeStrokes.get(playerId);
        if (existing == null || existing.strokeId != strokeId) {
            return;
        }
        activeStrokes.remove(playerId);
        if (!existing.snapshots.isEmpty()) {
            UndoService.pushWorldBatch(player, level, "drag_paint", existing.snapshots);
        }
    }

    public void removePlayer(UUID playerId) {
        if (playerId != null) {
            activeStrokes.remove(playerId);
        }
    }

    public void clearAll() {
        activeStrokes.clear();
    }
}
