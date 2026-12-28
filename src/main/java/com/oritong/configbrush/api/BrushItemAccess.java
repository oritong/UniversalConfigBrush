package com.oritong.configbrush.api;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Decoupled lookup handle for the Universal Config Brush item so client, core, and compat
 * modules can identify brush stacks without circular class dependencies.
 */
public final class BrushItemAccess {
    private static volatile Supplier<? extends Item> brushSupplier;

    private BrushItemAccess() {
    }

    public static void bind(Supplier<? extends Item> supplier) {
        brushSupplier = Objects.requireNonNull(supplier, "supplier must not be null");
    }

    public static Optional<Item> item() {
        Supplier<? extends Item> supplier = brushSupplier;
        if (supplier == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(supplier.get());
        } catch (IllegalStateException ignored) {
            return Optional.empty();
        }
    }

    public static boolean isBrush(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return item().map(stack::is).orElse(false);
    }

    public static @Nullable InteractionHand findHeldBrushHand(@Nullable Player player) {
        if (player == null) {
            return null;
        }
        if (isBrush(player.getMainHandItem())) {
            return InteractionHand.MAIN_HAND;
        }
        if (isBrush(player.getOffhandItem())) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }

    public static ItemStack findHeldBrushStack(@Nullable Player player) {
        InteractionHand hand = findHeldBrushHand(player);
        return hand == null ? ItemStack.EMPTY : player.getItemInHand(hand);
    }
}
