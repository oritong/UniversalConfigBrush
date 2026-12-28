package com.oritong.configbrush.client.hud;

import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.api.BrushMode;
import com.oritong.configbrush.api.CompatibilityStatus;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.client.radial.RadialMenuController;
import com.oritong.configbrush.client.render.ClientPreviewCache;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Compact crosshair diff card displaying zero-side-effect compatibility status, up to 4 field
 * changes, missing consumable warnings, and 3D box-select preview dimensions & target count.
 */
public final class CrosshairDiffHudLayer {
    private static final int MAX_CHANGES_SHOWN = 4;
    private static final int MAX_MISSING_SHOWN = 3;
    private static final int MAX_CONTENT_WIDTH = 178;
    private static final int LINE_HEIGHT = 10;
    private static final int PADDING_X = 6;
    private static final int PADDING_Y = 5;
    private static final int CAPTURE_ACCENT_RGB = 0x3DD9E8;

    private record Line(Component text, int color) {
    }

    private CrosshairDiffHudLayer() {
    }

    public static void render(ForgeGui gui, GuiGraphics guiGraphics, float partialTick, int screenWidth, int screenHeight) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.options.hideGui) {
            return;
        }
        if (RadialMenuController.isOpen()) {
            return;
        }

        ItemStack brushStack = BrushItemAccess.findHeldBrushStack(mc.player);
        if (brushStack.isEmpty()) {
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult blockHit) || blockHit.getType() != HitResult.Type.BLOCK) {
            return;
        }

        BlockPos hitPos = blockHit.getBlockPos();
        Font font = mc.font;

        // Sneak capture preview HUD (works with both empty and loaded brushes)
        if (mc.player.isShiftKeyDown()) {
            ClientPreviewCache.CapturePreview capture = ClientPreviewCache.getCapturePreview(
                mc.level, mc.player, hitPos, blockHit.getDirection(), blockHit.getLocation()
            );
            if (!capture.capturable()) {
                return;
            }
            String label = truncate(font, capture.targetLabel(), MAX_CONTENT_WIDTH - 24);
            Component header = Component.translatable("hud.config_brush.capture.ready", label);
            renderCard(guiGraphics, font, header, CAPTURE_ACCENT_RGB, CAPTURE_ACCENT_RGB, List.of());
            return;
        }

        BrushStorageComponent storage = BrushComponents.get(brushStack);
        Optional<BrushConfigData> activeConfigOpt = storage.activeConfig();
        if (activeConfigOpt.isEmpty()) {
            return;
        }

        BrushConfigData activeConfig = activeConfigOpt.get();
        ConfigDiff diff = ClientPreviewCache.getHoveredDiff(
            mc.level, mc.player, hitPos, blockHit.getDirection(), blockHit.getLocation(), storage, activeConfig
        );

        ClientPreviewCache.BoxPreviewSnapshot boxPreview = null;
        if (storage.mode() == BrushMode.BOX_SELECT && storage.boxAnchorPos().isPresent()) {
            boxPreview = ClientPreviewCache.getBoxPreview(
                mc.level,
                mc.player,
                storage.boxAnchorPos().get(),
                hitPos,
                blockHit.getDirection(),
                storage,
                activeConfig
            );
        }

        CompatibilityStatus status = diff.status();
        boolean capturableDifferentTarget = false;
        if (status == CompatibilityStatus.INCOMPATIBLE && boxPreview == null) {
            ClientPreviewCache.CapturePreview capture = ClientPreviewCache.getCapturePreview(
                mc.level, mc.player, hitPos, blockHit.getDirection(), blockHit.getLocation()
            );
            if (!capture.capturable()) {
                return;
            }
            capturableDifferentTarget = true;
        }
        int accentRgb = status.rgb();
        if (boxPreview != null && boxPreview.tooLarge()) {
            accentRgb = CompatibilityStatus.INCOMPATIBLE.rgb();
        } else if (boxPreview != null && boxPreview.totalApplicable() > 0 && status == CompatibilityStatus.INCOMPATIBLE) {
            accentRgb = CompatibilityStatus.COMPATIBLE.rgb();
        }

        Component header = statusHeader(status);
        List<Line> bodyLines = new ArrayList<>();

        // Optional 3D Box Select preview summary
        if (boxPreview != null) {
            String dims = boxPreview.sizeX() + "\u00D7" + boxPreview.sizeY() + "\u00D7" + boxPreview.sizeZ();
            if (boxPreview.tooLarge()) {
                Component warn = Component.translatable(
                    "message.config_brush.box_too_large",
                    ClientPreviewCache.MAX_PREVIEW_VOLUME
                );
                String text = truncate(font, warn.getString() + " (" + dims + ")", MAX_CONTENT_WIDTH);
                bodyLines.add(new Line(Component.literal(text), 0xFFFF6B6B));
            } else {
                Component boxText = Component.translatable(
                    "hud.config_brush.diff.box_preview",
                    boxPreview.totalApplicable()
                );
                String text = truncate(font, boxText.getString() + " (" + dims + ")", MAX_CONTENT_WIDTH);
                int boxColor = boxPreview.totalApplicable() > 0 ? 0xFF6EF2BE : 0xFFB0B8C5;
                bodyLines.add(new Line(Component.literal(text), boxColor));
            }
        }

        // Up to 4 field changes
        List<ConfigDiff.DiffEntry> changes = diff.changes();
        int shownChanges = Math.min(changes.size(), MAX_CHANGES_SHOWN);
        for (int i = 0; i < shownChanges; i++) {
            ConfigDiff.DiffEntry entry = changes.get(i);
            String formatted = entry.key() + ": " + entry.beforeValue() + " \u2192 " + entry.afterValue();
            bodyLines.add(new Line(Component.literal(truncate(font, formatted, MAX_CONTENT_WIDTH)), 0xFFD9E1EE));
        }
        if (changes.size() > MAX_CHANGES_SHOWN) {
            int more = changes.size() - MAX_CHANGES_SHOWN;
            bodyLines.add(new Line(Component.literal("+" + more + "..."), 0xFF8B95A8));
        }

        // Missing consumable warnings
        List<ConfigDiff.MissingConsumable> missingList = diff.missingConsumables();
        int shownMissing = Math.min(missingList.size(), MAX_MISSING_SHOWN);
        for (int i = 0; i < shownMissing; i++) {
            ConfigDiff.MissingConsumable missing = missingList.get(i);
            String itemName = resolveRequirementName(missing.requirement());
            Component warn = Component.translatable(
                "hud.config_brush.diff.missing_item",
                itemName,
                missing.shortfall()
            );
            String truncatedWarn = truncate(font, warn.getString(), MAX_CONTENT_WIDTH);
            bodyLines.add(new Line(Component.literal(truncatedWarn), 0xFFFFC14D));
        }

        if (capturableDifferentTarget && bodyLines.isEmpty()) {
            Component hint = Component.translatable("hud.config_brush.diff.sneak_to_copy");
            bodyLines.add(new Line(Component.literal(truncate(font, hint.getString(), MAX_CONTENT_WIDTH)), 0xFF9AA5B8));
        }

        renderCard(guiGraphics, font, header, accentRgb, status.rgb(), bodyLines);
    }

    private static void renderCard(
        GuiGraphics guiGraphics,
        Font font,
        Component header,
        int accentRgb,
        int dotRgb,
        List<Line> bodyLines
    ) {
        // Compute card geometry (body lines are already bounded to MAX_CONTENT_WIDTH)
        int headerW = 10 + font.width(header); // 6px dot + 4px gap + header text
        int contentW = headerW;
        for (Line line : bodyLines) {
            contentW = Math.max(contentW, font.width(line.text()));
        }

        int cardW = contentW + PADDING_X * 2 + 2;
        int totalLines = 1 + bodyLines.size();
        int cardH = PADDING_Y * 2 + totalLines * LINE_HEIGHT - 1;

        int guiW = guiGraphics.guiWidth();
        int guiH = guiGraphics.guiHeight();
        int x = guiW / 2 + 14;
        int y = guiH / 2 - cardH / 2;
        if (x + cardW > guiW - 6) {
            x = Math.max(6, guiW / 2 - 14 - cardW);
        }
        y = Math.max(6, Math.min(y, guiH - cardH - 6));

        // Dark-glass card backdrop + border + left status bar
        guiGraphics.fill(x, y, x + cardW, y + cardH, 0xCC11151F);
        guiGraphics.renderOutline(x, y, cardW, cardH, 0x44FFFFFF);
        guiGraphics.fill(x + 1, y + 1, x + 3, y + cardH - 1, 0xFF000000 | accentRgb);

        // Status dot + header
        int textX = x + PADDING_X + 2;
        int cursorY = y + PADDING_Y;
        guiGraphics.fill(textX, cursorY + 2, textX + 5, cursorY + 7, 0xFF000000 | dotRgb);
        guiGraphics.drawString(font, header, textX + 9, cursorY, 0xFF000000 | brighten(dotRgb), false);
        cursorY += LINE_HEIGHT;

        // Body lines
        for (Line line : bodyLines) {
            guiGraphics.drawString(font, line.text(), textX, cursorY, line.color(), false);
            cursorY += LINE_HEIGHT;
        }
    }

    private static Component statusHeader(CompatibilityStatus status) {
        return switch (status) {
            case COMPATIBLE -> Component.translatable("hud.config_brush.diff.compatible");
            case NO_CHANGE -> Component.translatable("hud.config_brush.diff.no_change");
            case PARTIAL_MISSING_ITEM -> Component.translatable("hud.config_brush.diff.partial");
            case INCOMPATIBLE, REJECTED_NO_PERMISSION -> Component.translatable("hud.config_brush.diff.incompatible");
        };
    }

    private static String resolveRequirementName(ConsumableRequirement req) {
        if (req.isTag()) {
            return "#" + req.itemOrTagId().getPath();
        }
        Optional<Item> itemOpt = BuiltInRegistries.ITEM.getOptional(req.itemOrTagId());
        if (itemOpt.isPresent() && itemOpt.get() != Items.AIR) {
            return itemOpt.get().getDescription().getString();
        }
        return req.itemOrTagId().getPath();
    }

    private static String truncate(Font font, String text, int maxWidth) {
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

    private static int brighten(int rgb) {
        int r = Math.min(255, ((rgb >>> 16) & 0xFF) + 32);
        int g = Math.min(255, ((rgb >>> 8) & 0xFF) + 32);
        int b = Math.min(255, (rgb & 0xFF) + 32);
        return (r << 16) | (g << 8) | b;
    }
}
