package com.oritong.configbrush;

import com.oritong.chocomocha_core.platform.neoforge.NeoForgeCoreBootstrap;
import com.oritong.configbrush.client.ConfigBrushClient;
import com.oritong.configbrush.compat.datapack.DatapackWhitelistManager;
import com.oritong.configbrush.compat.modded.ModdedCompatBootstrap;
import com.oritong.configbrush.compat.vanilla.VanillaCompatBootstrap;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.interaction.BrushCoreBootstrap;
import com.oritong.configbrush.network.BrushNetwork;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Main entrypoint for Universal Config Brush ({@code config_brush}).
 * Wires Choco Mocha Core bootstrap, storage components, network handlers, server core,
 * vanilla &amp; datapack adapters, optional modded soft-compat adapters, and client HUD/art.
 */
@Mod(ConfigBrushMod.MOD_ID)
public final class ConfigBrushMod {
    public static final String MOD_ID = "config_brush";
    public static final String MOD_NAME = "Universal Config Brush";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_NAME);

    public ConfigBrushMod(IEventBus modBus, ModContainer container) {
        NeoForgeCoreBootstrap.registerMod(MOD_ID, modBus, container);

        BrushComponents.register();
        BrushNetwork.init();

        BrushNetwork.ServerPacketHandlers serverHandlers = BrushCoreBootstrap.init(modBus);
        BrushNetwork.setServerHandlers(serverHandlers);

        VanillaCompatBootstrap.register();
        DatapackWhitelistManager.registerEvents();
        BrushNetwork.setDatapackSyncHandler(DatapackWhitelistManager::handleClientSync);

        modBus.addListener(this::onCommonSetup);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            ConfigBrushClient.init(modBus);
        }
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            ModdedCompatBootstrap.registerAll();
            LOGGER.info("{} initialized with {} registered adapters", MOD_NAME,
                com.oritong.configbrush.api.ConfigAdapterRegistry.get().all().size());
        });
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }
}
