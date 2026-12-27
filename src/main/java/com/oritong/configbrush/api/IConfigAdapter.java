package com.oritong.configbrush.api;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Version-neutral configuration adapter contract.
 * Adapters should only read and write {@link BrushConfigData} and {@link ConsumableRequirement}
 * without depending directly on Minecraft's item component storage.
 */
public interface IConfigAdapter {
    int PRIORITY_NATIVE_MOD = 1000;
    int PRIORITY_COMMON_LIB = 500;
    int PRIORITY_VANILLA = 300;
    int PRIORITY_DATAPACK_MIN = 100;
    int PRIORITY_DATAPACK_MAX = 199;

    ResourceLocation id();

    default int priority() {
        return PRIORITY_NATIVE_MOD;
    }

    /**
     * Zero-side-effect, low-overhead check safe for client crosshair preview.
     */
    boolean supports(BrushContext ctx);

    /**
     * Optional world-space bounding boxes for sub-block targets (such as AE2 cable bus parts).
     * Returning an empty list falls back to the full 1x1x1 block bounding box.
     */
    default List<AABB> getPreviewBoxes(BrushContext ctx) {
        return List.of();
    }

    /**
     * Optional cache key distinguishing sub-block targets within the same {@code BlockPos}
     * (e.g. different sides of a multipart cable bus). Defaults to {@link BrushContext#clickedFace()}.
     */
    default @Nullable Object previewTargetKey(BrushContext ctx) {
        return ctx.clickedFace();
    }

    /**
     * Zero-side-effect check for whether the exact block or sub-block target under {@code ctx}
     * can currently be captured via Sneak + Right-Click (used for Sneak capture preview).
     */
    default boolean canCapturePreview(BrushContext ctx) {
        return supports(ctx);
    }

    /**
     * Human-readable label for the exact block or sub-block target under {@code ctx}
     * (e.g. an AE2 panel part name or MI pipe item name) shown in Sneak capture preview.
     */
    default String previewTargetLabel(BrushContext ctx) {
        return ctx.state().getBlock().getName().getString();
    }

    /**
     * Checks whether {@code data} captured by this adapter can be applied to {@code targetCtx}.
     * Enforces adapter identity, target support, and namespace compatibility by default.
     */
    default boolean isCompatibleTarget(BrushContext targetCtx, BrushConfigData data) {
        if (targetCtx == null || data == null) {
            return false;
        }
        if (!id().equals(data.adapterId())) {
            return false;
        }
        if (!supports(targetCtx)) {
            return false;
        }
        return isCompatibleNamespace(targetCtx.blockId().getNamespace(), data.sourceBlockId().getNamespace());
    }

    /**
     * Defines whether two block namespaces may exchange configs under this adapter.
     * Defaults to strict same-namespace matching.
     */
    default boolean isCompatibleNamespace(String targetNamespace, String sourceNamespace) {
        return Objects.equals(targetNamespace, sourceNamespace);
    }

    Optional<BrushConfigData> capture(BrushContext ctx);

    ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options);

    ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options);

    /**
     * Transactional apply overload receiving an anti-dupe {@link IConsumableProvider}.
     * Adapters that install physical upgrades/covers/consumables should override this method.
     */
    default ApplyResult apply(
        BrushContext ctx,
        BrushConfigData data,
        ApplyOptions options,
        IConsumableProvider consumables
    ) {
        return apply(ctx, data, options);
    }

    /**
     * Extracts previously inserted consumables from the target machine during undo.
     * Implementations should only return real ItemStacks actually removed from the machine.
     */
    default List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        return List.of();
    }

    /**
     * Restores a previous configuration snapshot during undo, physically extracting any
     * remaining consumables first and delivering them to {@code refundConsumer}.
     */
    default boolean restoreFromUndo(
        BrushContext ctx,
        @Nullable BrushConfigData previousConfig,
        List<ConsumedDelta> deltas,
        Consumer<ItemStack> refundConsumer
    ) {
        if (deltas != null && !deltas.isEmpty()) {
            List<ItemStack> extracted = extractConsumablesForUndo(ctx, deltas);
            for (ItemStack stack : extracted) {
                if (stack != null && !stack.isEmpty()) {
                    refundConsumer.accept(stack);
                }
            }
        }
        if (previousConfig == null) {
            return true;
        }
        ApplyResult restored = apply(
            ctx.refreshed(),
            previousConfig,
            ApplyOptions.virtualOnly(ctx.clickedFace()),
            IConsumableProvider.empty()
        );
        return restored.status() != CompatibilityStatus.INCOMPATIBLE
            && restored.status() != CompatibilityStatus.REJECTED_NO_PERMISSION;
    }

    /**
     * Helper ensuring BlockEntity persistence and client chunk sync after mutations.
     */
    default void markDirtyAndSync(BrushContext ctx) {
        BlockEntity be = ctx.level().getBlockEntity(ctx.pos());
        if (be != null) {
            be.setChanged();
        }
        BlockState current = ctx.level().getBlockState(ctx.pos());
        ctx.level().sendBlockUpdated(ctx.pos(), ctx.state(), current, Block.UPDATE_ALL);
    }
}
