package com.oritong.configbrush.api;

import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;

/**
 * Execution options passed into adapter preview and apply operations.
 */
public record ApplyOptions(
    boolean applyConsumables,
    boolean relativeFacing,
    boolean creativeMode,
    boolean dryRun,
    @Nullable Direction clickedFace
) {
    public static ApplyOptions of(
        boolean applyConsumables,
        boolean relativeFacing,
        boolean creativeMode,
        @Nullable Direction clickedFace
    ) {
        return new ApplyOptions(applyConsumables, relativeFacing, creativeMode, false, clickedFace);
    }

    public static ApplyOptions preview(
        boolean applyConsumables,
        boolean relativeFacing,
        boolean creativeMode,
        @Nullable Direction clickedFace
    ) {
        return new ApplyOptions(applyConsumables, relativeFacing, creativeMode, true, clickedFace);
    }

    public static ApplyOptions virtualOnly(@Nullable Direction clickedFace) {
        return new ApplyOptions(false, false, false, false, clickedFace);
    }
}
