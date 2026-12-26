package com.oritong.configbrush.network;

import com.oritong.chocomocha_core.api.network.ChocoNetwork;
import com.oritong.chocomocha_core.api.network.NetworkChannel;
import com.oritong.chocomocha_core.api.network.PacketDirection;
import com.oritong.configbrush.ConfigBrushMod;
import net.minecraft.server.level.ServerPlayer;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Central network channel built on Choco Mocha Core's {@link ChocoNetwork}.
 * Packet handlers are decoupled via functional delegates wired in {@link ConfigBrushMod}.
 */
public final class BrushNetwork {
    public static final String CHANNEL_NAME = "main";
    public static final String PROTOCOL_VERSION = "1";

    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static volatile NetworkChannel channel;
    private static volatile ServerPacketHandlers serverHandlers = ServerPacketHandlers.NOOP;
    private static volatile Consumer<S2CBrushFeedbackPacket> clientFeedbackHandler = pkt -> {};
    private static volatile Consumer<S2CDatapackRulesSyncPacket> datapackSyncHandler = pkt -> {};

    public interface ServerPacketHandlers {
        ServerPacketHandlers NOOP = new ServerPacketHandlers() {};

        default void handleBrushAction(ServerPlayer player, C2SBrushActionPacket packet) {
        }

        default void handleDragPaint(ServerPlayer player, C2SDragPaintPacket packet) {
        }

        default void handleBoxApply(ServerPlayer player, C2SBoxApplyPacket packet) {
        }

        default void handleUndo(ServerPlayer player, C2SUndoPacket packet) {
        }
    }

    private BrushNetwork() {
    }

    public static void init() {
        if (!INITIALIZED.compareAndSet(false, true)) {
            return;
        }
        NetworkChannel created = ChocoNetwork.createChannel(ConfigBrushMod.MOD_ID, CHANNEL_NAME, PROTOCOL_VERSION);
        channel = created;

        created.register(
            C2SBrushActionPacket.TYPE_ID,
            C2SBrushActionPacket.class,
            C2SBrushActionPacket::decode,
            PacketDirection.PLAY_TO_SERVER,
            (pkt, ctx) -> ctx.enqueueWork(() -> {
                ServerPlayer sender = ctx.sender();
                if (sender != null) {
                    serverHandlers.handleBrushAction(sender, pkt);
                }
            })
        );

        created.register(
            C2SDragPaintPacket.TYPE_ID,
            C2SDragPaintPacket.class,
            C2SDragPaintPacket::decode,
            PacketDirection.PLAY_TO_SERVER,
            (pkt, ctx) -> ctx.enqueueWork(() -> {
                ServerPlayer sender = ctx.sender();
                if (sender != null) {
                    serverHandlers.handleDragPaint(sender, pkt);
                }
            })
        );

        created.register(
            C2SBoxApplyPacket.TYPE_ID,
            C2SBoxApplyPacket.class,
            C2SBoxApplyPacket::decode,
            PacketDirection.PLAY_TO_SERVER,
            (pkt, ctx) -> ctx.enqueueWork(() -> {
                ServerPlayer sender = ctx.sender();
                if (sender != null) {
                    serverHandlers.handleBoxApply(sender, pkt);
                }
            })
        );

        created.register(
            C2SUndoPacket.TYPE_ID,
            C2SUndoPacket.class,
            C2SUndoPacket::decode,
            PacketDirection.PLAY_TO_SERVER,
            (pkt, ctx) -> ctx.enqueueWork(() -> {
                ServerPlayer sender = ctx.sender();
                if (sender != null) {
                    serverHandlers.handleUndo(sender, pkt);
                }
            })
        );

        created.register(
            S2CBrushFeedbackPacket.TYPE_ID,
            S2CBrushFeedbackPacket.class,
            S2CBrushFeedbackPacket::decode,
            PacketDirection.PLAY_TO_CLIENT,
            (pkt, ctx) -> ctx.enqueueWork(() -> clientFeedbackHandler.accept(pkt))
        );

        created.register(
            S2CDatapackRulesSyncPacket.TYPE_ID,
            S2CDatapackRulesSyncPacket.class,
            S2CDatapackRulesSyncPacket::decode,
            PacketDirection.PLAY_TO_CLIENT,
            (pkt, ctx) -> ctx.enqueueWork(() -> datapackSyncHandler.accept(pkt))
        );
    }

    public static void setServerHandlers(ServerPacketHandlers handlers) {
        serverHandlers = Objects.requireNonNull(handlers, "handlers must not be null");
    }

    public static void setClientFeedbackHandler(Consumer<S2CBrushFeedbackPacket> handler) {
        clientFeedbackHandler = Objects.requireNonNull(handler, "handler must not be null");
    }

    public static void setDatapackSyncHandler(Consumer<S2CDatapackRulesSyncPacket> handler) {
        datapackSyncHandler = Objects.requireNonNull(handler, "handler must not be null");
    }

    public static void sendToServer(com.oritong.chocomocha_core.api.network.NetworkPacket packet) {
        NetworkChannel active = channel;
        if (active != null) {
            active.sendToServer(packet);
        }
    }

    public static void sendToPlayer(ServerPlayer player, com.oritong.chocomocha_core.api.network.NetworkPacket packet) {
        NetworkChannel active = channel;
        if (active != null && player != null) {
            active.sendToPlayer(player, packet);
        }
    }

    public static void sendToAll(com.oritong.chocomocha_core.api.network.NetworkPacket packet) {
        NetworkChannel active = channel;
        if (active != null) {
            active.sendToAll(packet);
        }
    }
}
