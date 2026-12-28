package com.oritong.configbrush.core.interaction;

import com.oritong.chocomocha_core.platform.forge.ForgeCoreBootstrap;
import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.core.config.ConfigBrushServerConfig;
import com.oritong.configbrush.core.item.BrushItems;
import com.oritong.configbrush.core.undo.UndoAttachments;
import com.oritong.configbrush.network.BrushNetwork;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.config.ModConfig;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Registers server-side items, undo storage, server config, and gameplay listeners.
 */
public final class BrushCoreBootstrap {
    private static final AtomicBoolean EVENTS_REGISTERED = new AtomicBoolean(false);

    private BrushCoreBootstrap() {
    }

    public static BrushNetwork.ServerPacketHandlers init(IEventBus modBus) {
        BrushItems.register();
        UndoAttachments.register();
        ForgeCoreBootstrap.registerConfig(ConfigBrushMod.MOD_ID, ModConfig.Type.SERVER, ConfigBrushServerConfig.SPEC);

        modBus.addListener(BrushCoreBootstrap::onBuildCreativeTab);
        if (EVENTS_REGISTERED.compareAndSet(false, true)) {
            MinecraftForge.EVENT_BUS.addListener(BrushCoreBootstrap::onLeftClickBlock);
            MinecraftForge.EVENT_BUS.addListener(BrushCoreBootstrap::onPlayerLoggedOut);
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
