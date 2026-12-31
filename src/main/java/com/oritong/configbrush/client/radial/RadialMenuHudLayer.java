package com.oritong.configbrush.client.radial;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.client.render.BrushItemDecorator;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.util.Optional;

/**
 * HUD layer rendering the Left-Alt 8-slot radial preset wheel.
 * Stays centered on the screen crosshair and uniformly scales the entire wheel + hint bar down
 * when the window/GUI height is tight so it never collides with the hotbar or status bars.
 */
public final class RadialMenuHudLayer {
    public static final int[] SLOT_COLORS = {
        0xE84A4A, // 0: Red (12 o'clock)
        0xF2913D, // 1: Orange
        0xF2D349, // 2: Yellow
        0x4AD96B, // 3: Green
        0x3DD9E8, // 4: Cyan
        0x4A88F2, // 5: Blue
        0xA85CF2, // 6: Purple
        0xF279B8  // 7: Pink
    };

    private static final ResourceLocation[] WHEEL_TEXTURES = new ResourceLocation[RadialMenuController.SLOT_COUNT];
    private static final int[] FRAME_TICKS = {14, 3, 3, 3, 3, 3, 3, 4};
    private static final int TOTAL_CYCLE_TICKS = 36;

    private static final float HUB_RADIUS = 43.0F;
    private static final float BASE_ORBIT_RADIUS = 100.0F;
    private static final int CARD_W = 64;
    private static final int CARD_H = 32;

    // Geometry extents from center (cx, cy) at scale = 1.0 (including selected card pop-out and bottom hint pill)
    private static final float TOP_EXTENT = 130.0F;
    private static final float BOTTOM_EXTENT = 152.0F;
    private static final float HALF_WIDTH_EXTENT = 152.0F;
    // Clearance reserved at the bottom for vanilla hotbar (22px) + health/armor/food/XP bars (~49px)
    private static final float BOTTOM_SAFE_MARGIN = 56.0F;
    private static final float HINT_OFFSET_Y = BASE_ORBIT_RADIUS + CARD_H * 0.65F + 14.0F;

    private static long lastFrameNanos = 0L;

    static {
        for (int i = 0; i < RadialMenuController.SLOT_COUNT; i++) {
            WHEEL_TEXTURES[i] = ConfigBrushMod.id("textures/gui/radial/brush_wheel_" + i + ".png");
        }
    }

    private RadialMenuHudLayer() {
    }

    public static void render(ForgeGui gui, GuiGraphics guiGraphics, float partialTick, int screenWidth, int screenHeight) {
        if (!RadialMenuController.shouldRender()) {
            lastFrameNanos = 0L;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.options.hideGui) {
            lastFrameNanos = 0L;
            return;
        }

        // Compute true frame-to-frame delta in ticks (20 ticks/sec = 50ms/tick), matching 1.21.1's getRealtimeDeltaTicks().
        long nowNanos = System.nanoTime();
        float deltaTicks = lastFrameNanos == 0L
            ? 0.25F
            : Mth.clamp((nowNanos - lastFrameNanos) / 50_000_000.0F, 0.01F, 2.0F);
        lastFrameNanos = nowNanos;

        RadialMenuController.pollCursorFallback(mc);
        RadialMenuController.updateAnimations(deltaTicks);
        float openProgress = RadialMenuController.getOpenProgress();
        if (openProgress <= 0.03F) {
            return;
        }

        ItemStack brushStack = BrushItemAccess.findHeldBrushStack(mc.player);
        BrushStorageComponent storage = brushStack.isEmpty()
            ? BrushStorageComponent.EMPTY
            : BrushComponents.get(brushStack);

        int guiWidth = guiGraphics.guiWidth();
        int guiHeight = guiGraphics.guiHeight();
        int cx = guiWidth / 2;
        int cy = guiHeight / 2;
        int selectedSlot = RadialMenuController.getSelectedSlot();
        int activeRgb = SLOT_COLORS[selectedSlot];

        // Ease-out cubic pop-in settling cleanly to exact 1.0F
        float inv = 1.0F - openProgress;
        float ease = 1.0F - inv * inv * inv;
        if (ease < 0.06F) {
            return;
        }
        float popScale = openProgress >= 0.999F ? 1.0F : (0.86F + 0.14F * ease);

        // Keep wheel centered at (cx, cy) and uniformly shrink the entire radial GUI if the window is tight.
        float availBottom = Math.max(48.0F, (guiHeight * 0.5F) - BOTTOM_SAFE_MARGIN);
        float availTop = Math.max(48.0F, (guiHeight * 0.5F) - 8.0F);
        float availHalfW = Math.max(64.0F, (guiWidth * 0.5F) - 12.0F);
        float fitScale = Mth.clamp(
            Math.min(1.0F, Math.min(availBottom / BOTTOM_EXTENT, Math.min(availTop / TOP_EXTENT, availHalfW / HALF_WIDTH_EXTENT))),
            0.45F,
            1.0F
        );
        float wheelScale = popScale * fitScale;

        // Flush prior HUD overlays and clear depth buffer so hotbar 3D items can never depth-occlude the wheel or text.
        guiGraphics.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);

        PoseStack pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(cx, cy, 600.0F);
        if (Math.abs(wheelScale - 1.0F) > 0.001F) {
            pose.scale(wheelScale, wheelScale, 1.0F);
        }

        // 1. Center dark-glass circular hub + ring + directional indicator arc
        drawFilledRing(guiGraphics, 0.0F, HUB_RADIUS, 0.0F, 360.0F, 48, withAlpha(0x11151E, (int) (212 * ease)));
        drawFilledRing(guiGraphics, HUB_RADIUS - 1.5F, HUB_RADIUS, 0.0F, 360.0F, 48, withAlpha(0xFFFFFF, (int) (46 * ease)));
        drawFilledRing(guiGraphics, HUB_RADIUS - 11.0F, HUB_RADIUS - 10.2F, 0.0F, 360.0F, 40, withAlpha(activeRgb, (int) (55 * ease)));

        // Subtle 8-slot tick notches around hub perimeter
        for (int i = 0; i < RadialMenuController.SLOT_COUNT; i++) {
            float notchCenter = i * 45.0F - 90.0F;
            int notchAlpha = (i == selectedSlot) ? (int) (230 * ease) : (int) (64 * ease);
            drawFilledRing(guiGraphics, HUB_RADIUS + 0.5F, HUB_RADIUS + 2.5F, notchCenter - 2.0F, notchCenter + 2.0F, 2, withAlpha(SLOT_COLORS[i], notchAlpha));
        }

        // Glowing directional indicator arc pointing at selected sector
        float arcCenterDeg = selectedSlot * 45.0F - 90.0F;
        drawFilledRing(guiGraphics, HUB_RADIUS - 1.0F, HUB_RADIUS + 3.5F, arcCenterDeg - 20.0F, arcCenterDeg + 20.0F, 14, withAlpha(activeRgb, (int) (235 * ease)));
        drawFilledRing(guiGraphics, HUB_RADIUS + 3.5F, HUB_RADIUS + 5.5F, arcCenterDeg - 12.0F, arcCenterDeg + 12.0F, 10, withAlpha(activeRgb, (int) (96 * ease)));

        // Subtle virtual-stick directional dot inside hub
        double vx = RadialMenuController.getVirtualX();
        double vy = RadialMenuController.getVirtualY();
        if (Math.hypot(vx, vy) > 2.0D) {
            float dotX = (float) (vx * 0.92D);
            float dotY = (float) (vy * 0.92D);
            drawDiscAt(guiGraphics, dotX, dotY, 2.6F, withAlpha(activeRgb, (int) (210 * ease)));
        }

        guiGraphics.flush();

        // 2. Active animated 16x16 brush sprite from 16x128 vertical strip at crisp 3x (48x48) scale
        int frameIndex = computeAnimatedFrame(mc.level.getGameTime());
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        guiGraphics.setColor(1.0F, 1.0F, 1.0F, Mth.clamp(ease, 0.0F, 1.0F));
        guiGraphics.blit(
            WHEEL_TEXTURES[selectedSlot],
            -24, -24,
            48, 48,
            0.0F, frameIndex * 16.0F,
            16, 16,
            16, 128
        );
        guiGraphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);

        // 3. Eight outer preset cards (draw unselected first, selected last so it layers cleanly on top)
        Font font = mc.font;
        for (int i = 0; i < RadialMenuController.SLOT_COUNT; i++) {
            if (i != selectedSlot) {
                renderSlotCard(guiGraphics, font, storage, i, false, ease);
            }
        }
        renderSlotCard(guiGraphics, font, storage, selectedSlot, true, ease);

        // 4. Bottom hint strip rendered inside the same centered & uniformly scaled pose
        if (ease > 0.2F) {
            renderHintBar(guiGraphics, font, storage, guiWidth, wheelScale, ease);
        }

        pose.popPose();
    }

    private static void renderSlotCard(
        GuiGraphics guiGraphics,
        Font font,
        BrushStorageComponent storage,
        int slot,
        boolean selected,
        float ease
    ) {
        double angleRad = Math.toRadians(slot * 45.0D - 90.0D);
        float radius = (BASE_ORBIT_RADIUS + RadialMenuController.getCardOffset(slot)) * (0.90F + 0.10F * ease);
        float cardX = (float) (Math.cos(angleRad) * radius);
        float cardY = (float) (Math.sin(angleRad) * radius);
        float cardScale = RadialMenuController.getCardScale(slot);
        int accentRgb = SLOT_COLORS[slot];

        PoseStack pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(cardX, cardY, selected ? 20.0F : 0.0F);
        pose.scale(cardScale, cardScale, 1.0F);

        int halfW = CARD_W / 2;
        int halfH = CARD_H / 2;

        int bgAlpha = (int) ((selected ? 232 : 196) * ease);
        int bgColor = withAlpha(selected ? 0x1A202E : 0x121620, bgAlpha);
        int borderColor = selected
            ? withAlpha(accentRgb, (int) (255 * ease))
            : withAlpha(0xFFFFFF, (int) (68 * ease));

        // Card background & crisp border
        guiGraphics.fill(-halfW, -halfH, halfW, halfH, bgColor);
        guiGraphics.renderOutline(-halfW, -halfH, CARD_W, CARD_H, borderColor);

        // Left slot color accent bar
        guiGraphics.fill(
            -halfW + 1,
            -halfH + 1,
            -halfW + (selected ? 3 : 2),
            halfH - 1,
            withAlpha(accentRgb, (int) ((selected ? 255 : 175) * ease))
        );

        Optional<BrushConfigData> presetOpt = storage.presetAt(slot);
        int textStartX = -halfW + 6;
        if (presetOpt.isPresent()) {
            ItemStack iconStack = BrushItemDecorator.resolveIconStack(presetOpt.get().sourceBlockId());
            if (!iconStack.isEmpty()) {
                pose.pushPose();
                pose.translate(-halfW + 12.0F, -halfH + 8.0F, 0.0F);
                pose.scale(0.875F, 0.875F, 1.0F);
                guiGraphics.renderFakeItem(iconStack, 0, 0);
                pose.popPose();
                textStartX = -halfW + 28;
            }
        }

        // Lift all card text cleanly above 3D fake item depth (+150) on 1.20.1
        pose.pushPose();
        pose.translate(0.0F, 0.0F, 200.0F);

        // Slot index badge ("1".."8")
        String slotNum = String.valueOf(slot + 1);
        int textAlpha = Math.max(8, (int) (255 * ease));
        int numColor = withAlpha(selected ? accentRgb : blendWhite(accentRgb, 0.35F), textAlpha);
        guiGraphics.drawString(font, slotNum, -halfW + 5, -halfH + 3, numColor, false);

        if (presetOpt.isPresent()) {
            BrushConfigData data = presetOpt.get();

            // Consumable count badge ("xN") at top-right if present
            int consumables = data.totalConsumableCount();
            if (consumables > 0) {
                String badge = "x" + consumables;
                int badgeW = font.width(badge);
                pose.pushPose();
                float badgeScale = 0.75F;
                pose.translate(halfW - 3.0F - badgeW * badgeScale, -halfH + 3.0F, 5.0F);
                pose.scale(badgeScale, badgeScale, 1.0F);
                guiGraphics.drawString(font, badge, 0, 0, withAlpha(0xFFC857, textAlpha), false);
                pose.popPose();
            }

            // Truncated short display label
            String rawLabel = BrushItemDecorator.resolveDisplayLabel(data);
            int maxTextPx = (halfW - 3) - textStartX;
            String label = truncateText(font, rawLabel, Math.max(12, maxTextPx));
            int textColor = withAlpha(selected ? 0xF5F7FA : 0xCFD6E3, textAlpha);
            guiGraphics.drawString(font, label, textStartX, -halfH + 14, textColor, false);
        } else {
            Component emptyText = Component.translatable("hud.config_brush.radial.slot_empty");
            int textW = font.width(emptyText);
            int mutedColor = withAlpha(selected ? 0xA6B0C2 : 0x747E91, Math.max(8, (int) (230 * ease)));
            guiGraphics.drawString(font, emptyText, -textW / 2 + 2, -3, mutedColor, false);
        }

        pose.popPose();
        pose.popPose();
    }

    private static void renderHintBar(
        GuiGraphics guiGraphics,
        Font font,
        BrushStorageComponent storage,
        int guiWidth,
        float wheelScale,
        float ease
    ) {
        Component hint = Component.translatable("hud.config_brush.radial.hint");
        Component modeComp = Component.translatable(storage.mode().translationKey());
        Component fullLine = Component.literal("[").append(modeComp).append("]  ").append(hint);

        int textW = font.width(fullLine);
        int pillW = textW + 14;
        int pillH = 14;

        // If the hint pill is wider than the viewport at current wheelScale, shrink it slightly to stay inside screen bounds.
        float maxLocalWidth = Math.max(120.0F, (guiWidth - 16.0F) / Math.max(0.45F, wheelScale));
        float hintScale = pillW > maxLocalWidth ? (maxLocalWidth / pillW) : 1.0F;

        int x = -pillW / 2;
        int y = 0;

        PoseStack pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(0.0F, HINT_OFFSET_Y, 220.0F);
        if (hintScale < 0.999F) {
            pose.scale(hintScale, hintScale, 1.0F);
        }
        guiGraphics.fill(x, y, x + pillW, y + pillH, withAlpha(0x0E121A, (int) (215 * ease)));
        guiGraphics.renderOutline(x, y, pillW, pillH, withAlpha(0xFFFFFF, (int) (48 * ease)));
        pose.translate(0.0F, 0.0F, 5.0F);
        guiGraphics.drawString(font, fullLine, x + 7, y + 3, withAlpha(0xD8DFEC, (int) (245 * ease)), false);
        pose.popPose();
    }

    /**
     * Maps world game tick to the 36-tick sprite animation timeline:
     * frame 0 = 14 ticks, frames 1..6 = 3 ticks each, frame 7 = 4 ticks.
     */
    public static int computeAnimatedFrame(long gameTick) {
        int cycle = Math.floorMod((int) gameTick, TOTAL_CYCLE_TICKS);
        int acc = 0;
        for (int i = 0; i < FRAME_TICKS.length; i++) {
            acc += FRAME_TICKS[i];
            if (cycle < acc) {
                return i;
            }
        }
        return 0;
    }

    private static void drawFilledRing(
        GuiGraphics guiGraphics,
        float innerR,
        float outerR,
        float startDeg,
        float endDeg,
        int segments,
        int argb
    ) {
        int a = (argb >>> 24) & 0xFF;
        if (a <= 0 || segments <= 0) {
            return;
        }
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;

        Matrix4f mat = guiGraphics.pose().last().pose();
        VertexConsumer consumer = guiGraphics.bufferSource().getBuffer(RenderType.gui());
        float step = (endDeg - startDeg) / (float) segments;

        for (int i = 0; i < segments; i++) {
            double rad0 = Math.toRadians(startDeg + i * step);
            double rad1 = Math.toRadians(startDeg + (i + 1) * step);

            float cos0 = (float) Math.cos(rad0);
            float sin0 = (float) Math.sin(rad0);
            float cos1 = (float) Math.cos(rad1);
            float sin1 = (float) Math.sin(rad1);

            float ix0 = innerR * cos0;
            float iy0 = innerR * sin0;
            float ix1 = innerR * cos1;
            float iy1 = innerR * sin1;
            float ox0 = outerR * cos0;
            float oy0 = outerR * sin0;
            float ox1 = outerR * cos1;
            float oy1 = outerR * sin1;

            // Front-facing CCW winding in OpenGL NDC (clockwise in screen space)
            consumer.vertex(mat, ix0, iy0, 0.0F).color(r, g, b, a).endVertex();
            consumer.vertex(mat, ix1, iy1, 0.0F).color(r, g, b, a).endVertex();
            consumer.vertex(mat, ox1, oy1, 0.0F).color(r, g, b, a).endVertex();
            consumer.vertex(mat, ox0, oy0, 0.0F).color(r, g, b, a).endVertex();
        }
    }

    private static void drawDiscAt(GuiGraphics guiGraphics, float cx, float cy, float radius, int argb) {
        PoseStack pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(cx, cy, 1.0F);
        drawFilledRing(guiGraphics, 0.0F, radius, 0.0F, 360.0F, 14, argb);
        pose.popPose();
    }

    private static String truncateText(Font font, String text, int maxWidth) {
        if (text == null || text.isEmpty() || font.width(text) <= maxWidth) {
            return text == null ? "" : text;
        }
        String ellipsis = "...";
        int ellipsisW = font.width(ellipsis);
        if (maxWidth <= ellipsisW) {
            return font.plainSubstrByWidth(text, maxWidth);
        }
        return font.plainSubstrByWidth(text, maxWidth - ellipsisW) + ellipsis;
    }

    private static int withAlpha(int rgb, int alpha) {
        return ((Mth.clamp(alpha, 0, 255) & 0xFF) << 24) | (rgb & 0xFFFFFF);
    }

    private static int blendWhite(int rgb, float ratio) {
        int r = (rgb >>> 16) & 0xFF;
        int g = (rgb >>> 8) & 0xFF;
        int b = rgb & 0xFF;
        r = Mth.clamp(Math.round(r + (255 - r) * ratio), 0, 255);
        g = Mth.clamp(Math.round(g + (255 - g) * ratio), 0, 255);
        b = Mth.clamp(Math.round(b + (255 - b) * ratio), 0, 255);
        return (r << 16) | (g << 8) | b;
    }
}
