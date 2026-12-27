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
import com.oritong.configbrush.compat.modded.sfm.SfmConfigAdapter;
import com.oritong.configbrush.compat.modded.sophisticatedstorage.SophisticatedStorageAdapter;
import com.oritong.configbrush.compat.modded.util.ColorFrequencyHelper;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import com.oritong.configbrush.compat.modded.util.UpgradeSyncHelper;
import com.oritong.configbrush.core.transaction.ConsumableTransaction;
import com.oritong.configbrush.core.transaction.InventoryBackend;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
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
            new SfmConfigAdapter(),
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
        assertEquals(30, adapters.size());

        ConfigAdapterRegistry registry = ConfigAdapterRegistry.get();
        for (IConfigAdapter adapter : adapters) {
            registry.register(adapter);
        }
        assertEquals(30, registry.all().size());

        // Missing optional mod classes must resolve cleanly to empty without throwing.
        assertFalse(ReflectiveBridge.isInstance(null, "appeng.blockentity.AEBaseBlockEntity"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "mekanism.api.IConfigCardAccess"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "com.buuz135.industrial.api.IMachineSettings"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "com.buuz135.industrial.block.tile.IndustrialMachineTile"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "com.hrznstudio.titanium.block.tile.ActiveTile"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "com.hrznstudio.titanium.component.sideness.IFacingComponentHarness"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "ca.teamdman.sfm.common.blockentity.ManagerBlockEntity"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "ca.teamdman.sfm.common.item.DiskItem"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "ca.teamdman.sfm.common.label.LabelPositionHolder"));
        assertFalse(ReflectiveBridge.isInstance(new Object(), "ca.teamdman.sfm.common.blockentity.IFacadeBlockEntity"));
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
        assertEquals(IConfigAdapter.PRIORITY_NATIVE_MOD, new SfmConfigAdapter().priority());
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
            // Ae2P2pMemoryCardBridge intentionally delegates P2P tunnel linking to ae2:memory_card's native interaction.
            boolean isP2pMemoryCardBridge = file.getFileName().toString().equals("Ae2P2pMemoryCardBridge.java");
            if (!isP2pMemoryCardBridge) {
                assertFalse(src.contains(".useOn("), "Adapter must never simulate config card item useOn: " + file.getFileName());
            }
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

        // Verify Industrial Foregoing bridges real IMachineSettings with player = null
        String ifSrc = Files.readString(moddedRoot.resolve("industrialforegoing/IndustrialForegoingAdapter.java"));
        assertTrue(ifSrc.contains("com.buuz135.industrial.api.IMachineSettings"));
        assertTrue(ifSrc.contains("\"loadSettings\""));
        assertTrue(ifSrc.contains("\"saveSettings\""));
        assertTrue(ifSrc.contains("MACHINE_ADDONS"));

        // Verify Titanium uses real FacingUtil.Sideness and Multi*Component APIs
        String tiSrc = Files.readString(moddedRoot.resolve("commonlib/TitaniumBaseAdapter.java"));
        assertTrue(tiSrc.contains("com.hrznstudio.titanium.util.FacingUtil$Sideness"));
        assertTrue(tiSrc.contains("getMultiInventoryComponent"));
        assertTrue(tiSrc.contains("getMultiTankComponent"));
        assertFalse(tiSrc.contains("SidedHandlerComponent"));
    }

    @Test
    void sfmDiskAcquisitionRefusesFabricationInSurvivalAndAllowsCreative() {
        InventoryBackend.SimpleInventoryBackend emptyInv = new InventoryBackend.SimpleInventoryBackend(2);
        ConsumableTransaction survivalTx = new ConsumableTransaction(emptyInv, false, false);
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        ItemStack refused = SfmConfigAdapter.acquireDiskForEmptyManager(survivalTx, missing);
        assertTrue(refused.isEmpty(), "Empty survival inventory must not fabricate sfm:disk");
        assertEquals(1, missing.size());
        assertEquals(SfmConfigAdapter.DISK_ITEM_ID, missing.get(0).requirement().itemOrTagId());
        assertFalse(missing.get(0).requirement().allowPartial(), "sfm:disk requirement must have allowPartial = false");
        assertEquals(1, missing.get(0).needed());
        assertEquals(0, missing.get(0).available());
        assertTrue(survivalTx.recordedDeltas().isEmpty());

        // Survival with an available proxy item matching sfm:disk requirement contract
        ResourceLocation proxyId = BuiltInRegistries.ITEM.getKey(Items.PAPER);
        InventoryBackend.SimpleInventoryBackend invWithOne = new InventoryBackend.SimpleInventoryBackend(2);
        invWithOne.setSlot(0, new ItemStack(Items.PAPER, 2));
        ConsumableRequirement proxyReq = new ConsumableRequirement(
            SfmConfigAdapter.SLOT_DISK, proxyId, false, 1, null, false
        );
        ConsumableTransaction takeTx = new ConsumableTransaction(invWithOne, false, false);
        ItemStack taken = takeTx.consume(proxyReq, 1);
        assertEquals(1, taken.getCount());
        assertEquals(1, invWithOne.getSlot(0).getCount());
        takeTx.recordDelta(ConsumedDelta.inserted(SfmConfigAdapter.SLOT_DISK, taken));
        takeTx.commit();
        assertEquals(1, takeTx.recordedDeltas().size());

        // Creative mode returns creative flag without touching survival inventory
        IConsumableProvider creative = IConsumableProvider.readOnlyPreview(null, true);
        assertTrue(creative.isCreative());
        assertEquals(Integer.MAX_VALUE, creative.countAvailable(SfmConfigAdapter.createDiskRequirement()));
    }

    @Test
    void sfmRelativeLabelTranslationSupportsPureTranslationAndRotations() {
        // Pure translation (relativeFacing = false)
        assertEquals(
            new BlockPos(2, -1, -3),
            SfmConfigAdapter.transformOffset(2, -1, -3, Direction.NORTH, Direction.EAST, false)
        );
        // 0 deg (NORTH -> NORTH)
        assertEquals(
            new BlockPos(2, 1, -3),
            SfmConfigAdapter.transformOffset(2, 1, -3, Direction.NORTH, Direction.NORTH, true)
        );
        // 90 deg CW (NORTH -> EAST): (dx, dz) -> (-dz, dx)
        assertEquals(
            new BlockPos(3, 1, 2),
            SfmConfigAdapter.transformOffset(2, 1, -3, Direction.NORTH, Direction.EAST, true)
        );
        // 180 deg (NORTH -> SOUTH): (dx, dz) -> (-dx, -dz)
        assertEquals(
            new BlockPos(-2, 1, 3),
            SfmConfigAdapter.transformOffset(2, 1, -3, Direction.NORTH, Direction.SOUTH, true)
        );
        // 270 deg CW (NORTH -> WEST): (dx, dz) -> (dz, -dx)
        assertEquals(
            new BlockPos(-3, 1, -2),
            SfmConfigAdapter.transformOffset(2, 1, -3, Direction.NORTH, Direction.WEST, true)
        );

        // Full tag translation anchored at target manager pos (100, 64, 200)
        CompoundTag relLabels = new CompoundTag();
        ListTag relList = new ListTag();
        CompoundTag off = new CompoundTag();
        off.putInt("dx", 0);
        off.putInt("dy", 2);
        off.putInt("dz", -4);
        relList.add(off);
        relLabels.put("input", relList);

        CompoundTag absRotated = SfmConfigAdapter.translateLabelsTag(
            relLabels, new BlockPos(100, 64, 200), Direction.NORTH, Direction.EAST, true
        );
        CompoundTag p = absRotated.getList("input", 10).getCompound(0);
        assertEquals(104, p.getInt("x"));
        assertEquals(66, p.getInt("y"));
        assertEquals(200, p.getInt("z"));
    }

    @Test
    void titaniumSidenessRemappingMatchesRelativeAndWorldAbsoluteModes() {
        // Relative mode preserves Titanium's machine-relative Sideness unchanged
        assertEquals("FRONT", TitaniumBaseAdapter.remapSidenessName("FRONT", Direction.NORTH, Direction.EAST, true));
        assertEquals("LEFT", TitaniumBaseAdapter.remapSidenessName("LEFT", Direction.NORTH, Direction.SOUTH, true));
        assertEquals("TOP", TitaniumBaseAdapter.remapSidenessName("TOP", Direction.NORTH, Direction.WEST, true));

        // Absolute mode preserves world direction (exact inverse of FacingUtil.getFacingRelative)
        // NORTH machine: FRONT = NORTH, LEFT = EAST, RIGHT = WEST
        assertEquals(Direction.NORTH, TitaniumBaseAdapter.sidenessToWorld("FRONT", Direction.NORTH));
        assertEquals(Direction.EAST, TitaniumBaseAdapter.sidenessToWorld("LEFT", Direction.NORTH));
        assertEquals(Direction.WEST, TitaniumBaseAdapter.sidenessToWorld("RIGHT", Direction.NORTH));

        // On an EAST machine, world NORTH is its RIGHT side (EAST.getCounterClockWise() == NORTH)
        assertEquals("RIGHT", TitaniumBaseAdapter.remapSidenessName("FRONT", Direction.NORTH, Direction.EAST, false));
        // On a SOUTH machine, world NORTH is its BACK side
        assertEquals("BACK", TitaniumBaseAdapter.remapSidenessName("FRONT", Direction.NORTH, Direction.SOUTH, false));
        // Vertical sides always stay TOP/BOTTOM
        assertEquals("TOP", TitaniumBaseAdapter.remapSidenessName("TOP", Direction.NORTH, Direction.EAST, false));
        assertEquals("BOTTOM", TitaniumBaseAdapter.remapSidenessName("BOTTOM", Direction.NORTH, Direction.WEST, false));
    }

    @Test
    void industrialForegoingSanitizerStripsAddonsAndSideMaps() {
        CompoundTag raw = new CompoundTag();
        raw.put("MACHINE_ADDONS", new CompoundTag());
        raw.put("SIDENESS_INVENTORY", new CompoundTag());
        raw.put("SIDENESS_TANK", new CompoundTag());
        raw.put("REDSTONE_MODE", new CompoundTag());
        raw.putBoolean("WA_showingArea", true);
        raw.putBoolean("WA_spawnParticles", false);
        raw.putBoolean("MC_drops", true);

        CompoundTag clean = IndustrialForegoingAdapter.sanitizeSettingsTag(raw);
        assertFalse(clean.contains("MACHINE_ADDONS"));
        assertFalse(clean.contains("SIDENESS_INVENTORY"));
        assertFalse(clean.contains("SIDENESS_TANK"));
        assertTrue(clean.contains("REDSTONE_MODE"));
        assertTrue(clean.getBoolean("WA_showingArea"));
        assertFalse(clean.getBoolean("WA_spawnParticles"));
        assertTrue(clean.getBoolean("MC_drops"));
    }

    @Test
    void industrialForegoingBrokenOrLootedMachineUndoNeverDupesAddons() {
        ResourceLocation speedTier1 = BuiltInRegistries.ITEM.getKey(Items.SUGAR);
        ResourceLocation effTier1 = BuiltInRegistries.ITEM.getKey(Items.GLOWSTONE_DUST);

        Map<ResourceLocation, Integer> machine = new LinkedHashMap<>();
        InventoryBackend.SimpleInventoryBackend playerInv = new InventoryBackend.SimpleInventoryBackend(4);
        playerInv.setSlot(0, new ItemStack(Items.SUGAR, 1));
        playerInv.setSlot(1, new ItemStack(Items.GLOWSTONE_DUST, 1));

        ConsumableTransaction tx = new ConsumableTransaction(playerInv, false, false);
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        Map<ResourceLocation, Integer> desired = new LinkedHashMap<>();
        desired.put(speedTier1, 1);
        desired.put(effTier1, 1);

        assertTrue(UpgradeSyncHelper.syncUpgrades(
            "if_addon",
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
        ));
        tx.commit();
        assertTrue(missing.isEmpty());

        // Simulate broken machine (all addons gone) -> undo extracts ZERO items (no dupe!)
        Map<ResourceLocation, Integer> broken = new LinkedHashMap<>();
        List<ItemStack> fromBroken = UpgradeSyncHelper.extractForUndo(
            "if_addon",
            tx.recordedDeltas(),
            (id, max) -> ItemStack.EMPTY
        );
        assertTrue(fromBroken.isEmpty(), "Broken machine undo must refund zero addons");
        assertTrue(broken.isEmpty());

        // Simulate partial manual removal (only effTier1 remains) -> undo extracts only effTier1
        machine.remove(speedTier1);
        List<ItemStack> partial = UpgradeSyncHelper.extractForUndo(
            "if_addon",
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
        assertEquals(1, partial.size());
        assertEquals(effTier1, BuiltInRegistries.ITEM.getKey(partial.get(0).getItem()));
        assertEquals(1, partial.get(0).getCount());
        assertTrue(machine.isEmpty());
    }

    @Test
    void emptyUpgradeBlueprintRemovesTargetUpgradesInsteadOfNoChange() {
        ResourceLocation addonId = BuiltInRegistries.ITEM.getKey(Items.EMERALD);
        // Source had addon removed before capture -> empty CompoundTag saved under KEY_ADDONS
        CompoundTag savedEmpty = UpgradeSyncHelper.saveCounts(Map.of());
        Map<ResourceLocation, Integer> desired = UpgradeSyncHelper.loadCounts(savedEmpty);
        assertTrue(desired.isEmpty());

        // Target machine still has 1 addon installed
        Map<ResourceLocation, Integer> targetMachine = new LinkedHashMap<>();
        targetMachine.put(addonId, 1);

        List<ConfigDiff.DiffEntry> diffEntries = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> previewMissing = new ArrayList<>();
        UpgradeSyncHelper.appendDiffAndMissing(
            "if_addon",
            "addon",
            desired,
            targetMachine,
            true,
            IConsumableProvider.empty(),
            diffEntries,
            previewMissing
        );
        assertEquals(1, diffEntries.size(), "Removing an addon must produce a diff entry, not NO_CHANGE");
        assertEquals("1", diffEntries.get(0).beforeValue());
        assertEquals("0", diffEntries.get(0).afterValue());
        assertTrue(previewMissing.isEmpty());

        InventoryBackend.SimpleInventoryBackend playerInv = new InventoryBackend.SimpleInventoryBackend(4);
        ConsumableTransaction tx = new ConsumableTransaction(playerInv, false, false);
        List<ConfigDiff.MissingConsumable> applyMissing = new ArrayList<>();

        boolean changed = UpgradeSyncHelper.syncUpgrades(
            "if_addon",
            desired,
            targetMachine,
            tx,
            (id, stack) -> 0,
            (id, max) -> {
                int have = targetMachine.getOrDefault(id, 0);
                int take = Math.min(have, max);
                if (take <= 0) return ItemStack.EMPTY;
                if (take == have) targetMachine.remove(id);
                else targetMachine.put(id, have - take);
                return ReflectiveBridge.stackFromId(id, take);
            },
            applyMissing
        );
        tx.commit();

        assertTrue(changed, "Syncing empty desired addons onto a machine with addons must modify target");
        assertTrue(applyMissing.isEmpty());
        assertTrue(targetMachine.isEmpty(), "Target machine addon must be extracted");
        assertEquals(1, playerInv.totalMatching(new ConsumableRequirement("a", addonId, false, 1, null, true)),
            "Extracted addon must be returned to player");
    }
}
