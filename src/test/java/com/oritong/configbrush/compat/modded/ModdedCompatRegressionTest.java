package com.oritong.configbrush.compat.modded;

import com.oritong.configbrush.api.ConfigAdapterRegistry;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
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
import com.oritong.configbrush.compat.modded.sophisticatedstorage.SophisticatedStorageAdapter;
import com.oritong.configbrush.compat.modded.util.ColorFrequencyHelper;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import com.oritong.configbrush.compat.modded.util.UpgradeSyncHelper;
import com.oritong.configbrush.core.transaction.ConsumableTransaction;
import com.oritong.configbrush.core.transaction.InventoryBackend;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests for optional modded compatibility adapters, native config-card bridges,
 * priority ordering, dye anti-dupe transactions, and upgrade sync accounting.
 */
class ModdedCompatRegressionTest {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void setUp() {
        ConfigAdapterRegistry.get().clearForTests();
    }

    @AfterEach
    void tearDown() {
        ConfigAdapterRegistry.get().clearForTests();
    }

    private static List<IConfigAdapter> instantiateAllAdapters() {
        return List.of(
            // Native / primary tech mods (1000)
            new ModernIndustrializationAdapter(),
            new MekanismConfigAdapter(),
            new Ae2ConfigAdapter(),
            new CreateConfigAdapter(),
            new FluxNetworksAdapter(),
            new RefinedStorage2Adapter(),
            // ATM10 dedicated adapters (1000)
            new IndustrialForegoingAdapter(),
            new HostileNeuralNetworksAdapter(),
            new ProductiveBeesAdapter(),
            new FunctionalStorageAdapter(),
            new SophisticatedStorageAdapter(),
            new LaserIoAdapter(),
            new EnderStorageAdapter(),
            new DimStorageAdapter(),
            new ExtremeReactorsAdapter(),
            new ActuallyAdditionsAdapter(),
            new ImmersiveEngineeringAdapter(),
            // Second-tier tech mods (1000)
            new PipezConfigAdapter(),
            new EnderIoConfigAdapter(),
            new OritechConfigAdapter(),
            new PowahConfigAdapter(),
            new IronFurnacesConfigAdapter(),
            new ModularRoutersConfigAdapter(),
            new PneumaticCraftConfigAdapter(),
            new JustDireThingsConfigAdapter(),
            // Common library bases (500)
            new TitaniumBaseAdapter(),
            new McJtyLibBaseAdapter(),
            new CyclopsCoreBaseAdapter(),
            // Reservation (1000)
            new GtceuModernAdapterReservation()
        );
    }

    @Test
    void bootstrapAndAllAdaptersLoadCleanlyWithoutOptionalMods() {
        if (ModList.get() != null) {
            assertDoesNotThrow(ModdedCompatBootstrap::registerAll);
        }

        List<IConfigAdapter> adapters = assertDoesNotThrow(ModdedCompatRegressionTest::instantiateAllAdapters);
        assertEquals(29, adapters.size());

        ConfigAdapterRegistry registry = ConfigAdapterRegistry.get();
        for (IConfigAdapter adapter : adapters) {
            registry.register(adapter);
        }
        assertEquals(29, registry.all().size());

        // Missing optional mod classes must resolve cleanly to empty without throwing.
        assertFalse(ReflectiveBridge.isInstance(null, "appeng.blockentity.AEBaseBlockEntity"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "mekanism.api.IConfigCardAccess"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "com.buuz135.industrial.block.tile.IndustrialMachineTile"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "dev.shadowsoffire.hostilenetworks.tile.LootFabTileEntity"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "cy.jdkdigital.productivebees.common.block.entity.AdvancedBeehiveBlockEntity"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "com.buuz135.functionalstorage.block.tile.ControllableDrawerTile"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "net.p3pp3rf1y.sophisticatedstorage.block.StorageBlockEntity"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "com.direwolf20.laserio.common.blockentities.LaserNodeBE"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "codechicken.enderstorage.tile.TileFrequencyOwner"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "edivad99.dimstorage.block.entity.BlockEntityBaseDim"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "it.zerono.mods.extremereactors.gamecontent.multiblock.reactor.part.ReactorControlRodEntity"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "blusunrize.immersiveengineering.common.blocks.IEBlockInterfaces$IConfigurableSides"));
    }

    @Test
    void priorityOrderingPlacesNativeAboveCommonLibAboveVanillaAboveDatapack() {
        assertTrue(IConfigAdapter.PRIORITY_NATIVE_MOD > IConfigAdapter.PRIORITY_COMMON_LIB);
        assertTrue(IConfigAdapter.PRIORITY_COMMON_LIB > IConfigAdapter.PRIORITY_VANILLA);
        assertTrue(IConfigAdapter.PRIORITY_VANILLA > IConfigAdapter.PRIORITY_DATAPACK_MAX);

        ConfigAdapterRegistry registry = ConfigAdapterRegistry.get();
        for (IConfigAdapter adapter : instantiateAllAdapters()) {
            registry.register(adapter);
        }

        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new Ae2ConfigAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new MekanismConfigAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new ModernIndustrializationAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new IndustrialForegoingAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new HostileNeuralNetworksAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new ProductiveBeesAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new FunctionalStorageAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new SophisticatedStorageAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new LaserIoAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new EnderStorageAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new DimStorageAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new ExtremeReactorsAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new ActuallyAdditionsAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new ImmersiveEngineeringAdapter().priority());

        assertEquals(IConfigAdapter.PRIORITY_COMMON_LIB, new TitaniumBaseAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_COMMON_LIB, new McJtyLibBaseAdapter().priority());
        assertEquals(IConfigAdapter.PRIORITY_COMMON_LIB, new CyclopsCoreBaseAdapter().priority());

        List<IConfigAdapter> sorted = registry.all();
        for (int i = 1; i < sorted.size(); i++) {
            assertTrue(sorted.get(i - 1).priority() >= sorted.get(i).priority(),
                "Registry must be sorted in descending priority order");
        }
    }

    @Test
    void ae2SanitizerStripsUpgradesAndPatternsButKeepsVirtualSettings() {
        CompoundTag raw = new CompoundTag();
        raw.putString("ae2:exported_settings", "kept");
        raw.putInt("ae2:exported_priority", 42);
        raw.putString("ae2:exported_config_inv", "ghost_filters");
        raw.putShort("ae2:exported_p2p_frequency", (short) 0x1234);
        raw.putString("extendedae:custom_setting", "ok");
        // Unsafe / display-only keys
        raw.putString("ae2:exported_upgrades", "MUST_STRIP");
        raw.putString("ae2:exported_patterns", "MUST_STRIP");
        raw.putString("ae2:exported_settings_source", "MUST_STRIP");
        raw.putString("ae2:exported_custom_name", "MUST_STRIP");
        raw.putString("ae2:memory_card_colors", "MUST_STRIP");
        raw.putString("minecraft:custom_name", "MUST_STRIP");
        raw.putString("addon:exported_upgrade_cards", "MUST_STRIP");
        raw.putString("addon:exported_pattern_list", "MUST_STRIP");

        CompoundTag clean = Ae2ConfigAdapter.sanitizeMemoryCardTag(raw);

        assertTrue(clean.contains("ae2:exported_settings"));
        assertTrue(clean.contains("ae2:exported_priority"));
        assertTrue(clean.contains("ae2:exported_config_inv"));
        assertTrue(clean.contains("ae2:exported_p2p_frequency"));
        assertTrue(clean.contains("extendedae:custom_setting"));

        assertFalse(clean.contains("ae2:exported_upgrades"));
        assertFalse(clean.contains("ae2:exported_patterns"));
        assertFalse(clean.contains("ae2:exported_settings_source"));
        assertFalse(clean.contains("ae2:exported_custom_name"));
        assertFalse(clean.contains("ae2:memory_card_colors"));
        assertFalse(clean.contains("minecraft:custom_name"));
        assertFalse(clean.contains("addon:exported_upgrade_cards"));
        assertFalse(clean.contains("addon:exported_pattern_list"));
    }

    @Test
    void mekanismSanitizerStripsInventoryUpgradesTanksAndSecurity() {
        CompoundTag raw = new CompoundTag();
        raw.putString("component_config", "sides");
        raw.putString("component_ejector", "eject");
        raw.putInt("control_type", 2);
        raw.putString("dumping", "IDLE");
        raw.putString("component_frequency", "freq");
        // Disallowed keys
        raw.putString("items", "STRIP");
        raw.putString("upgrades", "STRIP");
        raw.putString("component_upgrade", "STRIP");
        raw.putString("energy_containers", "STRIP");
        raw.putString("energy", "STRIP");
        raw.putString("fluid_tanks", "STRIP");
        raw.putString("chemical_tanks", "STRIP");
        raw.putString("gas_tanks", "STRIP");
        raw.putString("infusion_tanks", "STRIP");
        raw.putString("pigment_tanks", "STRIP");
        raw.putString("slurry_tanks", "STRIP");
        raw.putString("security_mode", "STRIP");
        raw.putString("component_security", "STRIP");
        raw.putString("owner", "STRIP");
        raw.putString("data_name", "STRIP");
        raw.putString("data_type", "STRIP");
        raw.putString("progress", "STRIP");
        raw.putString("stored", "STRIP");
        raw.putString("addon_upgrade_slots", "STRIP");

        CompoundTag clean = MekanismConfigAdapter.sanitizeConfigCardData(raw);

        assertTrue(clean.contains("component_config"));
        assertTrue(clean.contains("component_ejector"));
        assertTrue(clean.contains("control_type"));
        assertTrue(clean.contains("dumping"));
        assertTrue(clean.contains("component_frequency"));

        for (String forbidden : MekanismConfigAdapter.DISALLOWED_CARD_KEYS) {
            assertFalse(clean.contains(forbidden), "Forbidden key must be stripped: " + forbidden);
        }
        assertFalse(clean.contains("addon_upgrade_slots"));
    }

    @Test
    void dyeFrequencyHelperEnforcesAllOrNothingAndNeverRefundsOnUndo() {
        DyeColor[] current = {DyeColor.WHITE, DyeColor.WHITE, DyeColor.WHITE};
        DyeColor[] desired = {DyeColor.RED, DyeColor.RED, DyeColor.BLUE};

        Map<DyeColor, Integer> cost = ColorFrequencyHelper.computeDyeCost(current, desired);
        assertEquals(2, cost.get(DyeColor.RED));
        assertEquals(1, cost.get(DyeColor.BLUE));
        assertEquals(2, cost.size());

        // Matching channel costs 0 dyes
        DyeColor[] partialMatch = {DyeColor.RED, DyeColor.WHITE, DyeColor.BLUE};
        Map<DyeColor, Integer> deltaCost = ColorFrequencyHelper.computeDyeCost(partialMatch, desired);
        assertEquals(1, deltaCost.get(DyeColor.RED));
        assertEquals(1, deltaCost.size());

        // Short 1 red dye -> must consume ZERO dyes and fail cleanly (no half-apply!)
        InventoryBackend.SimpleInventoryBackend shortInv = new InventoryBackend.SimpleInventoryBackend(2);
        shortInv.setSlot(0, new ItemStack(Items.RED_DYE, 1));
        shortInv.setSlot(1, new ItemStack(Items.BLUE_DYE, 1));
        ConsumableTransaction shortTx = new ConsumableTransaction(shortInv, false, false);
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        assertFalse(ColorFrequencyHelper.consumeDyesAllOrNothing("es_dye", current, desired, shortTx, missing));
        assertEquals(1, missing.size());
        assertEquals(2, missing.get(0).needed());
        assertEquals(1, missing.get(0).available());
        assertEquals(1, shortInv.getSlot(0).getCount(), "Red dye must remain untouched on failure");
        assertEquals(1, shortInv.getSlot(1).getCount(), "Blue dye must remain untouched on failure");

        // Exact dyes present -> consumes 2 red + 1 blue, records NO extractable undo delta
        InventoryBackend.SimpleInventoryBackend fullInv = new InventoryBackend.SimpleInventoryBackend(2);
        fullInv.setSlot(0, new ItemStack(Items.RED_DYE, 3));
        fullInv.setSlot(1, new ItemStack(Items.BLUE_DYE, 1));
        ConsumableTransaction fullTx = new ConsumableTransaction(fullInv, false, false);
        List<ConfigDiff.MissingConsumable> noMissing = new ArrayList<>();

        assertTrue(ColorFrequencyHelper.consumeDyesAllOrNothing("es_dye", current, desired, fullTx, noMissing));
        assertTrue(noMissing.isEmpty());
        assertEquals(1, fullInv.getSlot(0).getCount());
        assertTrue(fullInv.getSlot(1).isEmpty());
        assertTrue(fullTx.recordedDeltas().isEmpty(), "Dyes must not be recorded as extractable deltas");

        // Creative mode skips deduction entirely
        IConsumableProvider creative = IConsumableProvider.readOnlyPreview(null, true);
        assertTrue(ColorFrequencyHelper.findMissingDyes("es_dye", current, desired, creative).isEmpty());
        assertTrue(ColorFrequencyHelper.consumeDyesAllOrNothing("es_dye", current, desired, creative, new ArrayList<>()));

        // All-or-nothing requirement flag check
        List<ConsumableRequirement> reqs = ColorFrequencyHelper.buildRequirements("es_dye", desired);
        for (ConsumableRequirement req : reqs) {
            assertFalse(req.allowPartial(), "Dye requirements must have allowPartial = false");
        }
    }

    @Test
    void upgradeSyncHelperConsumesOnlyNetDeltaAndExtractsOnlyPhysicalRemainder() {
        ResourceLocation emeraldId = BuiltInRegistries.ITEM.getKey(Items.EMERALD);
        ResourceLocation diamondId = BuiltInRegistries.ITEM.getKey(Items.DIAMOND);

        Map<ResourceLocation, Integer> machine = new LinkedHashMap<>();
        machine.put(emeraldId, 2); // already has 2 emeralds
        machine.put(diamondId, 1); // excess 1 diamond to remove & return

        Map<ResourceLocation, Integer> desired = new LinkedHashMap<>();
        desired.put(emeraldId, 4); // net +2 emeralds needed

        InventoryBackend.SimpleInventoryBackend playerInv = new InventoryBackend.SimpleInventoryBackend(4);
        playerInv.setSlot(0, new ItemStack(Items.EMERALD, 3));
        ConsumableTransaction tx = new ConsumableTransaction(playerInv, false, false);
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        boolean changed = UpgradeSyncHelper.syncUpgrades(
            "test_upg",
            desired,
            machine,
            tx,
            (id, stack) -> {
                machine.merge(id, stack.getCount(), Integer::sum);
                return stack.getCount();
            },
            (id, max) -> {
                int have = machine.getOrDefault(id, 0);
                int take = Math.min(have, max);
                if (take <= 0) return ItemStack.EMPTY;
                if (take == have) machine.remove(id);
                else machine.put(id, have - take);
                return ReflectiveBridge.stackFromId(id, take);
            },
            missing
        );
        tx.commit();

        assertTrue(changed);
        assertTrue(missing.isEmpty());
        assertEquals(4, machine.get(emeraldId));
        assertFalse(machine.containsKey(diamondId));
        assertEquals(1, playerInv.totalMatching(new ConsumableRequirement("e", emeraldId, false, 1, null, true)),
            "Only net +2 emeralds should be consumed from player");
        assertEquals(1, playerInv.totalMatching(new ConsumableRequirement("d", diamondId, false, 1, null, true)),
            "Removed excess diamond must be returned to player");

        // Player manually steals 1 emerald from machine before undo -> undo extracts only 1 remaining!
        machine.put(emeraldId, 1);
        List<ItemStack> refunded = UpgradeSyncHelper.extractForUndo(
            "test_upg",
            tx.recordedDeltas(),
            (id, max) -> {
                int have = machine.getOrDefault(id, 0);
                int take = Math.min(have, max);
                if (take <= 0) return ItemStack.EMPTY;
                if (take == have) machine.remove(id);
                else machine.put(id, have - take);
                return ReflectiveBridge.stackFromId(id, take);
            }
        );
        assertEquals(1, refunded.size());
        assertEquals(1, refunded.get(0).getCount());
        assertFalse(machine.containsKey(emeraldId));
    }

    @Test
    void bridgedAdaptersNeverCallChatEmittingConfigCardItemUseOn() throws IOException {
        Path projectDir = Path.of(System.getProperty("config_brush.projectDir", "."));
        Path moddedRoot = projectDir.resolve("src/main/java/com/oritong/configbrush/compat/modded");
        assertTrue(Files.isDirectory(moddedRoot), "Expected modded compat directory at " + moddedRoot);

        List<Path> javaFiles = Files.walk(moddedRoot)
            .filter(p -> p.toString().endsWith(".java"))
            .toList();
        assertFalse(javaFiles.isEmpty());

        for (Path file : javaFiles) {
            String src = Files.readString(file);
            assertFalse(src.contains(".useOn("), "Adapter must never simulate config card item useOn: " + file.getFileName());
            assertFalse(src.contains("displayClientMessage"), "Adapter must not emit mod chat spam: " + file.getFileName());
            assertFalse(src.contains("sendSystemMessage"), "Adapter must not emit mod chat spam: " + file.getFileName());
        }

        // Verify AE2 explicitly documents and passes null player to importSettings
        String ae2Src = Files.readString(moddedRoot.resolve("ae2/Ae2ConfigAdapter.java"));
        assertTrue(ae2Src.contains("memoryCardMode, mapOpt.get(), null"),
            "Ae2ConfigAdapter must pass null player to importSettings");

        // Verify Mekanism uses real 1.21.x post-process hook name configurationDataSet
        String mekSrc = Files.readString(moddedRoot.resolve("mekanism/MekanismConfigAdapter.java"));
        assertTrue(mekSrc.contains("\"configurationDataSet\""),
            "MekanismConfigAdapter must invoke configurationDataSet()");
    }
}
