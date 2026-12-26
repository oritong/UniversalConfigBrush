package com.oritong.configbrush.api;

import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;

/**
 * Horizontal relative facing mapper shared across adapters.
 */
public final class RelativeFacingUtil {
    private RelativeFacingUtil() {
    }

    /**
     * Rotates {@code original} horizontally by the clockwise delta from {@code sourceFacing}
     * to {@code targetFacing}. Vertical directions (UP/DOWN) are preserved unchanged.
     */
    public static Direction remap(
        Direction original,
        @Nullable Direction sourceFacing,
        @Nullable Direction targetFacing
    ) {
        if (original == null
            || original.getAxis().isVertical()
            || sourceFacing == null
            || targetFacing == null
            || sourceFacing.getAxis().isVertical()
            || targetFacing.getAxis().isVertical()
            || sourceFacing == targetFacing) {
            return original;
        }
        int deltaCw = Math.floorMod(targetFacing.get2DDataValue() - sourceFacing.get2DDataValue(), 4);
        int remapped2D = Math.floorMod(original.get2DDataValue() + deltaCw, 4);
        return Direction.from2DDataValue(remapped2D);
    }

    /**
     * Converts an absolute world direction into a machine-relative direction (relative to NORTH as FRONT).
     */
    public static Direction toRelative(Direction worldDirection, @Nullable Direction machineFacing) {
        return remap(worldDirection, machineFacing, Direction.NORTH);
    }

    /**
     * Converts a machine-relative direction (relative to NORTH as FRONT) back to world space.
     */
    public static Direction fromRelative(Direction relativeDirection, @Nullable Direction machineFacing) {
        return remap(relativeDirection, Direction.NORTH, machineFacing);
    }
}
