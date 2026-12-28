package com.oritong.configbrush.api;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * Outcome of applying a {@link BrushConfigData} to a target block.
 */
public record ApplyResult(
    CompatibilityStatus status,
    boolean modified,
    @Nullable BrushConfigData previousSnapshot,
    List<ConsumedDelta> consumedDeltas,
    List<ConfigDiff.MissingConsumable> missingConsumables,
    String message
) {
    public ApplyResult {
        Objects.requireNonNull(status, "status must not be null");
        consumedDeltas = consumedDeltas == null ? List.of() : List.copyOf(consumedDeltas);
        missingConsumables = missingConsumables == null ? List.of() : List.copyOf(missingConsumables);
        message = message == null ? "" : message;
    }

    public static ApplyResult success(
        @Nullable BrushConfigData previousSnapshot,
        List<ConsumedDelta> consumedDeltas,
        String message
    ) {
        return new ApplyResult(CompatibilityStatus.COMPATIBLE, true, previousSnapshot, consumedDeltas, List.of(), message);
    }

    public static ApplyResult success(@Nullable BrushConfigData previousSnapshot, String message) {
        return success(previousSnapshot, List.of(), message);
    }

    public static ApplyResult partial(
        @Nullable BrushConfigData previousSnapshot,
        List<ConsumedDelta> consumedDeltas,
        List<ConfigDiff.MissingConsumable> missingConsumables,
        String message
    ) {
        return new ApplyResult(
            CompatibilityStatus.PARTIAL_MISSING_ITEM,
            true,
            previousSnapshot,
            consumedDeltas,
            missingConsumables,
            message
        );
    }

    public static ApplyResult noChange(String message) {
        return new ApplyResult(CompatibilityStatus.NO_CHANGE, false, null, List.of(), List.of(), message);
    }

    public static ApplyResult incompatible(String message) {
        return new ApplyResult(CompatibilityStatus.INCOMPATIBLE, false, null, List.of(), List.of(), message);
    }

    public static ApplyResult rejected(String message) {
        return new ApplyResult(CompatibilityStatus.REJECTED_NO_PERMISSION, false, null, List.of(), List.of(), message);
    }
}
