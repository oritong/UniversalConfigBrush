package com.oritong.configbrush.client.input;

import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.api.BrushMode;
import com.oritong.configbrush.client.radial.RadialMenuController;
import com.oritong.configbrush.compat.modded.ae2.Ae2P2pMemoryCardBridge;
import com.oritong.configbrush.compat.modded.gtceu.GtceuDataStickBridge;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import com.oritong.configbrush.network.BrushNetwork;
import com.oritong.configbrush.network.C2SBrushActionPacket;
import com.oritong.configbrush.network.C2SUndoPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.TickEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Coordinates client input for Universal Config Brush on Forge 1.20.1:
 * radial mouse/scroll/undo routing, Shift+Scroll preset switching, Shift+Left-Click mode cycling,
 * drag-paint initiation (yielding to AE2 P2P and GTCEu Data Stick targets), and reliable Ctrl+Z undo.
 */
public final class BrushClientInputHandler {
    private static long lastRawUndoTick = Long.MIN_VALUE;
    private static boolean sneakAttackConsumed = false;

    private BrushClientInputHandler() {
    }

    public static void reset() {
        sneakAttackConsumed = false;
    }

    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!mc.options.keyAttack.isDown()) {
            sneakAttackConsumed = false;
        }
        RadialMenuController.tick(mc);
        DragPaintClientController.tick(mc);

        if (mc.player == null || mc.level == null || mc.screen != null) {
            drainUndoClicks();
            return;
        }

        // Fallback for non-keyboard rebinds (e.g. mouse button bound to Undo)
        boolean clicked = false;
        while (BrushKeyMappings.UNDO.consumeClick()) {
            clicked = true;
        }
        if (clicked && mc.level.getGameTime() != lastRawUndoTick) {
            InteractionHand hand = BrushItemAccess.findHeldBrushHand(mc.player);
            if (hand != null) {
                BrushNetwork.sendToServer(new C2SUndoPacket(hand));
            }
        }
    }

    public static void onKeyInput(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null) {
            return;
        }
        InteractionHand hand = BrushItemAccess.findHeldBrushHand(mc.player);
        if (hand == null) {
            return;
        }
        if (BrushKeyMappings.isUndoKeyPress(event)) {
            lastRawUndoTick = mc.level.getGameTime();
            drainUndoClicks();
            BrushNetwork.sendToServer(new C2SUndoPacket(hand));
            return;
        }
        if (event.getAction() == GLFW.GLFW_PRESS && isAltToggleContext(mc, event)) {
            if (event.getKey() == GLFW.GLFW_KEY_R) {
                RadialMenuController.markUtilityKeyUsed();
                BrushNetwork.sendToServer(C2SBrushActionPacket.of(
                    C2SBrushActionPacket.Action.TOGGLE_RELATIVE_FACING, hand
                ));
            } else if (event.getKey() == GLFW.GLFW_KEY_C) {
                RadialMenuController.markUtilityKeyUsed();
                BrushNetwork.sendToServer(C2SBrushActionPacket.of(
                    C2SBrushActionPacket.Action.TOGGLE_CONSUMABLES, hand
                ));
            }
        }
    }

    private static boolean isAltToggleContext(Minecraft mc, InputEvent.Key event) {
        int mods = event.getModifiers();
        if ((mods & GLFW.GLFW_MOD_CONTROL) != 0 || Screen.hasControlDown()) {
            return false;
        }
        return RadialMenuController.isOpen()
            || BrushKeyMappings.isRadialKeyHeld(mc)
            || (mods & GLFW.GLFW_MOD_ALT) != 0
            || Screen.hasAltDown();
    }

    public static void onMouseButtonPre(InputEvent.MouseButton.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getAction() == GLFW.GLFW_RELEASE
            && mc.options.keyAttack.getKey().getValue() == event.getButton()) {
            sneakAttackConsumed = false;
        }
        if (!RadialMenuController.isOpen()) {
            return;
        }
        if (mc.player == null || mc.screen != null) {
            return;
        }
        int button = event.getButton();
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (event.getAction() == GLFW.GLFW_PRESS) {
                RadialMenuController.onLeftClick();
                event.setCanceled(true);
            }
        } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            if (event.getAction() == GLFW.GLFW_PRESS) {
                RadialMenuController.onRightClick();
                event.setCanceled(true);
            }
        }
    }

    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null) {
            return;
        }
        InteractionHand hand = BrushItemAccess.findHeldBrushHand(mc.player);
        if (hand == null) {
            return;
        }

        double delta = event.getScrollDelta();
        if (RadialMenuController.isOpen()) {
            if (delta != 0.0D) {
                RadialMenuController.stepSlot(delta < 0.0D ? 1 : -1);
            }
            event.setCanceled(true);
            return;
        }

        if (isShiftHeld(mc) && delta != 0.0D) {
            C2SBrushActionPacket.Action action = delta < 0.0D
                ? C2SBrushActionPacket.Action.SCROLL_PRESET_NEXT
                : C2SBrushActionPacket.Action.SCROLL_PRESET_PREV;
            BrushNetwork.sendToServer(C2SBrushActionPacket.of(action, hand));
            event.setCanceled(true);
        }
    }

    public static void onInteractionKeyTriggered(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null) {
            return;
        }

        // Belt-and-suspenders guard while radial is open
        if (RadialMenuController.isOpen()) {
            if (event.isAttack() || event.isUseItem()) {
                event.setSwingHand(false);
                event.setCanceled(true);
            }
            return;
        }

        InteractionHand hand = BrushItemAccess.findHeldBrushHand(mc.player);
        if (hand == null) {
            return;
        }

        // Shift + Left-Click cycles brush mode once per press (suppresses both startAttack and continueAttack)
        if (event.isAttack() && isShiftHeld(mc)) {
            event.setSwingHand(false);
            event.setCanceled(true);
            if (!sneakAttackConsumed) {
                sneakAttackConsumed = true;
                BrushNetwork.sendToServer(C2SBrushActionPacket.of(C2SBrushActionPacket.Action.CYCLE_MODE, hand));
            }
            return;
        }

        // Drag Paint mode: start stroke immediately on right-click and suppress vanilla block GUI opening,
        // except when aiming at an AE2 P2P tunnel or GTCEu IDataStickInteractable target.
        if (event.isUseItem() && !isShiftHeld(mc)) {
            if (mc.level != null
                && mc.hitResult instanceof BlockHitResult bhr
                && bhr.getType() == HitResult.Type.BLOCK
                && (Ae2P2pMemoryCardBridge.isAimingAtP2p(
                    mc.level, bhr.getBlockPos(), bhr.getDirection(), bhr.getLocation()
                ) || GtceuDataStickBridge.isDataStickTarget(
                    mc.level, bhr.getBlockPos(), bhr.getDirection()
                ))) {
                return;
            }
            ItemStack brushStack = mc.player.getItemInHand(hand);
            BrushStorageComponent storage = BrushComponents.get(brushStack);
            if (storage.mode() == BrushMode.DRAG_PAINT && storage.hasActiveConfig()) {
                DragPaintClientController.onUseTriggered(mc, hand);
                event.setSwingHand(true);
                event.setCanceled(true);
            }
        }
    }

    private static boolean isShiftHeld(Minecraft mc) {
        return Screen.hasShiftDown() || (mc.player != null && mc.player.isShiftKeyDown());
    }

    private static void drainUndoClicks() {
        while (BrushKeyMappings.UNDO.consumeClick()) {
            // Drain queued clicks already handled by raw GLFW key-edge detection
        }
    }
}
