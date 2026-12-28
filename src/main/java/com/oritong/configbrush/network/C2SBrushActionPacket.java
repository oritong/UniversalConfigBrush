package com.oritong.configbrush.network;

import com.oritong.chocomocha_core.api.network.NetworkPacket;
import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;

import java.util.Objects;

/**
 * Client-to-server packet covering brush state, mode, and radial preset slot actions.
 */
public record C2SBrushActionPacket(
    Action action,
    InteractionHand hand,
    int slotIndex
) implements NetworkPacket {
    public static final ResourceLocation TYPE_ID = ConfigBrushMod.id("c2s_brush_action");

    public enum Action {
        CYCLE_MODE,
        SCROLL_PRESET_NEXT,
        SCROLL_PRESET_PREV,
        SELECT_PRESET,
        SAVE_PRESET,
        DELETE_PRESET,
        CLEAR_ACTIVE,
        CANCEL_BOX_ANCHOR,
        TOGGLE_CONSUMABLES,
        TOGGLE_RELATIVE_FACING
    }

    public C2SBrushActionPacket {
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(hand, "hand must not be null");
        slotIndex = BrushStorageComponent.normalizeSlot(slotIndex);
    }

    public static C2SBrushActionPacket of(Action action, InteractionHand hand) {
        return new C2SBrushActionPacket(action, hand, 0);
    }

    public static C2SBrushActionPacket forSlot(Action action, InteractionHand hand, int slotIndex) {
        return new C2SBrushActionPacket(action, hand, slotIndex);
    }

    @Override
    public ResourceLocation typeId() {
        return TYPE_ID;
    }

    @Override
    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(action);
        buf.writeEnum(hand);
        buf.writeVarInt(slotIndex);
    }

    public static C2SBrushActionPacket decode(FriendlyByteBuf buf) {
        Action action = buf.readEnum(Action.class);
        InteractionHand hand = buf.readEnum(InteractionHand.class);
        int slotIndex = buf.readVarInt();
        return new C2SBrushActionPacket(action, hand, slotIndex);
    }
}
