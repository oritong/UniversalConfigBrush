package com.oritong.configbrush.core.undo;

import com.oritong.configbrush.core.component.BrushStorageComponent;
import net.minecraft.world.InteractionHand;

import java.util.Objects;
import java.util.UUID;

/**
 * Undo entry representing a previous {@link BrushStorageComponent} state before a destructive
 * brush action (clear active config, overwrite preset, delete preset).
 */
public record BrushStateUndo(
    UUID entryId,
    long createdGameTime,
    InteractionHand hand,
    BrushStorageComponent previousState,
    String summary
) implements UndoEntry {
    public BrushStateUndo {
        Objects.requireNonNull(entryId, "entryId must not be null");
        Objects.requireNonNull(hand, "hand must not be null");
        Objects.requireNonNull(previousState, "previousState must not be null");
        summary = summary == null ? "" : summary;
    }

    @Override
    public UUID id() {
        return entryId;
    }
}
