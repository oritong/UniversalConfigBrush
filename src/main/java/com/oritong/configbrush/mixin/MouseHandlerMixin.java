package com.oritong.configbrush.mixin;

import com.oritong.configbrush.client.radial.RadialMenuController;
import net.minecraft.client.MouseHandler;
import net.minecraft.util.SmoothDouble;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Locks camera rotation while the pointerless radial menu is open, routing raw mouse deltas
 * into {@link RadialMenuController} so cursor stays hidden and WASD movement remains free.
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
    @Shadow
    private double accumulatedDX;

    @Shadow
    private double accumulatedDY;

    @Shadow
    private SmoothDouble smoothTurnX;

    @Shadow
    private SmoothDouble smoothTurnY;

    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void configBrush$lockCameraForRadial(double movementTime, CallbackInfo ci) {
        if (RadialMenuController.isOpen()) {
            RadialMenuController.onMouseDelta(this.accumulatedDX, this.accumulatedDY);
            this.accumulatedDX = 0.0D;
            this.accumulatedDY = 0.0D;
            this.smoothTurnX.reset();
            this.smoothTurnY.reset();
            ci.cancel();
        }
    }
}
