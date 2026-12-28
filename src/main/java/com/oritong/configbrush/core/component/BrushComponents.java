package com.oritong.configbrush.core.component;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * 1.20.1 Forge ItemStack NBT read/write bridge for the Universal Config Brush.
 * Replaces the 1.21.1 DataComponent implementation while preserving the same API.
 */
public final class BrushComponents {
    public static final String NBT_KEY_STORAGE = "config_brush_storage";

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
        return BrushStorageComponent.fromTag(root.getCompound(NBT_KEY_STORAGE));
    }

    public static void set(ItemStack stack, BrushStorageComponent component) {
        Objects.requireNonNull(stack, "stack must not be null");
        Objects.requireNonNull(component, "component must not be null");
        if (stack.isEmpty()) {
            return;
        }
        CompoundTag tag = component.toTag();
        stack.getOrCreateTag().put(NBT_KEY_STORAGE, tag);
    }

    public static BrushStorageComponent update(ItemStack stack, UnaryOperator<BrushStorageComponent> updater) {
        Objects.requireNonNull(updater, "updater must not be null");
        BrushStorageComponent current = get(stack);
        BrushStorageComponent next = Objects.requireNonNull(updater.apply(current), "updater returned null");
        set(stack, next);
        return next;
    }

    public static boolean hasActiveConfig(ItemStack stack) {
        return get(stack).hasActiveConfig();
    }
}
