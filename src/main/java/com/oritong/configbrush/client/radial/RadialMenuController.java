package com.oritong.configbrush.client.radial;

import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.client.input.BrushKeyMappings;
import com.oritong.configbrush.client.input.DragPaintClientController;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import com.oritong.configbrush.network.BrushNetwork;
import com.oritong.configbrush.network.C2SBrushActionPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;

/**
 * State and polar anti-drift input controller for the pointerless Left-Alt radial preset menu.
 * Does NOT open a {@link net.minecraft.client.gui.screens.Screen}: cursor stays hidden,
 * WASD movement remains live, and camera turn is intercepted by {@code MouseHandlerMixin}
 * (with a raw GLFW cursor polling fallback if another mod bypasses {@code MouseHandler}).
 */
public final class RadialMenuController {
    public static final int SLOT_COUNT = BrushStorageComponent.PRESET_COUNT;

    private static final double MOUSE_SCALE = 0.25D;
    private static final double MAX_RADIUS = 36.0D;
    private static final double DEADZONE = 6.0D;

    private static final float SELECTED_SCALE = 1.22F;
    private static final float NORMAL_SCALE = 1.0F;
    private static final float SELECTED_OFFSET = 6.0F;

    private static boolean open = false;
    private static boolean suppressSelectOnClose = false;
    private static int selectedSlot = 0;
    private static InteractionHand activeHand = InteractionHand.MAIN_HAND;
    private static double vx = 0.0D;
    private static double vy = 0.0D;

    // Fallback GLFW cursor tracking in case another mod or environment bypasses MouseHandlerMixin
    private static boolean receivedMixinMove = false;
    private static boolean hasLastPollPos = false;
    private static double lastPollX = 0.0D;
    private static double lastPollY = 0.0D;
    private static final double[] CURSOR_X_BUF = new double[1];
    private static final double[] CURSOR_Y_BUF = new double[1];

    private static float openProgress = 0.0F;
    private static final float[] cardScales = new float[SLOT_COUNT];
    private static final float[] cardOffsets = new float[SLOT_COUNT];

    static {
        Arrays.fill(cardScales, NORMAL_SCALE);
        Arrays.fill(cardOffsets, 0.0F);
    }

    private RadialMenuController() {
    }

    public static boolean isOpen() {
        return open;
    }

    public static boolean shouldRender() {
        return open || openProgress > 0.005F;
    }

    public static int getSelectedSlot() {
        return selectedSlot;
    }

    public static InteractionHand getActiveHand() {
        return activeHand;
    }

    public static double getVirtualX() {
        return vx;
    }

    public static double getVirtualY() {
        return vy;
    }

    public static double getMaxRadius() {
        return MAX_RADIUS;
    }

    public static float getOpenProgress() {
        return openProgress;
    }

    public static float getCardScale(int slot) {
        return cardScales[BrushStorageComponent.normalizeSlot(slot)];
    }

    public static float getCardOffset(int slot) {
        return cardOffsets[BrushStorageComponent.normalizeSlot(slot)];
    }

    /**
     * Called from {@code MouseHandlerMixin} while {@link #isOpen()} is true.
     */
    public static void onMixinMouseDelta(double dx, double dy) {
        receivedMixinMove = true;
        hasLastPollPos = false;
        onMouseDelta(dx, dy);
    }

    /**
     * Fallback cursor poller called each render frame when {@code MouseHandlerMixin} has not
     * delivered mouse deltas during the current radial open session.
     */
    public static void pollCursorFallback(Minecraft mc) {
        if (!open || receivedMixinMove || mc.screen != null || !mc.isWindowActive()) {
            return;
        }
        long window = mc.getWindow().getWindow();
        GLFW.glfwGetCursorPos(window, CURSOR_X_BUF, CURSOR_Y_BUF);
        double curX = CURSOR_X_BUF[0];
        double curY = CURSOR_Y_BUF[0];
        if (!hasLastPollPos) {
            lastPollX = curX;
            lastPollY = curY;
            hasLastPollPos = true;
            return;
        }
        double dx = curX - lastPollX;
        double dy = curY - lastPollY;
        lastPollX = curX;
        lastPollY = curY;
        if (dx != 0.0D || dy != 0.0D) {
            onMouseDelta(dx, dy);
        }
    }

    /**
     * Uses clamped polar coordinates to prevent mouse drift when changing direction.
     */
    public static void onMouseDelta(double dx, double dy) {
        if (!open) {
            return;
        }
        vx += dx * MOUSE_SCALE;
        vy += dy * MOUSE_SCALE;

        double len = Math.hypot(vx, vy);
        if (len > MAX_RADIUS) {
            double scale = MAX_RADIUS / len;
            vx *= scale;
            vy *= scale;
            len = MAX_RADIUS;
        }

        if (len >= DEADZONE) {
            double deg = Math.toDegrees(Math.atan2(vx, -vy));
            if (deg < 0.0D) {
                deg += 360.0D;
            }
            int sector = ((int) Math.floor(((deg + 22.5D) % 360.0D) / 45.0D)) % SLOT_COUNT;
            if (sector != selectedSlot) {
                selectedSlot = sector;
                suppressSelectOnClose = false;
                playSectorTickSound(sector);
            }
        }
    }

    public static void stepSlot(int delta) {
        if (!open || delta == 0) {
            return;
        }
        selectedSlot = BrushStorageComponent.normalizeSlot(selectedSlot + delta);
        suppressSelectOnClose = false;
        double rad = Math.toRadians(selectedSlot * 45.0D - 90.0D);
        vx = Math.cos(rad) * (DEADZONE + 8.0D);
        vy = Math.sin(rad) * (DEADZONE + 8.0D);
        playSectorTickSound(selectedSlot);
    }

    public static void markUtilityKeyUsed() {
        if (open) {
            suppressSelectOnClose = true;
        }
    }

    public static void onLeftClick() {
        if (!open) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        InteractionHand hand = BrushItemAccess.findHeldBrushHand(mc.player);
        if (hand == null) {
            forceClose();
            return;
        }
        activeHand = hand;
        suppressSelectOnClose = true;
        BrushNetwork.sendToServer(C2SBrushActionPacket.forSlot(
            C2SBrushActionPacket.Action.SAVE_PRESET,
            activeHand,
            selectedSlot
        ));
    }

    public static void onRightClick() {
        if (!open) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        InteractionHand hand = BrushItemAccess.findHeldBrushHand(mc.player);
        if (hand == null) {
            forceClose();
            return;
        }
        activeHand = hand;
        suppressSelectOnClose = true;
        BrushNetwork.sendToServer(C2SBrushActionPacket.forSlot(
            C2SBrushActionPacket.Action.DELETE_PRESET,
            activeHand,
            selectedSlot
        ));
    }

    public static void tick(Minecraft mc) {
        boolean inWorld = mc.player != null
            && mc.level != null
            && mc.screen == null
            && !mc.isPaused()
            && mc.isWindowActive();

        InteractionHand heldHand = inWorld ? BrushItemAccess.findHeldBrushHand(mc.player) : null;
        boolean wantOpen = inWorld && heldHand != null && BrushKeyMappings.isRadialKeyHeld(mc);

        if (!open && wantOpen) {
            open = true;
            suppressSelectOnClose = false;
            receivedMixinMove = false;
            hasLastPollPos = false;
            activeHand = heldHand;
            ItemStack brushStack = mc.player.getItemInHand(heldHand);
            BrushStorageComponent storage = BrushComponents.get(brushStack);
            selectedSlot = storage.selectedPresetIndex();
            vx = 0.0D;
            vy = 0.0D;
            long window = mc.getWindow().getWindow();
            GLFW.glfwGetCursorPos(window, CURSOR_X_BUF, CURSOR_Y_BUF);
            lastPollX = CURSOR_X_BUF[0];
            lastPollY = CURSOR_Y_BUF[0];
            hasLastPollPos = true;
            DragPaintClientController.cancelActiveStroke();
            ensureCursorHidden(mc);
            playOpenSound();
        } else if (open && !wantOpen) {
            open = false;
            boolean shouldSelect = !suppressSelectOnClose;
            suppressSelectOnClose = false;
            receivedMixinMove = false;
            hasLastPollPos = false;
            vx = 0.0D;
            vy = 0.0D;
            if (shouldSelect && inWorld && heldHand != null) {
                BrushNetwork.sendToServer(C2SBrushActionPacket.forSlot(
                    C2SBrushActionPacket.Action.SELECT_PRESET,
                    heldHand,
                    selectedSlot
                ));
            }
        } else if (open && heldHand != null) {
            activeHand = heldHand;
            ensureCursorHidden(mc);
        }
    }

    public static void updateAnimations(float realtimeDeltaTicks) {
        float dt = Mth.clamp(realtimeDeltaTicks, 0.0F, 2.0F);
        float openAlpha = 1.0F - (float) Math.exp(-dt * 0.58F);
        float cardAlpha = 1.0F - (float) Math.exp(-dt * 0.48F);

        float targetOpen = open ? 1.0F : 0.0F;
        openProgress = Mth.lerp(openAlpha, openProgress, targetOpen);
        if (!open && openProgress < 0.005F) {
            openProgress = 0.0F;
        } else if (open && openProgress > 0.995F) {
            openProgress = 1.0F;
        }

        for (int i = 0; i < SLOT_COUNT; i++) {
            boolean isSel = (i == selectedSlot);
            float targetScale = isSel ? SELECTED_SCALE : NORMAL_SCALE;
            float targetOffset = isSel ? SELECTED_OFFSET : 0.0F;
            cardScales[i] = Mth.lerp(cardAlpha, cardScales[i], targetScale);
            cardOffsets[i] = Mth.lerp(cardAlpha, cardOffsets[i], targetOffset);
        }
    }

    public static void forceClose() {
        open = false;
        suppressSelectOnClose = false;
        receivedMixinMove = false;
        hasLastPollPos = false;
        vx = 0.0D;
        vy = 0.0D;
        openProgress = 0.0F;
        Arrays.fill(cardScales, NORMAL_SCALE);
        Arrays.fill(cardOffsets, 0.0F);
    }

    private static void ensureCursorHidden(Minecraft mc) {
        if (mc.screen != null || !mc.isWindowActive()) {
            return;
        }
        if (!mc.mouseHandler.isMouseGrabbed()) {
            mc.mouseHandler.grabMouse();
        }
        long window = mc.getWindow().getWindow();
        if (GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR) != GLFW.GLFW_CURSOR_DISABLED) {
            GLFW.glfwSetInputMode(window, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_DISABLED);
        }
    }

    private static void playSectorTickSound(int sector) {
        Minecraft mc = Minecraft.getInstance();
        float pitch = 1.25F + sector * 0.045F;
        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, 0.14F));
    }

    private static void playOpenSound() {
        Minecraft mc = Minecraft.getInstance();
        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.15F, 0.18F));
    }
}
