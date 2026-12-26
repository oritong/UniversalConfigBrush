package com.oritong.configbrush.core.interaction;

import com.oritong.chocomocha_core.platform.neoforge.NeoForgeCoreBootstrap;
import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.core.config.ConfigBrushServerConfig;
import com.oritong.configbrush.core.item.BrushItems;
import com.oritong.configbrush.core.undo.UndoAttachments;
import com.oritong.configbrush.network.BrushNetwork;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Registers server-side items, undo attachments, server config, and gameplay listeners.
 */
public final class BrushCoreBootstrap {
    private static final AtomicBoolean EVENTS_REGISTERED = new AtomicBoolean(false);

    private BrushCoreBootstrap() {
    }

    public static BrushNetwork.ServerPacketHandlers init(IEventBus modBus) {
        BrushItems.register();
        UndoAttachments.register();
        NeoForgeCoreBootstrap.registerConfig(ConfigBrushMod.MOD_ID, ModConfig.Type.SERVER, ConfigBrushServerConfig.SPEC);

        modBus.addListener(BrushCoreBootstrap::onBuildCreativeTab);
        if (EVENTS_REGISTERED.compareAndSet(false, true)) {
            NeoForge.EVENT_BUS.addListener(BrushCoreBootstrap::onLeftClickBlock);
            NeoForge.EVENT_BUS.addListener(BrushCoreBootstrap::onPlayerLoggedOut);
        }
        return BrushInteractionService.get();
    }

    private static void onBuildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(CreativeModeTabs.TOOLS_AND_UTILITIES)) {
            event.accept(BrushItems.UNIVERSAL_CONFIG_BRUSH.get());
        }
    }

    private static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        Player player = event.getEntity();
        if (player.isShiftKeyDown() && BrushItemAccess.isBrush(player.getMainHandItem())) {
            event.setCanceled(true);
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        Player player = event.getEntity();
        UndoAttachments.clear(player);
        DragStrokeManager.get().removePlayer(player.getUUID());
    }
}
