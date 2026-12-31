package com.oritong.configbrush.core.component;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * 1.20.1 Forge ItemStack NBT read/write bridge for the Universal Config Brush.
 * Replaces the 1.21.1 DataComponent implementation while preserving the same API,
 * using a lightweight per-thread identity cache keyed by the immutable storage {@link CompoundTag}
 * instance to avoid re-running Codec deserialization dozens of times per frame.
 */
public final class BrushComponents {
    public static final String NBT_KEY_STORAGE = "config_brush_storage";

    private static final int CACHE_SIZE = 8;

    private static final class CacheEntry {
        CompoundTag tagRef;
        BrushStorageComponent value;
    }

    private static final ThreadLocal<CacheEntry[]> TAG_CACHE = ThreadLocal.withInitial(() -> {
        CacheEntry[] entries = new CacheEntry[CACHE_SIZE];
        for (int i = 0; i < CACHE_SIZE; i++) {
            entries[i] = new CacheEntry();
        }
        return entries;
    });

    private static final ThreadLocal<Integer> CACHE_CURSOR = ThreadLocal.withInitial(() -> 0);

    private BrushComponents() {
    }

    public static void register() {
        // No registry object required on 1.20.1 (stored in ItemStack NBT).
    }

    public static BrushStorageComponent get(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return BrushStorageComponent.EMPTY;
        }
        CompoundTag root = stack.getTag();
        if (root == null || !root.contains(NBT_KEY_STORAGE, Tag.TAG_COMPOUND)) {
            return BrushStorageComponent.EMPTY;
        }
        CompoundTag storageTag = root.getCompound(NBT_KEY_STORAGE);
        if (storageTag.isEmpty()) {
            return BrushStorageComponent.EMPTY;
        }
        CacheEntry[] cache = TAG_CACHE.get();
        for (int i = 0; i < CACHE_SIZE; i++) {
            CacheEntry entry = cache[i];
            if (entry.tagRef == storageTag && entry.value != null) {
                return entry.value;
            }
        }
        BrushStorageComponent parsed = BrushStorageComponent.fromTag(storageTag);
        putCache(storageTag, parsed);
        return parsed;
    }

    public static void set(ItemStack stack, BrushStorageComponent component) {
        Objects.requireNonNull(stack, "stack must not be null");
        Objects.requireNonNull(component, "component must not be null");
        if (stack.isEmpty()) {
            return;
        }
        CompoundTag tag = component.toTag();
        stack.getOrCreateTag().put(NBT_KEY_STORAGE, tag);
        putCache(tag, component);
    }

    public static BrushStorageComponent update(ItemStack stack, UnaryOperator<BrushStorageComponent> updater) {
        Objects.requireNonNull(updater, "updater must not be null");
        BrushStorageComponent next = Objects.requireNonNull(updater.apply(get(stack)), "updated component must not be null");
        set(stack, next);
        return next;
    }

    public static boolean hasActiveConfig(ItemStack stack) {
        return get(stack).hasActiveConfig();
    }

    private static void putCache(CompoundTag tagRef, BrushStorageComponent value) {
        CacheEntry[] cache = TAG_CACHE.get();
        int idx = CACHE_CURSOR.get();
        cache[idx].tagRef = tagRef;
        cache[idx].value = value;
        CACHE_CURSOR.set((idx + 1) & (CACHE_SIZE - 1));
    }
}
