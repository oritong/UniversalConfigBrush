package com.oritong.configbrush.core.undo;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;

/**
 * In-memory bounded undo timeline per player. Never serialized to disk.
 */
public final class PlayerUndoHistory {
    private final Deque<UndoEntry> stack = new ArrayDeque<>();

    public synchronized void push(UndoEntry entry, long nowGameTime, int maxSize, long expireTicks) {
        Objects.requireNonNull(entry, "entry must not be null");
        pruneExpiredLocked(nowGameTime, expireTicks);
        if (maxSize <= 0) {
            stack.clear();
            return;
        }
        while (stack.size() >= maxSize) {
            stack.removeFirst();
        }
        stack.addLast(entry);
    }

    public synchronized Optional<UndoEntry> popLatestValid(long nowGameTime, long expireTicks) {
        pruneExpiredLocked(nowGameTime, expireTicks);
        if (stack.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(stack.removeLast());
    }

    public synchronized int size() {
        return stack.size();
    }

    public synchronized void clear() {
        stack.clear();
    }

    private void pruneExpiredLocked(long nowGameTime, long expireTicks) {
        if (expireTicks <= 0) {
            return;
        }
        stack.removeIf(entry -> nowGameTime > entry.createdGameTime()
            && (nowGameTime - entry.createdGameTime()) > expireTicks);
    }
}
