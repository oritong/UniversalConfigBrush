package com.oritong.configbrush.core.item;

import com.oritong.chocomocha_core.api.registry.ChocoRegistries;
import com.oritong.chocomocha_core.api.registry.ModRegistry;
import com.oritong.chocomocha_core.api.registry.RegistryEntry;
import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.BrushItemAccess;
import net.minecraft.world.item.Item;

/**
 * Registers the Universal Config Brush item and binds {@link BrushItemAccess}.
 */
public final class BrushItems {
    private static final ModRegistry<Item> ITEMS = ChocoRegistries.items(ConfigBrushMod.MOD_ID);

    public static final RegistryEntry<UniversalConfigBrushItem> UNIVERSAL_CONFIG_BRUSH =
        ITEMS.register("universal_config_brush", UniversalConfigBrushItem::new);

    private BrushItems() {
    }

    public static void register() {
        ITEMS.register();
        BrushItemAccess.bind(UNIVERSAL_CONFIG_BRUSH);
    }
}
