package com.oritong.configbrush.mixin;

import com.oritong.configbrush.client.radial.RadialMenuController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.util.SmoothDouble;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Locks camera rotation and keeps the OS cursor hidden while the pointerless radial menu is open,
 * routing raw mouse deltas into {@link RadialMenuController} so WASD movement remains free.
 *
 * <p>Intercepts {@code onMove} at high priority (before {@code turnPlayer} and regardless of
 * {@code isMouseGrabbed}) so other camera mods cannot eat mouse deltas, blocks other mods from
 * calling {@code releaseMouse()} while the radial is active in-game (still allowing Escape/GUI
 * screens and Alt+Tab focus loss), and keeps {@code turnPlayer} locked as a fallback guard.
 */
@Mixin(value = MouseHandler.class, priority = 500)
public abstract class MouseHandlerMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private double xpos;

    @Shadow
    private double ypos;

    @Shadow
    private boolean ignoreFirstMove;

    @Shadow
    private double accumulatedDX;

    @Shadow
    private double accumulatedDY;

    @Shadow
    private SmoothDouble smoothTurnX;

    @Shadow
    private SmoothDouble smoothTurnY;

    @Inject(method = "releaseMouse", at = @At("HEAD"), cancellable = true)
    private void configBrush$keepCursorHiddenForRadial(CallbackInfo ci) {
        if (RadialMenuController.isOpen()
            && this.minecraft.screen == null
            && this.minecraft.isWindowActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "onMove", at = @At("HEAD"), cancellable = true)
    private void configBrush$captureRadialMouseMove(long windowPointer, double newXpos, double newYpos, CallbackInfo ci) {
        if (!RadialMenuController.isOpen()) {
            return;
        }
        if (windowPointer != this.minecraft.getWindow().getWindow()
            || this.minecraft.screen != null
            || !this.minecraft.isWindowActive()) {
            return;
        }
        if (this.ignoreFirstMove) {
            this.xpos = newXpos;
            this.ypos = newYpos;
            this.ignoreFirstMove = false;
            this.accumulatedDX = 0.0D;
            this.accumulatedDY = 0.0D;
            this.smoothTurnX.reset();
            this.smoothTurnY.reset();
            ci.cancel();
            return;
        }
        double dx = newXpos - this.xpos;
        double dy = newYpos - this.ypos;
        this.xpos = newXpos;
        this.ypos = newYpos;
        this.accumulatedDX = 0.0D;
        this.accumulatedDY = 0.0D;
        this.smoothTurnX.reset();
        this.smoothTurnY.reset();
        RadialMenuController.onMixinMouseDelta(dx, dy);
        ci.cancel();
    }

    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void configBrush$lockCameraForRadial(CallbackInfo ci) {
        if (RadialMenuController.isOpen()) {
            if (this.accumulatedDX != 0.0D || this.accumulatedDY != 0.0D) {
                RadialMenuController.onMixinMouseDelta(this.accumulatedDX, this.accumulatedDY);
            }
            this.accumulatedDX = 0.0D;
            this.accumulatedDY = 0.0D;
            this.smoothTurnX.reset();
            this.smoothTurnY.reset();
            ci.cancel();
        }
    }
}
