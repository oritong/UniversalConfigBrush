package com.oritong.configbrush.compat.vanilla;

import com.oritong.configbrush.api.ConfigAdapterRegistry;

/**
 * Registers all built-in Vanilla 1.21 configuration adapters.
 */
public final class VanillaCompatBootstrap {
    private VanillaCompatBootstrap() {
    }

    public static void register() {
        ConfigAdapterRegistry registry = ConfigAdapterRegistry.get();
        registry.register(new CrafterConfigAdapter());
        registry.register(new SignConfigAdapter());
        registry.register(new RedstoneConfigAdapter());
    }
}
