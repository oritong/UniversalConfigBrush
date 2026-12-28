package com.oritong.configbrush.client.input;

import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.api.BrushMode;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.client.radial.RadialMenuController;
import com.oritong.configbrush.compat.modded.ae2.Ae2P2pMemoryCardBridge;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import com.oritong.configbrush.api.ConfigAdapterRegistry;
import com.oritong.configbrush.network.BrushNetwork;
import com.oritong.configbrush.network.C2SDragPaintPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Streams continuous right-click drag-paint strokes to the server in 2-tick batches under a
 * single {@code strokeId} so the entire drag merges into one unified undo entry.
 */
public final class DragPaintClientController {
    private static final int FLUSH_INTERVAL_TICKS = 2;

    private record VisitedTarget(BlockPos pos, @Nullable Object subTargetKey) {
    }

    private static boolean active = false;
    private static long strokeId = 0L;
    private static InteractionHand activeHand = InteractionHand.MAIN_HAND;
    private static final Set<VisitedTarget> visitedTargets = new HashSet<>();
    private static final List<C2SDragPaintPacket.Target> pendingTargets = new ArrayList<>();
    private static int ticksSinceFlush = 0;

    private DragPaintClientController() {
    }

    public static boolean isActive() {
        return active;
    }

    /**
     * Invoked immediately on initial right-click trigger in {@link BrushMode#DRAG_PAINT}
     * so the very first clicked block is captured without waiting for the next client tick.
     */
    public static void onUseTriggered(Minecraft mc, InteractionHand hand) {
        if (!active) {
            beginStroke(hand);
        } else if (activeHand != hand) {
            finishAndReset();
            beginStroke(hand);
        }
        sampleCrosshairTarget(mc);
        if (pendingTargets.size() >= C2SDragPaintPacket.MAX_TARGETS_PER_PACKET) {
            flushPending(false);
        }
    }

    public static void tick(Minecraft mc) {
        boolean environmentValid = mc.player != null
            && mc.level != null
            && mc.screen == null
            && !mc.isPaused()
            && !RadialMenuController.isOpen();

        InteractionHand heldHand = environmentValid ? BrushItemAccess.findHeldBrushHand(mc.player) : null;
        boolean canDrag = false;
        if (heldHand != null) {
            ItemStack brush = mc.player.getItemInHand(heldHand);
            BrushStorageComponent storage = BrushComponents.get(brush);
            canDrag = storage.mode() == BrushMode.DRAG_PAINT
                && storage.hasActiveConfig()
                && !mc.player.isShiftKeyDown()
                && mc.options.keyUse.isDown();
        }

        if (canDrag) {
            if (!active) {
                beginStroke(heldHand);
            } else if (activeHand != heldHand) {
                finishAndReset();
                beginStroke(heldHand);
            }

            sampleCrosshairTarget(mc);
            ticksSinceFlush++;

            if (pendingTargets.size() >= C2SDragPaintPacket.MAX_TARGETS_PER_PACKET
                || (ticksSinceFlush >= FLUSH_INTERVAL_TICKS && !pendingTargets.isEmpty())) {
                flushPending(false);
            }
        } else if (active) {
            finishAndReset();
        }
    }

    public static void cancelActiveStroke() {
        if (active) {
            finishAndReset();
        }
    }

    private static void beginStroke(InteractionHand hand) {
        active = true;
        strokeId = System.nanoTime();
        activeHand = hand;
        visitedTargets.clear();
        pendingTargets.clear();
        ticksSinceFlush = 0;
    }

    private static void sampleCrosshairTarget(Minecraft mc) {
        if (mc.level != null && mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = bhr.getBlockPos().immutable();
            Direction face = bhr.getDirection();
            Vec3 hitLocation = bhr.getLocation();

            if (Ae2P2pMemoryCardBridge.isAimingAtP2p(mc.level, pos, face, hitLocation)) {
                return;
            }
            Object subTargetKey = resolveSubTargetKey(mc, pos, face, hitLocation);
            if (visitedTargets.add(new VisitedTarget(pos, subTargetKey))) {
                pendingTargets.add(new C2SDragPaintPacket.Target(pos, face, hitLocation));
            }
        }
    }

    private static @Nullable Object resolveSubTargetKey(
        Minecraft mc,
        BlockPos pos,
        Direction face,
        Vec3 hitLocation
    ) {
        if (mc.level == null) {
            return null;
        }
        BrushContext ctx = BrushContext.of(mc.level, pos, mc.player, face, hitLocation);
        Optional<IConfigAdapter> adapterOpt = ConfigAdapterRegistry.get().findAdapter(ctx, id -> false);
        if (adapterOpt.isEmpty()) {
            return null;
        }
        try {
            return adapterOpt.get().previewTargetKey(ctx);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void flushPending(boolean finishStroke) {
        if (pendingTargets.isEmpty()) {
            if (finishStroke) {
                BrushNetwork.sendToServer(new C2SDragPaintPacket(strokeId, activeHand, List.of(), true));
            }
            ticksSinceFlush = 0;
            return;
        }

        int offset = 0;
        int total = pendingTargets.size();
        while (offset < total) {
            int end = Math.min(total, offset + C2SDragPaintPacket.MAX_TARGETS_PER_PACKET);
            boolean isFinalChunk = finishStroke && (end >= total);
            List<C2SDragPaintPacket.Target> batch = List.copyOf(pendingTargets.subList(offset, end));
            BrushNetwork.sendToServer(new C2SDragPaintPacket(strokeId, activeHand, batch, isFinalChunk));
            offset = end;
        }
        pendingTargets.clear();
        ticksSinceFlush = 0;
    }

    private static void finishAndReset() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) {
            flushPending(true);
        }
        active = false;
        strokeId = 0L;
        visitedTargets.clear();
        pendingTargets.clear();
        ticksSinceFlush = 0;
    }
}
