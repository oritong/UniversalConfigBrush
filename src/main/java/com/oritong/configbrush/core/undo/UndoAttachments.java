package com.oritong.configbrush.core.undo;

import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Strictly in-memory {@link PlayerUndoHistory} store keyed by player UUID.
 * Cleared on player logout so undo history never pollutes save files.
 */
public final class UndoAttachments {
    private static final Map<UUID, PlayerUndoHistory> HISTORIES = new ConcurrentHashMap<>();

    private UndoAttachments() {
    }

    public static void register() {
        // Pure in-memory map on Forge 1.20.1 (no capability serialization).
    }

    public static PlayerUndoHistory getHistory(Player player) {
        return HISTORIES.computeIfAbsent(player.getUUID(), id -> new PlayerUndoHistory());
    }

    public static void clear(Player player) {
        if (player != null) {
            PlayerUndoHistory history = HISTORIES.remove(player.getUUID());
            if (history != null) {
                history.clear();
            }
        }
    }
}
