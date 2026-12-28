package com.oritong.configbrush.compat.datapack;

import com.oritong.configbrush.api.WhitelistRuleSpec;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Security validator for datapack JSON whitelist rules and NBT payloads.
 * Blocks inventory/energy/fluid/capability keys, rejects wildcards and oversized collections,
 * and strips item stack counts to 1 for ghost filter entries.
 */
public final class WhitelistSecurityValidator {
    public static final int MAX_COLLECTION_SIZE = 64;

    public static final Set<String> HARD_BLACKLIST = Set.of(
        "items",
        "inventory",
        "energy",
        "energystorage",
        "fluids",
        "tanks",
        "forgecaps",
        "neoforge:attachments",
        "attachments",
        "id",
        "x",
        "y",
        "z",
        "owner"
    );

    public record ValidationResult(boolean valid, String rejectionReason) {
        private static final ValidationResult OK = new ValidationResult(true, "");

        public static ValidationResult ok() {
            return OK;
        }

        public static ValidationResult reject(String reason) {
            return new ValidationResult(false, reason == null || reason.isBlank() ? "Rejected by security validator" : reason);
        }
    }

    private WhitelistSecurityValidator() {
    }

    public static ValidationResult validate(WhitelistRuleSpec spec) {
        if (spec == null) {
            return ValidationResult.reject("Rule specification is null");
        }
        return validate(spec.allowedNbtPaths(), spec.maxCollectionSize(), spec.targetBlocks().isEmpty() && spec.targetBlockTags().isEmpty());
    }

    public static ValidationResult validate(List<String> allowedPaths, int maxCollectionSize) {
        return validate(allowedPaths, maxCollectionSize, false);
    }

    public static ValidationResult validate(List<String> allowedPaths, int maxCollectionSize, boolean missingTargets) {
        if (missingTargets) {
            return ValidationResult.reject("Rule must declare at least one target block or block tag");
        }
        ValidationResult capCheck = validateCollectionSize(maxCollectionSize);
        if (!capCheck.valid()) {
            return capCheck;
        }
        if (allowedPaths == null || allowedPaths.isEmpty()) {
            return ValidationResult.reject("allowed_nbt_paths must not be empty");
        }
        for (String path : allowedPaths) {
            ValidationResult pathCheck = validatePath(path);
            if (!pathCheck.valid()) {
                return pathCheck;
            }
        }
        return ValidationResult.ok();
    }

    public static ValidationResult validateCollectionSize(int maxCollectionSize) {
        if (maxCollectionSize <= 0) {
            return ValidationResult.reject("max_collection_size must be positive: " + maxCollectionSize);
        }
        if (maxCollectionSize > MAX_COLLECTION_SIZE) {
            return ValidationResult.reject(
                "max_collection_size exceeds hard cap (" + maxCollectionSize + " > " + MAX_COLLECTION_SIZE + ")"
            );
        }
        return ValidationResult.ok();
    }

    public static ValidationResult validatePath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return ValidationResult.reject("Empty or blank NBT path is forbidden");
        }
        String path = rawPath.trim();
        if (!path.equals(rawPath)) {
            return ValidationResult.reject("NBT path must not have leading/trailing whitespace: '" + rawPath + "'");
        }
        if (path.contains("*")) {
            return ValidationResult.reject("Wildcards are forbidden in NBT path: '" + path + "'");
        }
        if (path.startsWith(".") || path.endsWith(".") || path.contains("..")) {
            return ValidationResult.reject("Malformed dot syntax in NBT path: '" + path + "'");
        }
        if (path.startsWith("/") || path.endsWith("/") || path.contains("//")) {
            return ValidationResult.reject("Malformed slash syntax in NBT path: '" + path + "'");
        }

        // Check every dot segment in full (catches 'neoforge:attachments') as well as slash/colon sub-segments.
        String[] dotSegments = path.split("\\.", -1);
        for (String dotSeg : dotSegments) {
            if (dotSeg.isEmpty() || dotSeg.isBlank()) {
                return ValidationResult.reject("Empty segment in NBT path: '" + path + "'");
            }
            String lowerDotSeg = dotSeg.toLowerCase(Locale.ROOT);
            if (HARD_BLACKLIST.contains(lowerDotSeg)) {
                return ValidationResult.reject("Blacklisted segment '" + dotSeg + "' in NBT path: '" + path + "'");
            }

            String[] subSegments = lowerDotSeg.split("[/:]", -1);
            for (String sub : subSegments) {
                if (sub.isEmpty() || sub.isBlank()) {
                    return ValidationResult.reject("Empty sub-segment in NBT path: '" + path + "'");
                }
                if (HARD_BLACKLIST.contains(sub)) {
                    return ValidationResult.reject("Blacklisted segment '" + sub + "' in NBT path: '" + path + "'");
                }
            }
        }
        return ValidationResult.ok();
    }

    /**
     * Deep-copies and sanitizes a captured or incoming NBT {@link Tag}.
     * <ul>
     *     <li>Rejects any {@link ListTag} or {@link CompoundTag} whose size exceeds {@code maxCollectionSize} (hard cap {@value #MAX_COLLECTION_SIZE}).</li>
     *     <li>When {@code stripItemCounts} is {@code true}, flattens item-stack {@code count}/{@code Count} values to {@code 1}.</li>
     * </ul>
     *
     * @throws IllegalArgumentException if {@code maxCollectionSize} is invalid or any collection exceeds the cap.
     */
    public static Tag sanitizeTag(Tag tag, boolean stripItemCounts, int maxCollectionSize) {
        if (tag == null) {
            throw new IllegalArgumentException("Tag must not be null");
        }
        ValidationResult capCheck = validateCollectionSize(maxCollectionSize);
        if (!capCheck.valid()) {
            throw new IllegalArgumentException(capCheck.rejectionReason());
        }
        int effectiveCap = Math.min(MAX_COLLECTION_SIZE, maxCollectionSize);
        return sanitizeRecursive(tag, stripItemCounts, effectiveCap, "$");
    }

    private static Tag sanitizeRecursive(Tag tag, boolean stripItemCounts, int maxCollectionSize, String location) {
        if (tag instanceof ListTag list) {
            if (list.size() > maxCollectionSize) {
                throw new IllegalArgumentException(
                    "ListTag at " + location + " exceeds max_collection_size (" + list.size() + " > " + maxCollectionSize + ")"
                );
            }
            ListTag out = new ListTag();
            for (int i = 0; i < list.size(); i++) {
                out.add(sanitizeRecursive(list.get(i), stripItemCounts, maxCollectionSize, location + "[" + i + "]"));
            }
            return out;
        }
        if (tag instanceof CompoundTag compound) {
            if (compound.size() > maxCollectionSize) {
                throw new IllegalArgumentException(
                    "CompoundTag at " + location + " exceeds max_collection_size (" + compound.size() + " > " + maxCollectionSize + ")"
                );
            }
            CompoundTag out = new CompoundTag();
            for (String key : compound.getAllKeys()) {
                Tag child = compound.get(key);
                if (child != null) {
                    out.put(key, sanitizeRecursive(child, stripItemCounts, maxCollectionSize, location + "." + key));
                }
            }
            if (stripItemCounts) {
                flattenItemStackCount(out);
            }
            return out;
        }
        return tag.copy();
    }

    private static void flattenItemStackCount(CompoundTag compound) {
        boolean hasCountInt = compound.contains("count", Tag.TAG_ANY_NUMERIC);
        boolean hasCountByte = compound.contains("Count", Tag.TAG_ANY_NUMERIC);
        if (!hasCountInt && !hasCountByte) {
            return;
        }
        boolean looksLikeItemStack =
            compound.contains("id", Tag.TAG_STRING)
                || compound.contains("item", Tag.TAG_STRING)
                || compound.contains("Slot", Tag.TAG_ANY_NUMERIC)
                || compound.contains("slot", Tag.TAG_ANY_NUMERIC);
        if (!looksLikeItemStack) {
            return;
        }
        if (hasCountInt) {
            compound.putInt("count", 1);
        }
        if (hasCountByte) {
            compound.putByte("Count", (byte) 1);
        }
    }
}
