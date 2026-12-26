package com.oritong.configbrush.core.undo;

import com.oritong.chocomocha_core.api.registry.ChocoRegistries;
import com.oritong.chocomocha_core.api.registry.ModRegistry;
import com.oritong.chocomocha_core.api.registry.RegistryEntry;
import com.oritong.configbrush.ConfigBrushMod;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * Registers the strictly in-memory {@link PlayerUndoHistory} player attachment.
 * Intentionally does NOT call {@code .serialize(...)} so undo history never pollutes save files.
 */
public final class UndoAttachments {
    private static final ModRegistry<AttachmentType<?>> ATTACHMENT_TYPES =
        ChocoRegistries.of(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, ConfigBrushMod.MOD_ID);

    public static final RegistryEntry<AttachmentType<PlayerUndoHistory>> UNDO_HISTORY =
        ATTACHMENT_TYPES.register(
            "undo_history",
            () -> AttachmentType.builder(PlayerUndoHistory::new).build()
        );

    private UndoAttachments() {
    }

    public static void register() {
        ATTACHMENT_TYPES.register();
    }

    public static PlayerUndoHistory getHistory(Player player) {
        return player.getData(UNDO_HISTORY.get());
    }

    public static void clear(Player player) {
        if (player != null && player.hasData(UNDO_HISTORY.get())) {
            player.getData(UNDO_HISTORY.get()).clear();
        }
    }
}
