package com.oritong.configbrush;

import com.oritong.chocomocha_core.platform.forge.ForgeCoreBootstrap;
import com.oritong.configbrush.client.ConfigBrushClient;
import com.oritong.configbrush.compat.datapack.DatapackWhitelistManager;
import com.oritong.configbrush.compat.modded.ModdedCompatBootstrap;
import com.oritong.configbrush.compat.vanilla.VanillaCompatBootstrap;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.interaction.BrushCoreBootstrap;
import com.oritong.configbrush.network.BrushNetwork;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Main entrypoint for Universal Config Brush ({@code config_brush}) on Minecraft 1.20.1 Forge.
 * Wires Choco Mocha Core bootstrap, NBT storage bridge, network handlers, server core,
 * vanilla &amp; datapack adapters, optional modded soft-compat adapters, and client HUD/art.
 */
@Mod(ConfigBrushMod.MOD_ID)
public final class ConfigBrushMod {
    public static final String MOD_ID = "config_brush";
    public static final String MOD_NAME = "Universal Config Brush";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_NAME);

    public ConfigBrushMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ForgeCoreBootstrap.registerMod(MOD_ID, modBus, ModLoadingContext.get().getActiveContainer());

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
        return new ResourceLocation(MOD_ID, path);
    }
}
