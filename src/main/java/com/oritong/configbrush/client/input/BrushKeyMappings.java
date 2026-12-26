package com.oritong.configbrush.client.input;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyModifier;
import org.lwjgl.glfw.GLFW;

/**
 * Keybindings for Universal Config Brush (Left Alt radial menu, Ctrl+Z unified undo).
 */
public final class BrushKeyMappings {
    public static final String CATEGORY = "key.categories.config_brush";

    public static final KeyMapping RADIAL_MENU = new KeyMapping(
        "key.config_brush.radial_menu",
        KeyConflictContext.IN_GAME,
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_LEFT_ALT,
        CATEGORY
    );

    public static final KeyMapping UNDO = new KeyMapping(
        "key.config_brush.undo",
        KeyConflictContext.IN_GAME,
        KeyModifier.CONTROL,
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_Z,
        CATEGORY
    );

    private BrushKeyMappings() {
    }

    public static void register(RegisterKeyMappingsEvent event) {
        event.register(RADIAL_MENU);
        event.register(UNDO);
    }

    /**
     * Checks physical GLFW hold state of the bound radial key so simultaneously pressing
     * Ctrl (for Ctrl+Z undo while the radial is open) never drops the Left Alt hold state.
     */
    public static boolean isRadialKeyHeld(Minecraft mc) {
        InputConstants.Key key = RADIAL_MENU.getKey();
        if (key.equals(InputConstants.UNKNOWN)) {
            return false;
        }
        long window = mc.getWindow().getWindow();
        boolean keyPressed;
        if (key.getType() == InputConstants.Type.KEYSYM) {
            keyPressed = InputConstants.isKeyDown(window, key.getValue());
        } else if (key.getType() == InputConstants.Type.MOUSE) {
            keyPressed = GLFW.glfwGetMouseButton(window, key.getValue()) == GLFW.GLFW_PRESS;
        } else {
            keyPressed = RADIAL_MENU.isDown();
        }
        if (!keyPressed) {
            return false;
        }
        KeyModifier modifier = RADIAL_MENU.getKeyModifier();
        if (modifier != KeyModifier.NONE) {
            return isModifierHeld(modifier);
        }
        return true;
    }

    /**
     * Raw GLFW key-edge check for Undo (default Ctrl+Z) that tolerates extra held modifiers
     * such as Left Alt while the radial menu is open.
     */
    public static boolean isUndoKeyPress(InputEvent.Key event) {
        if (event.getAction() != GLFW.GLFW_PRESS) {
            return false;
        }
        InputConstants.Key key = UNDO.getKey();
        if (key.equals(InputConstants.UNKNOWN) || key.getType() != InputConstants.Type.KEYSYM) {
            return false;
        }
        if (event.getKey() != key.getValue()) {
            return false;
        }
        KeyModifier modifier = UNDO.getKeyModifier();
        int mods = event.getModifiers();
        return switch (modifier) {
            case CONTROL -> (mods & GLFW.GLFW_MOD_CONTROL) != 0 || Screen.hasControlDown();
            case SHIFT -> (mods & GLFW.GLFW_MOD_SHIFT) != 0 || Screen.hasShiftDown();
            case ALT -> (mods & GLFW.GLFW_MOD_ALT) != 0 || Screen.hasAltDown();
            case NONE -> true;
        };
    }

    private static boolean isModifierHeld(KeyModifier modifier) {
        return switch (modifier) {
            case CONTROL -> Screen.hasControlDown();
            case SHIFT -> Screen.hasShiftDown();
            case ALT -> Screen.hasAltDown();
            case NONE -> true;
        };
    }
}
