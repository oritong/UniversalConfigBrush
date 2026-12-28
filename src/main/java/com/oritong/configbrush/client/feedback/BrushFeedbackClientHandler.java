package com.oritong.configbrush.client.feedback;

import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.api.BrushSoundCue;
import com.oritong.configbrush.api.CompatibilityStatus;
import com.oritong.configbrush.client.render.BrushItemDecorator;
import com.oritong.configbrush.client.render.ClientPreviewCache;
import com.oritong.configbrush.client.render.WorldPreviewRenderer;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import com.oritong.configbrush.network.S2CBrushFeedbackPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Handles {@link S2CBrushFeedbackPacket} on the client: queues 12-tick 3D flash highlights,
 * spawns subtle vanilla feedback particles, plays pitch-layered vanilla sounds, and displays
 * localized ActionBar messages.
 */
public final class BrushFeedbackClientHandler {
    private static final int MAX_PARTICLE_BLOCKS = 24;

    private BrushFeedbackClientHandler() {
    }

    public static void handle(S2CBrushFeedbackPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }

        ClientPreviewCache.invalidate();

        // 1. Queue 3D world highlight flashes
        if (!packet.highlights().isEmpty()) {
            WorldPreviewRenderer.addHighlights(packet.highlights(), mc.level.getGameTime());
            spawnFeedbackParticles(mc.level, packet.soundCue(), packet.highlights());
        }

        // 2. Play layered vanilla sound feedback
        playSoundCue(mc, packet.soundCue(), packet.comboIndex());

        // 3. Display ActionBar message if present
        String key = packet.actionBarKey();
        if (key != null && !key.isEmpty()) {
            Component msg = buildActionBarComponent(mc, key, packet.actionBarArgs());
            mc.player.displayClientMessage(msg, true);
        }
    }

    private static void spawnFeedbackParticles(
        ClientLevel level,
        BrushSoundCue cue,
        List<S2CBrushFeedbackPacket.HighlightEntry> highlights
    ) {
        RandomSource random = level.random;
        int limit = Math.min(highlights.size(), MAX_PARTICLE_BLOCKS);
        int perBlock = limit > 8 ? 1 : 3;

        for (int i = 0; i < limit; i++) {
            S2CBrushFeedbackPacket.HighlightEntry entry = highlights.get(i);
            ParticleOptions particle = selectParticle(cue, entry.status());
            if (particle == null) {
                continue;
            }
            BlockPos pos = entry.pos();
            for (int p = 0; p < perBlock; p++) {
                double px = pos.getX() + 0.15D + random.nextDouble() * 0.70D;
                double py = pos.getY() + 0.25D + random.nextDouble() * 0.70D;
                double pz = pos.getZ() + 0.15D + random.nextDouble() * 0.70D;
                double vx = (random.nextDouble() - 0.5D) * 0.04D;
                double vy = 0.02D + random.nextDouble() * 0.04D;
                double vz = (random.nextDouble() - 0.5D) * 0.04D;
                level.addParticle(particle, px, py, pz, vx, vy, vz);
            }
        }
    }

    private static ParticleOptions selectParticle(BrushSoundCue cue, CompatibilityStatus status) {
        return switch (cue) {
            case CAPTURE, BOX_ANCHOR_SET -> ParticleTypes.ELECTRIC_SPARK;
            case UNDO -> ParticleTypes.WAX_OFF;
            case APPLY_SINGLE, APPLY_DRAG, APPLY_BOX -> switch (status) {
                case COMPATIBLE -> ParticleTypes.HAPPY_VILLAGER;
                case PARTIAL_MISSING_ITEM -> ParticleTypes.ELECTRIC_SPARK;
                default -> null;
            };
            case MISSING_CONSUMABLE -> ParticleTypes.ELECTRIC_SPARK;
            default -> null;
        };
    }

    private static void playSoundCue(Minecraft mc, BrushSoundCue cue, int comboIndex) {
        switch (cue) {
            case NONE -> {
            }
            case CAPTURE -> {
                playUi(mc, SoundEvents.AMETHYST_BLOCK_CHIME, 1.25F, 0.55F);
                playUi(mc, SoundEvents.BRUSH_GENERIC, 1.15F, 0.35F);
            }
            case APPLY_SINGLE -> {
                playUi(mc, SoundEvents.BRUSH_GENERIC, 1.05F, 0.45F);
                playUi(mc, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.20F, 0.28F);
            }
            case APPLY_DRAG -> {
                float step = Math.min(comboIndex, 16) * 0.045F;
                playUi(mc, SoundEvents.BRUSH_GENERIC, 1.0F + step * 0.45F, 0.36F);
                playUi(mc, SoundEvents.EXPERIENCE_ORB_PICKUP, Math.min(1.85F, 1.05F + step), 0.26F);
            }
            case APPLY_BOX -> {
                playUi(mc, SoundEvents.AMETHYST_BLOCK_CHIME, 1.10F, 0.52F);
                playUi(mc, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.35F, 0.36F);
                playUi(mc, SoundEvents.BRUSH_GENERIC, 0.95F, 0.42F);
            }
            case SKIP_NO_CHANGE -> playUi(mc, SoundEvents.UI_BUTTON_CLICK.value(), 0.90F, 0.22F);
            case MISSING_CONSUMABLE -> {
                playUi(mc, SoundEvents.NOTE_BLOCK_BASS.value(), 0.85F, 0.45F);
                playUi(mc, SoundEvents.BRUSH_GENERIC, 0.95F, 0.30F);
            }
            case FAILED -> playUi(mc, SoundEvents.NOTE_BLOCK_BASS.value(), 0.62F, 0.48F);
            case UNDO -> {
                // Dual-tone descending reverse feel
                playUi(mc, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.78F, 0.34F);
                playUi(mc, SoundEvents.AMETHYST_BLOCK_CHIME, 0.68F, 0.46F);
            }
            case MODE_SWITCH -> playUi(mc, SoundEvents.UI_BUTTON_CLICK.value(), 1.25F, 0.30F);
            case PRESET_SWITCH -> {
                playUi(mc, SoundEvents.UI_BUTTON_CLICK.value(), 1.15F, 0.26F);
                playUi(mc, SoundEvents.AMETHYST_BLOCK_CHIME, 1.45F, 0.20F);
            }
            case PRESET_SAVE -> {
                playUi(mc, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.38F, 0.32F);
                playUi(mc, SoundEvents.UI_BUTTON_CLICK.value(), 1.30F, 0.24F);
            }
            case PRESET_DELETE -> {
                playUi(mc, SoundEvents.UI_BUTTON_CLICK.value(), 0.72F, 0.28F);
                playUi(mc, SoundEvents.BRUSH_GENERIC, 0.80F, 0.28F);
            }
            case CLEAR_ACTIVE -> playUi(mc, SoundEvents.BRUSH_GENERIC, 0.82F, 0.42F);
            case BOX_ANCHOR_SET -> {
                playUi(mc, SoundEvents.AMETHYST_BLOCK_CHIME, 1.35F, 0.42F);
                playUi(mc, SoundEvents.UI_BUTTON_CLICK.value(), 1.40F, 0.22F);
            }
            case BOX_ANCHOR_CANCEL -> playUi(mc, SoundEvents.UI_BUTTON_CLICK.value(), 0.75F, 0.28F);
        }
    }

    private static void playUi(Minecraft mc, SoundEvent sound, float pitch, float volume) {
        mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
    }

    private static Component buildActionBarComponent(Minecraft mc, String key, List<String> rawArgs) {
        if ("message.config_brush.mode_changed".equals(key) && !rawArgs.isEmpty()) {
            return Component.translatable(key, Component.translatable("mode.config_brush." + rawArgs.get(0)));
        }
        if (("message.config_brush.consumables_toggled".equals(key)
            || "message.config_brush.relative_facing_toggled".equals(key)) && !rawArgs.isEmpty()) {
            String toggleKey = "ON".equalsIgnoreCase(rawArgs.get(0))
                ? "tooltip.config_brush.on"
                : "tooltip.config_brush.off";
            return Component.translatable(key, Component.translatable(toggleKey));
        }
        if ("message.config_brush.box_anchor_set".equals(key) && rawArgs.size() == 3) {
            return Component.translatable(key, rawArgs.get(0) + ", " + rawArgs.get(1) + ", " + rawArgs.get(2));
        }
        if ("message.config_brush.box_too_large".equals(key) && rawArgs.size() >= 2) {
            return Component.translatable(key, rawArgs.get(1));
        }
        if ("message.config_brush.applied_single".equals(key) && rawArgs.isEmpty()) {
            return Component.translatable(key, resolveHeldConfigLabel(mc));
        }
        if ("message.config_brush.applied_partial".equals(key) && rawArgs.isEmpty()) {
            return Component.translatable(key, "1");
        }
        if (("message.config_brush.preset_loaded".equals(key) || "message.config_brush.preset_saved".equals(key))
            && rawArgs.size() == 1) {
            return Component.translatable(key, rawArgs.get(0), resolveHeldConfigLabel(mc));
        }

        if (rawArgs.isEmpty()) {
            return Component.translatable(key);
        }
        Object[] args = rawArgs.toArray(new Object[0]);
        return Component.translatable(key, args);
    }

    private static String resolveHeldConfigLabel(Minecraft mc) {
        ItemStack stack = BrushItemAccess.findHeldBrushStack(mc.player);
        if (stack.isEmpty()) {
            return "";
        }
        BrushStorageComponent storage = BrushComponents.get(stack);
        return storage.activeConfig()
            .map(BrushItemDecorator::resolveDisplayLabel)
            .orElse("");
    }
}
