package com.oritong.configbrush.core.undo;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Undo entry representing one or more block mutations committed together
 * (single click, full drag-paint stroke, or entire 3D box selection).
 */
public record WorldBatchUndo(
    UUID batchId,
    ResourceKey<Level> dimension,
    long createdGameTime,
    String summary,
    List<UndoSnapshot> snapshots
) implements UndoEntry {
    public WorldBatchUndo {
        Objects.requireNonNull(batchId, "batchId must not be null");
        Objects.requireNonNull(dimension, "dimension must not be null");
        summary = summary == null ? "" : summary;
        snapshots = snapshots == null ? List.of() : List.copyOf(snapshots);
    }

    @Override
    public UUID id() {
        return batchId;
    }
}
