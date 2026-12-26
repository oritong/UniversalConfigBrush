package com.oritong.configbrush.api;

/**
 * Logical audio cues sent from server to client for layered sound feedback.
 */
public enum BrushSoundCue {
    NONE,
    CAPTURE,
    APPLY_SINGLE,
    APPLY_DRAG,
    APPLY_BOX,
    SKIP_NO_CHANGE,
    MISSING_CONSUMABLE,
    FAILED,
    UNDO,
    MODE_SWITCH,
    PRESET_SWITCH,
    PRESET_SAVE,
    PRESET_DELETE,
    CLEAR_ACTIVE,
    BOX_ANCHOR_SET,
    BOX_ANCHOR_CANCEL
}
