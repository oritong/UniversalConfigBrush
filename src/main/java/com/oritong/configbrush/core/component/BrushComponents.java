package com.oritong.configbrush.core.component;

import com.oritong.chocomocha_core.api.registry.ChocoRegistries;
import com.oritong.chocomocha_core.api.registry.ModRegistry;
import com.oritong.chocomocha_core.api.registry.RegistryEntry;
import com.oritong.configbrush.ConfigBrushMod;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * 1.21.1 DataComponent registration and immutable read/write bridge for the Universal Config Brush.
 * Kept isolated from {@code api/} so future 1.20.1 Forge ports only replace this storage glue.
 */
public final class BrushComponents {
    private static final ModRegistry<DataComponentType<?>> COMPONENT_TYPES =
        ChocoRegistries.of(Registries.DATA_COMPONENT_TYPE, ConfigBrushMod.MOD_ID);

    public static final RegistryEntry<DataComponentType<BrushStorageComponent>> BRUSH_STORAGE =
        COMPONENT_TYPES.register(
            "brush_storage",
            () -> DataComponentType.<BrushStorageComponent>builder()
                .persistent(BrushStorageComponent.CODEC)
                .networkSynchronized(BrushStorageComponent.STREAM_CODEC)
                .build()
        );

    private BrushComponents() {
    }

    public static void register() {
        COMPONENT_TYPES.register();
    }

    public static BrushStorageComponent get(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return BrushStorageComponent.EMPTY;
        }
        BrushStorageComponent stored = stack.get(BRUSH_STORAGE.get());
        return stored == null ? BrushStorageComponent.EMPTY : stored;
    }

    public static void set(ItemStack stack, BrushStorageComponent component) {
        Objects.requireNonNull(stack, "stack must not be null");
        Objects.requireNonNull(component, "component must not be null");
        stack.set(BRUSH_STORAGE.get(), component);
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
