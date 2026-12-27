package com.oritong.configbrush.client.render;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.CompatibilityStatus;
import com.oritong.configbrush.api.ConfigAdapterRegistry;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Client-side 3-tick cache for zero-side-effect {@link ConfigDiff} crosshair previews and
 * bounded 3D box-select previews, shared by {@link WorldPreviewRenderer} and
 * {@link com.oritong.configbrush.client.hud.CrosshairDiffHudLayer}.
 */
public final class ClientPreviewCache {
    public static final int CACHE_TTL_TICKS = 3;
    public static final int MAX_PREVIEW_SIDE = 16;
    public static final int MAX_PREVIEW_VOLUME = 512;

    public record HoveredPreview(ConfigDiff diff, List<AABB> previewBoxes) {
        public HoveredPreview {
            previewBoxes = previewBoxes == null ? List.of() : List.copyOf(previewBoxes);
        }
    }

    public record CapturePreview(boolean capturable, String targetLabel, List<AABB> previewBoxes) {
        public static final CapturePreview NONE = new CapturePreview(false, "", List.of());

        public CapturePreview {
            targetLabel = targetLabel == null ? "" : targetLabel;
            previewBoxes = previewBoxes == null ? List.of() : List.copyOf(previewBoxes);
        }
    }

    public record BoxBlockEntry(BlockPos pos, CompatibilityStatus status) {
    }

    public record BoxPreviewSnapshot(
        BlockPos anchorA,
        BlockPos anchorB,
        int sizeX,
        int sizeY,
        int sizeZ,
        long volume,
        boolean tooLarge,
        List<BoxBlockEntry> applicableBlocks,
        int compatibleCount,
        int partialCount,
        int noChangeCount
    ) {
        public int totalApplicable() {
            return compatibleCount + partialCount;
        }
    }

    // Single-target crosshair preview cache
    private static long singleCachedTick = Long.MIN_VALUE;
    private static @Nullable BlockPos singlePos;
    private static @Nullable BlockState singleState;
    private static @Nullable Direction singleFace;
    private static @Nullable Object singleTargetKey;
    private static int singleConfigHash;
    private static boolean singleApplyConsumables;
    private static boolean singleRelativeFacing;
    private static boolean singleCreative;
    private static @Nullable HoveredPreview singlePreview;

    // Sneak capture preview cache
    private static long captureCachedTick = Long.MIN_VALUE;
    private static @Nullable BlockPos capturePos;
    private static @Nullable BlockState captureState;
    private static @Nullable Direction captureFace;
    private static @Nullable Object captureTargetKey;
    private static @Nullable CapturePreview capturePreview;

    // Box-select preview cache
    private static long boxCachedTick = Long.MIN_VALUE;
    private static @Nullable BlockPos boxAnchorA;
    private static @Nullable BlockPos boxAnchorB;
    private static @Nullable Direction boxFace;
    private static int boxConfigHash;
    private static boolean boxApplyConsumables;
    private static boolean boxRelativeFacing;
    private static boolean boxCreative;
    private static @Nullable BoxPreviewSnapshot boxSnapshot;

    private ClientPreviewCache() {
    }

    public static void invalidate() {
        singleCachedTick = Long.MIN_VALUE;
        singlePreview = null;
        captureCachedTick = Long.MIN_VALUE;
        capturePreview = null;
        boxCachedTick = Long.MIN_VALUE;
        boxSnapshot = null;
    }

    public static ConfigDiff getHoveredDiff(
        Level level,
        Player player,
        BlockPos pos,
        Direction clickedFace,
        BrushStorageComponent storage,
        BrushConfigData config
    ) {
        return getHoveredPreview(level, player, pos, clickedFace, null, storage, config).diff();
    }

    public static ConfigDiff getHoveredDiff(
        Level level,
        Player player,
        BlockPos pos,
        Direction clickedFace,
        @Nullable Vec3 hitLocation,
        BrushStorageComponent storage,
        BrushConfigData config
    ) {
        return getHoveredPreview(level, player, pos, clickedFace, hitLocation, storage, config).diff();
    }

    public static HoveredPreview getHoveredPreview(
        Level level,
        Player player,
        BlockPos pos,
        Direction clickedFace,
        @Nullable Vec3 hitLocation,
        BrushStorageComponent storage,
        BrushConfigData config
    ) {
        long now = level.getGameTime();
        BlockState state = level.getBlockState(pos);
        int configHash = computeConfigHash(config);
        boolean applyConsumables = storage.applyConsumables();
        boolean relativeFacing = storage.relativeFacing();
        boolean creative = player.getAbilities().instabuild;

        BrushContext baseCtx = new BrushContext(
            level,
            pos.immutable(),
            state,
            level.getBlockEntity(pos),
            player,
            clickedFace,
            extractSourceFacing(config),
            hitLocation
        );
        Optional<IConfigAdapter> sourceAdapterOpt = ConfigAdapterRegistry.get().getById(config.adapterId());
        Object targetKey = resolveTargetKey(sourceAdapterOpt.orElse(null), baseCtx, clickedFace);

        if (singlePreview != null
            && now >= singleCachedTick
            && (now - singleCachedTick) < CACHE_TTL_TICKS
            && pos.equals(singlePos)
            && state == singleState
            && clickedFace == singleFace
            && Objects.equals(targetKey, singleTargetKey)
            && configHash == singleConfigHash
            && applyConsumables == singleApplyConsumables
            && relativeFacing == singleRelativeFacing
            && creative == singleCreative) {
            return singlePreview;
        }

        ConfigDiff diff = evaluateDiff(baseCtx, config, applyConsumables, relativeFacing, creative);
        List<AABB> previewBoxes = resolvePreviewBoxes(sourceAdapterOpt.orElse(null), baseCtx);
        HoveredPreview computed = new HoveredPreview(diff, previewBoxes);

        singleCachedTick = now;
        singlePos = pos.immutable();
        singleState = state;
        singleFace = clickedFace;
        singleTargetKey = targetKey;
        singleConfigHash = configHash;
        singleApplyConsumables = applyConsumables;
        singleRelativeFacing = relativeFacing;
        singleCreative = creative;
        singlePreview = computed;
        return computed;
    }

    public static CapturePreview getCapturePreview(
        Level level,
        Player player,
        BlockPos pos,
        Direction clickedFace,
        @Nullable Vec3 hitLocation
    ) {
        long now = level.getGameTime();
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return CapturePreview.NONE;
        }
        BrushContext ctx = BrushContext.of(level, pos.immutable(), player, clickedFace, hitLocation);
        Optional<IConfigAdapter> adapterOpt = ConfigAdapterRegistry.get().findAdapter(ctx, id -> false);
        IConfigAdapter adapter = adapterOpt.orElse(null);
        Object targetKey = resolveTargetKey(adapter, ctx, clickedFace);

        if (capturePreview != null
            && now >= captureCachedTick
            && (now - captureCachedTick) < CACHE_TTL_TICKS
            && pos.equals(capturePos)
            && state == captureState
            && clickedFace == captureFace
            && Objects.equals(targetKey, captureTargetKey)) {
            return capturePreview;
        }

        CapturePreview computed = CapturePreview.NONE;
        if (adapter != null && safeCanCapturePreview(adapter, ctx)) {
            String label = safePreviewTargetLabel(adapter, ctx);
            List<AABB> boxes = resolvePreviewBoxes(adapter, ctx);
            computed = new CapturePreview(true, label, boxes);
        }

        captureCachedTick = now;
        capturePos = pos.immutable();
        captureState = state;
        captureFace = clickedFace;
        captureTargetKey = targetKey;
        capturePreview = computed;
        return computed;
    }

    private static boolean safeCanCapturePreview(IConfigAdapter adapter, BrushContext ctx) {
        try {
            return adapter.canCapturePreview(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String safePreviewTargetLabel(IConfigAdapter adapter, BrushContext ctx) {
        try {
            String label = adapter.previewTargetLabel(ctx);
            if (label != null && !label.isEmpty()) {
                return label;
            }
        } catch (Throwable ignored) {
        }
        return ctx.state().getBlock().getName().getString();
    }

    public static BoxPreviewSnapshot getBoxPreview(
        Level level,
        Player player,
        BlockPos anchorA,
        BlockPos anchorB,
        Direction clickedFace,
        BrushStorageComponent storage,
        BrushConfigData config
    ) {
        long now = level.getGameTime();
        int configHash = computeConfigHash(config);
        boolean applyConsumables = storage.applyConsumables();
        boolean relativeFacing = storage.relativeFacing();
        boolean creative = player.getAbilities().instabuild;

        if (boxSnapshot != null
            && now >= boxCachedTick
            && (now - boxCachedTick) < CACHE_TTL_TICKS
            && anchorA.equals(boxAnchorA)
            && anchorB.equals(boxAnchorB)
            && clickedFace == boxFace
            && configHash == boxConfigHash
            && applyConsumables == boxApplyConsumables
            && relativeFacing == boxRelativeFacing
            && creative == boxCreative) {
            return boxSnapshot;
        }

        BoxPreviewSnapshot computed = evaluateBoxPreview(
            level, player, anchorA, anchorB, clickedFace, config, applyConsumables, relativeFacing, creative
        );
        boxCachedTick = now;
        boxAnchorA = anchorA.immutable();
        boxAnchorB = anchorB.immutable();
        boxFace = clickedFace;
        boxConfigHash = configHash;
        boxApplyConsumables = applyConsumables;
        boxRelativeFacing = relativeFacing;
        boxCreative = creative;
        boxSnapshot = computed;
        return computed;
    }

    private static BoxPreviewSnapshot evaluateBoxPreview(
        Level level,
        Player player,
        BlockPos anchorA,
        BlockPos anchorB,
        Direction clickedFace,
        BrushConfigData config,
        boolean applyConsumables,
        boolean relativeFacing,
        boolean creative
    ) {
        int sizeX = Math.abs(anchorA.getX() - anchorB.getX()) + 1;
        int sizeY = Math.abs(anchorA.getY() - anchorB.getY()) + 1;
        int sizeZ = Math.abs(anchorA.getZ() - anchorB.getZ()) + 1;
        long volume = (long) sizeX * (long) sizeY * (long) sizeZ;
        boolean tooLarge = sizeX > MAX_PREVIEW_SIDE
            || sizeY > MAX_PREVIEW_SIDE
            || sizeZ > MAX_PREVIEW_SIDE
            || volume > MAX_PREVIEW_VOLUME;

        if (tooLarge) {
            return new BoxPreviewSnapshot(
                anchorA.immutable(),
                anchorB.immutable(),
                sizeX, sizeY, sizeZ, volume,
                true,
                List.of(),
                0, 0, 0
            );
        }

        List<BoxBlockEntry> applicable = new ArrayList<>();
        int compatibleCount = 0;
        int partialCount = 0;
        int noChangeCount = 0;

        for (BlockPos cursor : BlockPos.betweenClosed(anchorA, anchorB)) {
            BlockState state = level.getBlockState(cursor);
            if (state.isAir()) {
                continue;
            }
            BlockPos immutable = cursor.immutable();
            BrushContext baseCtx = new BrushContext(
                level,
                immutable,
                state,
                level.getBlockEntity(immutable),
                player,
                clickedFace,
                extractSourceFacing(config),
                null
            );
            ConfigDiff diff = evaluateDiff(baseCtx, config, applyConsumables, relativeFacing, creative);
            switch (diff.status()) {
                case COMPATIBLE -> {
                    compatibleCount++;
                    applicable.add(new BoxBlockEntry(immutable, CompatibilityStatus.COMPATIBLE));
                }
                case PARTIAL_MISSING_ITEM -> {
                    partialCount++;
                    applicable.add(new BoxBlockEntry(immutable, CompatibilityStatus.PARTIAL_MISSING_ITEM));
                }
                case NO_CHANGE -> noChangeCount++;
                default -> {
                }
            }
        }

        return new BoxPreviewSnapshot(
            anchorA.immutable(),
            anchorB.immutable(),
            sizeX, sizeY, sizeZ, volume,
            false,
            List.copyOf(applicable),
            compatibleCount,
            partialCount,
            noChangeCount
        );
    }

    private static ConfigDiff evaluateDiff(
        BrushContext baseCtx,
        BrushConfigData config,
        boolean applyConsumables,
        boolean relativeFacing,
        boolean creative
    ) {
        if (baseCtx.state().isAir()) {
            return ConfigDiff.incompatible("");
        }
        ApplyOptions options = ApplyOptions.preview(applyConsumables, relativeFacing, creative, baseCtx.clickedFace());
        return ConfigAdapterRegistry.get().dispatchPreviewDiff(baseCtx, config, options, id -> false);
    }

    private static @Nullable Object resolveTargetKey(
        @Nullable IConfigAdapter sourceAdapter,
        BrushContext ctx,
        Direction fallbackFace
    ) {
        if (sourceAdapter != null) {
            try {
                return sourceAdapter.previewTargetKey(ctx);
            } catch (Throwable ignored) {
                return fallbackFace;
            }
        }
        return fallbackFace;
    }

    private static List<AABB> resolvePreviewBoxes(@Nullable IConfigAdapter sourceAdapter, BrushContext ctx) {
        IConfigAdapter adapter = sourceAdapter;
        if (adapter == null || !safeSupports(adapter, ctx)) {
            adapter = ConfigAdapterRegistry.get().findAdapter(ctx, id -> false).orElse(null);
        }
        if (adapter == null) {
            return List.of();
        }
        try {
            List<AABB> boxes = adapter.getPreviewBoxes(ctx);
            return boxes == null ? List.of() : boxes;
        } catch (Throwable ignored) {
            return List.of();
        }
    }

    private static boolean safeSupports(IConfigAdapter adapter, BrushContext ctx) {
        try {
            return adapter.supports(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static @Nullable Direction extractSourceFacing(BrushConfigData data) {
        CompoundTag payload = data.virtualPayload();
        if (payload.contains("source_facing", Tag.TAG_STRING)) {
            return Direction.byName(payload.getString("source_facing"));
        }
        return null;
    }

    private static int computeConfigHash(BrushConfigData config) {
        return Objects.hash(
            config.schemaVersion(),
            config.adapterId(),
            config.sourceBlockId(),
            config.displayLabel(),
            config.virtualPayload(),
            config.consumables()
        );
    }
}
