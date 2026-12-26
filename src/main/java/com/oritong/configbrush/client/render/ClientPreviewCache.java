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
    private static int singleConfigHash;
    private static boolean singleApplyConsumables;
    private static boolean singleRelativeFacing;
    private static boolean singleCreative;
    private static @Nullable ConfigDiff singleDiff;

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
        singleDiff = null;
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
        long now = level.getGameTime();
        BlockState state = level.getBlockState(pos);
        int configHash = computeConfigHash(config);
        boolean applyConsumables = storage.applyConsumables();
        boolean relativeFacing = storage.relativeFacing();
        boolean creative = player.getAbilities().instabuild;

        if (singleDiff != null
            && now >= singleCachedTick
            && (now - singleCachedTick) < CACHE_TTL_TICKS
            && pos.equals(singlePos)
            && state == singleState
            && clickedFace == singleFace
            && configHash == singleConfigHash
            && applyConsumables == singleApplyConsumables
            && relativeFacing == singleRelativeFacing
            && creative == singleCreative) {
            return singleDiff;
        }

        ConfigDiff computed = evaluateDiff(
            level, pos, state, player, clickedFace, config, applyConsumables, relativeFacing, creative
        );
        singleCachedTick = now;
        singlePos = pos.immutable();
        singleState = state;
        singleFace = clickedFace;
        singleConfigHash = configHash;
        singleApplyConsumables = applyConsumables;
        singleRelativeFacing = relativeFacing;
        singleCreative = creative;
        singleDiff = computed;
        return computed;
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
            ConfigDiff diff = evaluateDiff(
                level, immutable, state, player, clickedFace, config, applyConsumables, relativeFacing, creative
            );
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
        Level level,
        BlockPos pos,
        BlockState state,
        Player player,
        Direction clickedFace,
        BrushConfigData config,
        boolean applyConsumables,
        boolean relativeFacing,
        boolean creative
    ) {
        if (state.isAir()) {
            return ConfigDiff.incompatible("");
        }

        BrushContext baseCtx = new BrushContext(
            level,
            pos.immutable(),
            state,
            level.getBlockEntity(pos),
            player,
            clickedFace,
            extractSourceFacing(config)
        );

        Optional<IConfigAdapter> adapterOpt = ConfigAdapterRegistry.get().findAdapter(baseCtx);
        if (adapterOpt.isEmpty()) {
            return ConfigDiff.incompatible("");
        }

        ApplyOptions options = ApplyOptions.preview(applyConsumables, relativeFacing, creative, clickedFace);
        try {
            ConfigDiff diff = adapterOpt.get().previewDiff(baseCtx, config, options);
            return diff == null ? ConfigDiff.incompatible("") : diff;
        } catch (Throwable ignored) {
            return ConfigDiff.incompatible("");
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
