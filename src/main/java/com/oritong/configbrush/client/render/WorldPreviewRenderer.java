package com.oritong.configbrush.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.api.BrushMode;
import com.oritong.configbrush.api.CompatibilityStatus;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import com.oritong.configbrush.network.S2CBrushFeedbackPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Renders 3D world previews (hovered block/part compatibility outline, 3D box-select volume &
 * per-block compatible outlines) and 12-tick fading action flash highlights.
 */
public final class WorldPreviewRenderer {
    private static final int MAX_ACTIVE_HIGHLIGHTS = 256;
    private static final double BLOCK_INFLATE = 0.004D;
    private static final double BOX_INFLATE = 0.012D;
    private static final int CAPTURE_PREVIEW_RGB = 0x3DD9E8;

    private record ActiveHighlight(
        BlockPos pos,
        CompatibilityStatus status,
        long startTick,
        int durationTicks,
        @Nullable AABB customBox
    ) {
    }

    private static final List<ActiveHighlight> ACTIVE_HIGHLIGHTS = new ArrayList<>();

    private WorldPreviewRenderer() {
    }

    public static void addHighlights(List<S2CBrushFeedbackPacket.HighlightEntry> entries, long currentTick) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        for (S2CBrushFeedbackPacket.HighlightEntry entry : entries) {
            // Refresh existing entry at same pos & custom box so repeated strokes pulse cleanly.
            ACTIVE_HIGHLIGHTS.removeIf(existing ->
                existing.pos().equals(entry.pos()) && Objects.equals(existing.customBox(), entry.customBox())
            );
            if (ACTIVE_HIGHLIGHTS.size() >= MAX_ACTIVE_HIGHLIGHTS) {
                ACTIVE_HIGHLIGHTS.remove(0);
            }
            ACTIVE_HIGHLIGHTS.add(new ActiveHighlight(
                entry.pos(),
                entry.status(),
                currentTick,
                entry.durationTicks(),
                entry.customBox()
            ));
        }
    }

    public static void clearHighlights() {
        ACTIVE_HIGHLIGHTS.clear();
    }

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }

        long currentTick = mc.level.getGameTime();
        float partialTick = event.getPartialTick();

        ItemStack heldBrush = BrushItemAccess.findHeldBrushStack(mc.player);
        BrushStorageComponent storage = heldBrush.isEmpty() ? BrushStorageComponent.EMPTY : BrushComponents.get(heldBrush);
        Optional<BrushConfigData> activeConfigOpt = storage.activeConfig();

        BlockHitResult blockHit = (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK)
            ? bhr
            : null;

        boolean sneaking = mc.player.isShiftKeyDown();
        boolean hasCapturePreview = !heldBrush.isEmpty() && sneaking && blockHit != null;
        boolean hasHoverPreview = !heldBrush.isEmpty() && activeConfigOpt.isPresent() && blockHit != null;
        boolean hasBoxAnchorOnly = !heldBrush.isEmpty()
            && activeConfigOpt.isPresent()
            && storage.mode() == BrushMode.BOX_SELECT
            && storage.boxAnchorPos().isPresent();

        if (ACTIVE_HIGHLIGHTS.isEmpty() && !hasCapturePreview && !hasHoverPreview && !hasBoxAnchorOnly) {
            return;
        }

        // Gather boxes to draw in two clean passes: translucent fills first, crisp wireframes second.
        List<BoxDraw> fills = new ArrayList<>();
        List<BoxDraw> outlines = new ArrayList<>();

        // 1. Active fading flash highlights
        Iterator<ActiveHighlight> it = ACTIVE_HIGHLIGHTS.iterator();
        while (it.hasNext()) {
            ActiveHighlight highlight = it.next();
            float age = (float) (currentTick - highlight.startTick()) + partialTick;
            if (age < 0.0F) {
                age = 0.0F;
            }
            if (age >= highlight.durationTicks()) {
                it.remove();
                continue;
            }
            float t = 1.0F - Mth.clamp(age / (float) highlight.durationTicks(), 0.0F, 1.0F);
            float ease = t * t;
            AABB baseBox = highlight.customBox() != null ? highlight.customBox() : new AABB(highlight.pos());
            AABB box = baseBox.inflate(BLOCK_INFLATE + 0.004D * (1.0F - t));
            int rgb = highlight.status().rgb();
            fills.add(new BoxDraw(box, rgb, 0.30F * ease));
            outlines.add(new BoxDraw(box, rgb, 0.95F * ease));
        }

        // 2. Sneak capture preview (works with both empty and loaded brushes)
        if (hasCapturePreview) {
            BlockPos targetPos = blockHit.getBlockPos();
            ClientPreviewCache.CapturePreview capture = ClientPreviewCache.getCapturePreview(
                mc.level, mc.player, targetPos, blockHit.getDirection(), blockHit.getLocation()
            );
            if (capture.capturable()) {
                List<AABB> boxes = capture.previewBoxes();
                if (!boxes.isEmpty()) {
                    for (AABB partBox : boxes) {
                        AABB inflated = partBox.inflate(BLOCK_INFLATE);
                        fills.add(new BoxDraw(inflated, CAPTURE_PREVIEW_RGB, 0.15F));
                        outlines.add(new BoxDraw(inflated, CAPTURE_PREVIEW_RGB, 0.92F));
                    }
                } else {
                    AABB blockBox = new AABB(targetPos).inflate(BLOCK_INFLATE);
                    fills.add(new BoxDraw(blockBox, CAPTURE_PREVIEW_RGB, 0.15F));
                    outlines.add(new BoxDraw(blockBox, CAPTURE_PREVIEW_RGB, 0.92F));
                }
            }
        } else if (activeConfigOpt.isPresent() && !heldBrush.isEmpty()) {
            BrushConfigData activeConfig = activeConfigOpt.get();
            if (storage.mode() == BrushMode.BOX_SELECT && storage.boxAnchorPos().isPresent()) {
                BlockPos anchorA = storage.boxAnchorPos().get();
                if (blockHit != null) {
                    BlockPos anchorB = blockHit.getBlockPos();
                    ClientPreviewCache.BoxPreviewSnapshot preview = ClientPreviewCache.getBoxPreview(
                        mc.level, mc.player, anchorA, anchorB, blockHit.getDirection(), storage, activeConfig
                    );
                    AABB volumeBox = new AABB(
                        Math.min(anchorA.getX(), anchorB.getX()),
                        Math.min(anchorA.getY(), anchorB.getY()),
                        Math.min(anchorA.getZ(), anchorB.getZ()),
                        Math.max(anchorA.getX(), anchorB.getX()) + 1.0D,
                        Math.max(anchorA.getY(), anchorB.getY()) + 1.0D,
                        Math.max(anchorA.getZ(), anchorB.getZ()) + 1.0D
                    ).inflate(BOX_INFLATE);
                    if (preview.tooLarge()) {
                        int red = CompatibilityStatus.INCOMPATIBLE.rgb();
                        fills.add(new BoxDraw(volumeBox, red, 0.14F));
                        outlines.add(new BoxDraw(volumeBox, red, 0.90F));
                    } else {
                        int volumeColor = preview.totalApplicable() > 0
                            ? CompatibilityStatus.COMPATIBLE.rgb()
                            : CompatibilityStatus.NO_CHANGE.rgb();
                        fills.add(new BoxDraw(volumeBox, volumeColor, 0.08F));
                        outlines.add(new BoxDraw(volumeBox, volumeColor, 0.85F));

                        // Highlight anchor corner subtly so origin stays readable
                        AABB anchorBox = new AABB(anchorA).inflate(BLOCK_INFLATE + 0.002D);
                        outlines.add(new BoxDraw(anchorBox, 0x3DD9E8, 0.90F));

                        for (ClientPreviewCache.BoxBlockEntry entry : preview.applicableBlocks()) {
                            AABB blockBox = new AABB(entry.pos()).inflate(BLOCK_INFLATE);
                            int rgb = entry.status().rgb();
                            fills.add(new BoxDraw(blockBox, rgb, 0.16F));
                            outlines.add(new BoxDraw(blockBox, rgb, 0.82F));
                        }
                    }
                } else {
                    // Anchor set while aiming at air: highlight anchor corner
                    AABB anchorBox = new AABB(anchorA).inflate(BLOCK_INFLATE + 0.002D);
                    fills.add(new BoxDraw(anchorBox, 0x3DD9E8, 0.18F));
                    outlines.add(new BoxDraw(anchorBox, 0x3DD9E8, 0.90F));
                }
            } else if (blockHit != null) {
                BlockPos targetPos = blockHit.getBlockPos();
                ClientPreviewCache.HoveredPreview hovered = ClientPreviewCache.getHoveredPreview(
                    mc.level, mc.player, targetPos, blockHit.getDirection(), blockHit.getLocation(), storage, activeConfig
                );
                ConfigDiff diff = hovered.diff();
                boolean suppressBox = false;
                if (diff.status() == CompatibilityStatus.INCOMPATIBLE) {
                    ClientPreviewCache.CapturePreview capture = ClientPreviewCache.getCapturePreview(
                        mc.level, mc.player, targetPos, blockHit.getDirection(), blockHit.getLocation()
                    );
                    if (!capture.capturable()) {
                        suppressBox = true;
                    }
                }
                if (!suppressBox) {
                int rgb = diff.status().rgb();
                float fillAlpha = diff.status() == CompatibilityStatus.INCOMPATIBLE ? 0.07F : 0.14F;
                float lineAlpha = diff.status() == CompatibilityStatus.INCOMPATIBLE ? 0.65F : 0.92F;

                List<AABB> boxes = hovered.previewBoxes();
                if (!boxes.isEmpty()) {
                    for (AABB partBox : boxes) {
                        AABB inflated = partBox.inflate(BLOCK_INFLATE);
                        fills.add(new BoxDraw(inflated, rgb, fillAlpha));
                        outlines.add(new BoxDraw(inflated, rgb, lineAlpha));
                    }
                } else {
                    AABB blockBox = new AABB(targetPos).inflate(BLOCK_INFLATE);
                    fills.add(new BoxDraw(blockBox, rgb, fillAlpha));
                    outlines.add(new BoxDraw(blockBox, rgb, lineAlpha));
                }
                }
            }
        }

        if (fills.isEmpty() && outlines.isEmpty()) {
            return;
        }

        PoseStack poseStack = event.getPoseStack();
        Vec3 camPos = event.getCamera().getPosition();
        MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();

        poseStack.pushPose();
        poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

        if (!fills.isEmpty()) {
            VertexConsumer fillConsumer = bufferSource.getBuffer(RenderType.debugFilledBox());
            for (BoxDraw draw : fills) {
                LevelRenderer.addChainedFilledBoxVertices(
                    poseStack,
                    fillConsumer,
                    draw.box.minX, draw.box.minY, draw.box.minZ,
                    draw.box.maxX, draw.box.maxY, draw.box.maxZ,
                    draw.r(), draw.g(), draw.b(), draw.alpha
                );
            }
            bufferSource.endBatch(RenderType.debugFilledBox());
        }

        if (!outlines.isEmpty()) {
            VertexConsumer lineConsumer = bufferSource.getBuffer(RenderType.lines());
            for (BoxDraw draw : outlines) {
                LevelRenderer.renderLineBox(
                    poseStack,
                    lineConsumer,
                    draw.box.minX, draw.box.minY, draw.box.minZ,
                    draw.box.maxX, draw.box.maxY, draw.box.maxZ,
                    draw.r(), draw.g(), draw.b(), draw.alpha
                );
            }
            bufferSource.endBatch(RenderType.lines());
        }

        poseStack.popPose();
    }

    private record BoxDraw(AABB box, int rgb, float alpha) {
        float r() {
            return ((rgb >> 16) & 0xFF) / 255.0F;
        }

        float g() {
            return ((rgb >> 8) & 0xFF) / 255.0F;
        }

        float b() {
            return (rgb & 0xFF) / 255.0F;
        }
    }
}
