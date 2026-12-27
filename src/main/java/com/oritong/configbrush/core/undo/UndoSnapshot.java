package com.oritong.configbrush.core.undo;

import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.ConsumedDelta;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * Per-block (or sub-block part) snapshot stored inside a {@link WorldBatchUndo}.
 */
public record UndoSnapshot(
    BlockPos pos,
    ResourceLocation expectedBlockId,
    ResourceLocation adapterId,
    @Nullable BrushConfigData previousConfig,
    List<ConsumedDelta> itemDeltas,
    boolean creativeApplied,
    @Nullable Direction clickedFace,
    @Nullable Vec3 hitLocation
) {
    public UndoSnapshot {
        Objects.requireNonNull(pos, "pos must not be null");
        Objects.requireNonNull(expectedBlockId, "expectedBlockId must not be null");
        Objects.requireNonNull(adapterId, "adapterId must not be null");
        pos = pos.immutable();
        itemDeltas = itemDeltas == null ? List.of() : List.copyOf(itemDeltas);
    }

    public UndoSnapshot(
        BlockPos pos,
        ResourceLocation expectedBlockId,
        ResourceLocation adapterId,
        @Nullable BrushConfigData previousConfig,
        List<ConsumedDelta> itemDeltas,
        boolean creativeApplied
    ) {
        this(pos, expectedBlockId, adapterId, previousConfig, itemDeltas, creativeApplied, null, null);
    }
}
