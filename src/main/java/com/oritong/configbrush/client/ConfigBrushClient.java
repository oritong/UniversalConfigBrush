package com.oritong.configbrush.client;

import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.client.feedback.BrushFeedbackClientHandler;
import com.oritong.configbrush.client.hud.CrosshairDiffHudLayer;
import com.oritong.configbrush.client.input.BrushClientInputHandler;
import com.oritong.configbrush.client.input.BrushKeyMappings;
import com.oritong.configbrush.client.input.DragPaintClientController;
import com.oritong.configbrush.client.radial.RadialMenuController;
import com.oritong.configbrush.client.radial.RadialMenuHudLayer;
import com.oritong.configbrush.client.render.BrushItemDecorator;
import com.oritong.configbrush.client.render.ClientPreviewCache;
import com.oritong.configbrush.client.render.WorldPreviewRenderer;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.network.BrushNetwork;
import net.minecraft.client.renderer.item.ItemProperties;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterItemDecorationsEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Client-only entrypoint for Universal Config Brush.
 * Must only be invoked on {@link net.neoforged.api.distmarker.Dist#CLIENT}.
 */
public final class ConfigBrushClient {
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);

    private ConfigBrushClient() {
    }

    public static void init(IEventBus modBus) {
        Objects.requireNonNull(modBus, "modBus must not be null");
        if (!INITIALIZED.compareAndSet(false, true)) {
            return;
        }

        // Mod-bus client registrations
        modBus.addListener(ConfigBrushClient::onClientSetup);
        modBus.addListener(ConfigBrushClient::onRegisterItemDecorations);
        modBus.addListener(BrushKeyMappings::register);
        modBus.addListener(ConfigBrushClient::onRegisterGuiLayers);

        // NeoForge game-bus client listeners
        IEventBus gameBus = NeoForge.EVENT_BUS;
        gameBus.addListener(BrushClientInputHandler::onClientTickPost);
        gameBus.addListener(BrushClientInputHandler::onKeyInput);
        gameBus.addListener(BrushClientInputHandler::onMouseButtonPre);
        gameBus.addListener(BrushClientInputHandler::onMouseScroll);
        gameBus.addListener(BrushClientInputHandler::onInteractionKeyTriggered);
        gameBus.addListener(WorldPreviewRenderer::onRenderLevelStage);
        gameBus.addListener(ConfigBrushClient::onClientLoggingOut);

        // Wire server->client feedback handler
        BrushNetwork.setClientFeedbackHandler(BrushFeedbackClientHandler::handle);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> BrushItemAccess.item().ifPresent(item -> {
            ItemProperties.register(
                item,
                ConfigBrushMod.id("has_config"),
                (stack, level, entity, seed) -> BrushComponents.hasActiveConfig(stack) ? 1.0F : 0.0F
            );
            ItemProperties.register(
                item,
                ConfigBrushMod.id("brush_state"),
                (stack, level, entity, seed) -> BrushComponents.get(stack).itemModelState()
            );
        }));
    }

    private static void onRegisterItemDecorations(RegisterItemDecorationsEvent event) {
        BrushItemAccess.item().ifPresent(item -> event.register(item, new BrushItemDecorator()));
    }

    private static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(
            VanillaGuiLayers.CROSSHAIR,
            ConfigBrushMod.id("crosshair_diff"),
            CrosshairDiffHudLayer::render
        );
        event.registerAbove(
            VanillaGuiLayers.CROSSHAIR,
            ConfigBrushMod.id("radial_menu"),
            RadialMenuHudLayer::render
        );
    }

    private static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        BrushClientInputHandler.reset();
        RadialMenuController.forceClose();
        DragPaintClientController.cancelActiveStroke();
        WorldPreviewRenderer.clearHighlights();
        ClientPreviewCache.invalidate();
    }
}
