package com.oritong.configbrush.network;

import com.oritong.chocomocha_core.api.network.NetworkPacket;
import com.oritong.configbrush.ConfigBrushMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Client-to-server packet streaming drag-paint targets under a single {@code strokeId},
 * finalized when {@code finishStroke} is true so the entire drag merges into one undo entry.
 */
public record C2SDragPaintPacket(
    long strokeId,
    InteractionHand hand,
    List<Target> targets,
    boolean finishStroke
) implements NetworkPacket {
    public static final ResourceLocation TYPE_ID = ConfigBrushMod.id("c2s_drag_paint");
    public static final int MAX_TARGETS_PER_PACKET = 32;

    public record Target(BlockPos pos, Direction face, @Nullable Vec3 hitLocation) {
        public Target {
            Objects.requireNonNull(pos, "pos must not be null");
            Objects.requireNonNull(face, "face must not be null");
            pos = pos.immutable();
        }

        public Target(BlockPos pos, Direction face) {
            this(pos, face, null);
        }
    }

    public C2SDragPaintPacket {
        Objects.requireNonNull(hand, "hand must not be null");
        if (targets == null) {
            targets = List.of();
        } else if (targets.size() > MAX_TARGETS_PER_PACKET) {
            targets = List.copyOf(targets.subList(0, MAX_TARGETS_PER_PACKET));
        } else {
            targets = List.copyOf(targets);
        }
    }

    @Override
    public ResourceLocation typeId() {
        return TYPE_ID;
    }

    @Override
    public void encode(FriendlyByteBuf buf) {
        buf.writeLong(strokeId);
        buf.writeEnum(hand);
        buf.writeVarInt(targets.size());
        for (Target target : targets) {
            buf.writeBlockPos(target.pos());
            buf.writeEnum(target.face());
            Vec3 hit = target.hitLocation();
            buf.writeBoolean(hit != null);
            if (hit != null) {
                buf.writeDouble(hit.x);
                buf.writeDouble(hit.y);
                buf.writeDouble(hit.z);
            }
        }
        buf.writeBoolean(finishStroke);
    }

    public static C2SDragPaintPacket decode(FriendlyByteBuf buf) {
        long strokeId = buf.readLong();
        InteractionHand hand = buf.readEnum(InteractionHand.class);
        int count = Math.max(0, Math.min(MAX_TARGETS_PER_PACKET, buf.readVarInt()));
        List<Target> targets = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            BlockPos pos = buf.readBlockPos().immutable();
            Direction face = buf.readEnum(Direction.class);
            Vec3 hit = buf.readBoolean()
                ? new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble())
                : null;
            targets.add(new Target(pos, face, hit));
        }
        boolean finishStroke = buf.readBoolean();
        return new C2SDragPaintPacket(strokeId, hand, targets, finishStroke);
    }
}
