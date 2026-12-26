package com.oritong.configbrush.api;

import com.mojang.serialization.Codec;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.StringRepresentable;

import java.util.Locale;

/**
 * Brush application modes.
 */
public enum BrushMode implements StringRepresentable {
    SINGLE("single"),
    DRAG_PAINT("drag_paint"),
    BOX_SELECT("box_select");

    public static final Codec<BrushMode> CODEC = StringRepresentable.fromEnum(BrushMode::values);
    public static final StreamCodec<ByteBuf, BrushMode> STREAM_CODEC = ByteBufCodecs.idMapper(
        idx -> values()[Math.floorMod(idx, values().length)],
        Enum::ordinal
    );

    private final String serializedName;

    BrushMode(String serializedName) {
        this.serializedName = serializedName;
    }

    @Override
    public String getSerializedName() {
        return serializedName;
    }

    public BrushMode next() {
        BrushMode[] values = values();
        return values[(ordinal() + 1) % values.length];
    }

    public String translationKey() {
        return "mode.config_brush." + serializedName;
    }

    public static BrushMode byName(String name) {
        if (name == null) {
            return SINGLE;
        }
        String normalized = name.toLowerCase(Locale.ROOT);
        for (BrushMode mode : values()) {
            if (mode.serializedName.equals(normalized) || mode.name().toLowerCase(Locale.ROOT).equals(normalized)) {
                return mode;
            }
        }
        return SINGLE;
    }
}
