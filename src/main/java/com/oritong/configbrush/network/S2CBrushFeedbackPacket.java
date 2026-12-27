package com.oritong.configbrush.network;

import com.oritong.chocomocha_core.api.network.NetworkPacket;
import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.BrushSoundCue;
import com.oritong.configbrush.api.CompatibilityStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Server-to-client feedback payload driving 3D highlight flashes, particles, layered audio cues,
 * and lightweight ActionBar status messages.
 */
public record S2CBrushFeedbackPacket(
    BrushSoundCue soundCue,
    int comboIndex,
    List<HighlightEntry> highlights,
    @Nullable String actionBarKey,
    List<String> actionBarArgs
) implements NetworkPacket {
    public static final ResourceLocation TYPE_ID = ConfigBrushMod.id("s2c_brush_feedback");
    public static final int DEFAULT_HIGHLIGHT_TICKS = 12;

    public record HighlightEntry(
        BlockPos pos,
        CompatibilityStatus status,
        int durationTicks,
        @Nullable AABB customBox
    ) {
        public HighlightEntry {
            Objects.requireNonNull(pos, "pos must not be null");
            Objects.requireNonNull(status, "status must not be null");
            pos = pos.immutable();
            durationTicks = Math.max(1, durationTicks);
        }

        public HighlightEntry(BlockPos pos, CompatibilityStatus status, int durationTicks) {
            this(pos, status, durationTicks, null);
        }
    }

    public S2CBrushFeedbackPacket {
        soundCue = soundCue == null ? BrushSoundCue.NONE : soundCue;
        comboIndex = Math.max(0, comboIndex);
        highlights = highlights == null ? List.of() : List.copyOf(highlights);
        actionBarArgs = actionBarArgs == null ? List.of() : List.copyOf(actionBarArgs);
    }

    public static S2CBrushFeedbackPacket simple(
        BrushSoundCue soundCue,
        @Nullable String actionBarKey,
        String... args
    ) {
        return new S2CBrushFeedbackPacket(soundCue, 0, List.of(), actionBarKey, List.of(args));
    }

    public static S2CBrushFeedbackPacket singleBlock(
        BrushSoundCue soundCue,
        int comboIndex,
        BlockPos pos,
        CompatibilityStatus status,
        @Nullable String actionBarKey,
        String... args
    ) {
        return singleBlock(soundCue, comboIndex, pos, status, null, actionBarKey, args);
    }

    public static S2CBrushFeedbackPacket singleBlock(
        BrushSoundCue soundCue,
        int comboIndex,
        BlockPos pos,
        CompatibilityStatus status,
        @Nullable AABB customBox,
        @Nullable String actionBarKey,
        String... args
    ) {
        return new S2CBrushFeedbackPacket(
            soundCue,
            comboIndex,
            List.of(new HighlightEntry(pos, status, DEFAULT_HIGHLIGHT_TICKS, customBox)),
            actionBarKey,
            List.of(args)
        );
    }

    @Override
    public ResourceLocation typeId() {
        return TYPE_ID;
    }

    @Override
    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(soundCue);
        buf.writeVarInt(comboIndex);
        buf.writeVarInt(highlights.size());
        for (HighlightEntry entry : highlights) {
            buf.writeBlockPos(entry.pos());
            buf.writeEnum(entry.status());
            buf.writeVarInt(entry.durationTicks());
            AABB box = entry.customBox();
            buf.writeBoolean(box != null);
            if (box != null) {
                buf.writeDouble(box.minX);
                buf.writeDouble(box.minY);
                buf.writeDouble(box.minZ);
                buf.writeDouble(box.maxX);
                buf.writeDouble(box.maxY);
                buf.writeDouble(box.maxZ);
            }
        }
        buf.writeBoolean(actionBarKey != null && !actionBarKey.isEmpty());
        if (actionBarKey != null && !actionBarKey.isEmpty()) {
            buf.writeUtf(actionBarKey);
        }
        buf.writeVarInt(actionBarArgs.size());
        for (String arg : actionBarArgs) {
            buf.writeUtf(arg == null ? "" : arg);
        }
    }

    public static S2CBrushFeedbackPacket decode(FriendlyByteBuf buf) {
        BrushSoundCue cue = buf.readEnum(BrushSoundCue.class);
        int combo = buf.readVarInt();
        int highlightCount = Math.max(0, buf.readVarInt());
        List<HighlightEntry> highlights = new ArrayList<>(highlightCount);
        for (int i = 0; i < highlightCount; i++) {
            BlockPos pos = buf.readBlockPos().immutable();
            CompatibilityStatus status = buf.readEnum(CompatibilityStatus.class);
            int duration = buf.readVarInt();
            AABB customBox = null;
            if (buf.readBoolean()) {
                customBox = new AABB(
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble()
                );
            }
            highlights.add(new HighlightEntry(pos, status, duration, customBox));
        }
        String actionBarKey = buf.readBoolean() ? buf.readUtf() : null;
        int argCount = Math.max(0, buf.readVarInt());
        List<String> args = new ArrayList<>(argCount);
        for (int i = 0; i < argCount; i++) {
            args.add(buf.readUtf());
        }
        return new S2CBrushFeedbackPacket(cue, combo, highlights, actionBarKey, args);
    }
}
