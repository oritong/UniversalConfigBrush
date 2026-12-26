package com.oritong.configbrush.api;

/**
 * Result / compatibility status for preview and application feedback.
 */
public enum CompatibilityStatus {
    COMPATIBLE(0x2EE59D),
    NO_CHANGE(0x9AA0A6),
    PARTIAL_MISSING_ITEM(0xFFB020),
    INCOMPATIBLE(0xFF5252),
    REJECTED_NO_PERMISSION(0xFF5252);

    private final int rgb;

    CompatibilityStatus(int rgb) {
        this.rgb = rgb;
    }

    public int rgb() {
        return rgb;
    }

    public int argb(int alpha) {
        return ((alpha & 0xFF) << 24) | (rgb & 0xFFFFFF);
    }

    public boolean isApplicable() {
        return this == COMPATIBLE || this == PARTIAL_MISSING_ITEM;
    }
}
