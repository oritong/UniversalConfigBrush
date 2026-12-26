package com.oritong.configbrush.network;

import com.oritong.chocomocha_core.api.network.NetworkPacket;
import com.oritong.configbrush.ConfigBrushMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;

import java.util.Objects;

/**
 * Client-to-server packet submitting a 3D box selection batch between corners A and B.
 */
public record C2SBoxApplyPacket(
    InteractionHand hand,
    BlockPos anchorA,
    BlockPos anchorB,
    Direction clickedFace
) implements NetworkPacket {
    public static final ResourceLocation TYPE_ID = ConfigBrushMod.id("c2s_box_apply");

    public C2SBoxApplyPacket {
        Objects.requireNonNull(hand, "hand must not be null");
        Objects.requireNonNull(anchorA, "anchorA must not be null");
        Objects.requireNonNull(anchorB, "anchorB must not be null");
        Objects.requireNonNull(clickedFace, "clickedFace must not be null");
        anchorA = anchorA.immutable();
        anchorB = anchorB.immutable();
    }

    @Override
    public ResourceLocation typeId() {
        return TYPE_ID;
    }

    @Override
    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(hand);
        buf.writeBlockPos(anchorA);
        buf.writeBlockPos(anchorB);
        buf.writeEnum(clickedFace);
    }

    public static C2SBoxApplyPacket decode(FriendlyByteBuf buf) {
        InteractionHand hand = buf.readEnum(InteractionHand.class);
        BlockPos anchorA = buf.readBlockPos().immutable();
        BlockPos anchorB = buf.readBlockPos().immutable();
        Direction clickedFace = buf.readEnum(Direction.class);
        return new C2SBoxApplyPacket(hand, anchorA, anchorB, clickedFace);
    }
}
