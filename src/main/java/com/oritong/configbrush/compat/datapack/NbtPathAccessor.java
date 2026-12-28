package com.oritong.configbrush.compat.datapack;

import com.oritong.configbrush.api.WhitelistRuleSpec;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import java.util.Optional;

/**
 * Safe nested dot-path ({@code a.b.c}) reader/writer for {@link CompoundTag} guarded by
 * {@link WhitelistSecurityValidator}.
 */
public final class NbtPathAccessor {
    private NbtPathAccessor() {
    }

    public static Optional<Tag> readPath(CompoundTag root, String path) {
        if (root == null || !WhitelistSecurityValidator.validatePath(path).valid()) {
            return Optional.empty();
        }
        String[] segments = path.split("\\.");
        Tag current = root;
        for (String segment : segments) {
            if (!(current instanceof CompoundTag compound) || !compound.contains(segment)) {
                return Optional.empty();
            }
            current = compound.get(segment);
            if (current == null) {
                return Optional.empty();
            }
        }
        return Optional.of(current.copy());
    }

    public static boolean writePath(CompoundTag root, String path, Tag value) {
        if (root == null || value == null || !WhitelistSecurityValidator.validatePath(path).valid()) {
            return false;
        }
        String[] segments = path.split("\\.");
        CompoundTag current = root;
        for (int i = 0; i < segments.length - 1; i++) {
            String segment = segments[i];
            if (current.contains(segment)) {
                Tag next = current.get(segment);
                if (!(next instanceof CompoundTag nextCompound)) {
                    return false;
                }
                current = nextCompound;
            } else {
                CompoundTag created = new CompoundTag();
                current.put(segment, created);
                current = created;
            }
        }
        current.put(segments[segments.length - 1], value.copy());
        return true;
    }

    /**
     * Extracts ONLY whitelisted paths from {@code source}, sanitizing every value against
     * {@code rule.stripItemCounts()} and {@code rule.maxCollectionSize()}.
     *
     * @throws IllegalArgumentException if any extracted collection exceeds {@code rule.maxCollectionSize()}.
     */
    public static CompoundTag extractWhitelisted(CompoundTag source, WhitelistRuleSpec rule) {
        CompoundTag result = new CompoundTag();
        if (source == null || rule == null) {
            return result;
        }
        for (String path : rule.allowedNbtPaths()) {
            if (!WhitelistSecurityValidator.validatePath(path).valid()) {
                continue;
            }
            Optional<Tag> valueOpt = readPath(source, path);
            if (valueOpt.isPresent()) {
                Tag sanitized = WhitelistSecurityValidator.sanitizeTag(
                    valueOpt.get(),
                    rule.stripItemCounts(),
                    rule.maxCollectionSize()
                );
                writePath(result, path, sanitized);
            }
        }
        return result;
    }

    /**
     * Overlays ONLY whitelisted paths present in {@code capturedSubset} onto {@code target}.
     * Every incoming value is re-validated and re-sanitized before writing.
     *
     * @return number of whitelisted paths whose value actually changed.
     * @throws IllegalArgumentException if any incoming collection exceeds {@code rule.maxCollectionSize()}.
     */
    public static int overlayWhitelisted(CompoundTag target, CompoundTag capturedSubset, WhitelistRuleSpec rule) {
        if (target == null || capturedSubset == null || rule == null) {
            return 0;
        }
        int changed = 0;
        for (String path : rule.allowedNbtPaths()) {
            if (!WhitelistSecurityValidator.validatePath(path).valid()) {
                continue;
            }
            Optional<Tag> incomingOpt = readPath(capturedSubset, path);
            if (incomingOpt.isEmpty()) {
                continue;
            }
            Tag sanitized = WhitelistSecurityValidator.sanitizeTag(
                incomingOpt.get(),
                rule.stripItemCounts(),
                rule.maxCollectionSize()
            );
            Optional<Tag> existingOpt = readPath(target, path);
            if (existingOpt.isPresent() && existingOpt.get().equals(sanitized)) {
                continue;
            }
            if (writePath(target, path, sanitized)) {
                changed++;
            }
        }
        return changed;
    }
}
