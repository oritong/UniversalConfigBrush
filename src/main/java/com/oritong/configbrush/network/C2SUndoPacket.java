package com.oritong.configbrush.network;

import com.oritong.chocomocha_core.api.network.NetworkPacket;
import com.oritong.configbrush.ConfigBrushMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;

import java.util.Objects;

/**
 * Client-to-server request to undo the latest entry in the player's unified undo timeline (Ctrl+Z).
 */
public record C2SUndoPacket(InteractionHand hand) implements NetworkPacket {
    public static final ResourceLocation TYPE_ID = ConfigBrushMod.id("c2s_undo");

    public C2SUndoPacket {
        Objects.requireNonNull(hand, "hand must not be null");
    }

    @Override
    public ResourceLocation typeId() {
        return TYPE_ID;
    }

    @Override
    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(hand);
    }

    public static C2SUndoPacket decode(FriendlyByteBuf buf) {
        return new C2SUndoPacket(buf.readEnum(InteractionHand.class));
    }
}
