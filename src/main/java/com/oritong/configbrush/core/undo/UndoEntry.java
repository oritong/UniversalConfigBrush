package com.oritong.configbrush.core.undo;

import java.util.UUID;

/**
 * Unified timeline undo entry permitting both world batch mutations and brush state mutations
 * (cleared active config, saved/deleted presets) in strict LIFO order.
 */
public sealed interface UndoEntry permits WorldBatchUndo, BrushStateUndo {
    UUID id();

    long createdGameTime();

    String summary();
}
