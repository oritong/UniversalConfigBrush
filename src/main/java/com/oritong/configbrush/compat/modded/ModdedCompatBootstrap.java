package com.oritong.configbrush.compat.modded;

import com.mojang.logging.LogUtils;
import com.oritong.configbrush.api.ConfigAdapterRegistry;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.compat.modded.actuallyadditions.ActuallyAdditionsAdapter;
import com.oritong.configbrush.compat.modded.ae2.Ae2ConfigAdapter;
import com.oritong.configbrush.compat.modded.bigreactors.ExtremeReactorsAdapter;
import com.oritong.configbrush.compat.modded.commonlib.CyclopsCoreBaseAdapter;
import com.oritong.configbrush.compat.modded.commonlib.McJtyLibBaseAdapter;
import com.oritong.configbrush.compat.modded.commonlib.TitaniumBaseAdapter;
import com.oritong.configbrush.compat.modded.create.CreateConfigAdapter;
import com.oritong.configbrush.compat.modded.dimstorage.DimStorageAdapter;
import com.oritong.configbrush.compat.modded.enderstorage.EnderStorageAdapter;
import com.oritong.configbrush.compat.modded.fluxnetworks.FluxNetworksAdapter;
import com.oritong.configbrush.compat.modded.functionalstorage.FunctionalStorageAdapter;
import com.oritong.configbrush.compat.modded.gtceu.GtceuModernAdapterReservation;
import com.oritong.configbrush.compat.modded.hostilenetworks.HostileNeuralNetworksAdapter;
import com.oritong.configbrush.compat.modded.immersiveengineering.ImmersiveEngineeringAdapter;
import com.oritong.configbrush.compat.modded.industrialforegoing.IndustrialForegoingAdapter;
import com.oritong.configbrush.compat.modded.laserio.LaserIoAdapter;
import com.oritong.configbrush.compat.modded.mekanism.MekanismConfigAdapter;
import com.oritong.configbrush.compat.modded.mi.ModernIndustrializationAdapter;
import com.oritong.configbrush.compat.modded.productivebees.ProductiveBeesAdapter;
import com.oritong.configbrush.compat.modded.rs2.RefinedStorage2Adapter;
import com.oritong.configbrush.compat.modded.secondtier.EnderIoConfigAdapter;
import com.oritong.configbrush.compat.modded.secondtier.IronFurnacesConfigAdapter;
import com.oritong.configbrush.compat.modded.secondtier.JustDireThingsConfigAdapter;
import com.oritong.configbrush.compat.modded.secondtier.ModularRoutersConfigAdapter;
import com.oritong.configbrush.compat.modded.secondtier.OritechConfigAdapter;
import com.oritong.configbrush.compat.modded.secondtier.PipezConfigAdapter;
import com.oritong.configbrush.compat.modded.secondtier.PneumaticCraftConfigAdapter;
import com.oritong.configbrush.compat.modded.secondtier.PowahConfigAdapter;
import com.oritong.configbrush.compat.modded.sfm.SfmConfigAdapter;
import com.oritong.configbrush.compat.modded.sophisticatedstorage.SophisticatedStorageAdapter;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.util.function.Supplier;

/**
 * Soft-dependency adapter registration for optional tech mods and shared library mods.
 * Each registration is guarded by {@link ModList#isLoaded(String)} and wrapped in a catch block
 * so missing or changed optional mods do not affect startup.
 */
public final class ModdedCompatBootstrap {
    private static final Logger LOGGER = LogUtils.getLogger();

    private ModdedCompatBootstrap() {
    }

    public static void registerAll() {
        ModList modList = ModList.get();
        ConfigAdapterRegistry registry = ConfigAdapterRegistry.get();
        int activated = 0;

        // Primary tech mod adapters & native config card bridges (priority 1000)
        activated += tryRegister(modList, registry, "modern_industrialization", ModernIndustrializationAdapter::new);
        activated += tryRegister(modList, registry, "mekanism", MekanismConfigAdapter::new);
        activated += tryRegister(modList, registry, "ae2", Ae2ConfigAdapter::new);
        activated += tryRegister(modList, registry, "create", CreateConfigAdapter::new);
        activated += tryRegister(modList, registry, "fluxnetworks", FluxNetworksAdapter::new);
        activated += tryRegister(modList, registry, "refinedstorage", RefinedStorage2Adapter::new);

        // ATM10 dedicated tech, automation & storage adapters (priority 1000)
        activated += tryRegister(modList, registry, "industrialforegoing", IndustrialForegoingAdapter::new);
        activated += tryRegister(modList, registry, "sfm", SfmConfigAdapter::new);
        activated += tryRegister(modList, registry, "hostilenetworks", HostileNeuralNetworksAdapter::new);
        activated += tryRegister(modList, registry, "productivebees", ProductiveBeesAdapter::new);
        activated += tryRegister(modList, registry, "functionalstorage", FunctionalStorageAdapter::new);
        activated += tryRegister(modList, registry, "sophisticatedstorage", SophisticatedStorageAdapter::new);
        activated += tryRegister(modList, registry, "laserio", LaserIoAdapter::new);
        activated += tryRegister(modList, registry, "enderstorage", EnderStorageAdapter::new);
        activated += tryRegister(modList, registry, "dimstorage", DimStorageAdapter::new);
        activated += tryRegister(modList, registry, "bigreactors", ExtremeReactorsAdapter::new);
        activated += tryRegister(modList, registry, "actuallyadditions", ActuallyAdditionsAdapter::new);
        activated += tryRegister(modList, registry, "immersiveengineering", ImmersiveEngineeringAdapter::new);

        // Additional tech mod adapters (priority 1000)
        activated += tryRegister(modList, registry, "pipez", PipezConfigAdapter::new);
        activated += tryRegister(modList, registry, "enderio", EnderIoConfigAdapter::new);
        activated += tryRegister(modList, registry, "oritech", OritechConfigAdapter::new);
        activated += tryRegister(modList, registry, "powah", PowahConfigAdapter::new);
        activated += tryRegister(modList, registry, "ironfurnaces", IronFurnacesConfigAdapter::new);
        activated += tryRegister(modList, registry, "modularrouters", ModularRoutersConfigAdapter::new);
        activated += tryRegister(modList, registry, "pneumaticcraft", PneumaticCraftConfigAdapter::new);
        activated += tryRegister(modList, registry, "justdirethings", JustDireThingsConfigAdapter::new);

        // Common library base adapters (priority 500)
        activated += tryRegister(modList, registry, "titanium", TitaniumBaseAdapter::new);
        activated += tryRegister(modList, registry, "mcjtylib", McJtyLibBaseAdapter::new);
        activated += tryRegister(modList, registry, "cyclopscore", CyclopsCoreBaseAdapter::new);

        // GTCEu Modern placeholder for 1.20.1/future builds
        activated += tryRegister(modList, registry, "gtceu", GtceuModernAdapterReservation::new);

        LOGGER.info("Loaded {} optional mod compatibility adapter(s)", activated);
    }

    private static int tryRegister(
        ModList modList,
        ConfigAdapterRegistry registry,
        String modId,
        Supplier<IConfigAdapter> factory
    ) {
        if (!modList.isLoaded(modId)) {
            return 0;
        }
        try {
            IConfigAdapter adapter = factory.get();
            registry.register(adapter);
            LOGGER.debug("Activated config brush adapter '{}' for mod '{}'.", adapter.id(), modId);
            return 1;
        } catch (Throwable t) {
            LOGGER.warn("Failed to activate optional config brush adapter for mod '{}': {}", modId, t.toString());
            return 0;
        }
    }
}
