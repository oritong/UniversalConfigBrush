package com.oritong.configbrush.compat.modded;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.CompatibilityStatus;
import com.oritong.configbrush.api.ConfigAdapterRegistry;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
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
import com.oritong.configbrush.compat.vanilla.CrafterConfigAdapter;
import com.oritong.configbrush.compat.vanilla.RedstoneConfigAdapter;
import com.oritong.configbrush.compat.vanilla.SignConfigAdapter;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests guaranteeing cross-mod config isolation, empty-shell capture rejection,
 * namespace gating, and elimination of false-positive {@link CompatibilityStatus#NO_CHANGE}
 * results across the unified dispatcher and all registered adapters.
 */
class CrossModCompatibilityTest {
    private static Level stubLevel;

    @BeforeAll
    static void bootstrapRegistries() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Unsafe unsafe = (Unsafe) f.get(null);
        stubLevel = (Level) unsafe.allocateInstance(ServerLevel.class);
    }

    @BeforeEach
    void setUp() {
        ConfigAdapterRegistry.get().clearForTests();
    }

    @AfterEach
    void tearDown() {
        ConfigAdapterRegistry.get().clearForTests();
    }

    @Test
    void crossModAdapterAToModBIsStrictlyIncompatible() {
        ResourceLocation adapterAId = ResourceLocation.fromNamespaceAndPath("testmod_a", "adapter_a");
        ResourceLocation adapterBId = ResourceLocation.fromNamespaceAndPath("testmod_b", "adapter_b");
        ResourceLocation modAMachineId = ResourceLocation.fromNamespaceAndPath("mod_a", "machine");

        BlockState blockA = Blocks.IRON_BLOCK.defaultBlockState();
        BlockState blockB = Blocks.GOLD_BLOCK.defaultBlockState();

        IConfigAdapter adapterA = new FakeAdapter(adapterAId, Set.of(blockA), Set.of("mode"), true);
        IConfigAdapter adapterB = new FakeAdapter(adapterBId, Set.of(blockB), Set.of("speed"), true);

        ConfigAdapterRegistry registry = ConfigAdapterRegistry.get();
        registry.register(adapterA);
        registry.register(adapterB);

        CompoundTag payload = new CompoundTag();
        payload.putString("mode", "fast");
        BrushConfigData modAConfig = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            adapterAId,
            modAMachineId,
            "Mod A Machine",
            payload,
            List.of(),
            Map.of()
        );

        BrushContext ctxB = new BrushContext(stubLevel, BlockPos.ZERO, blockB, null, null, Direction.NORTH, null);
        ApplyOptions options = ApplyOptions.preview(true, true, false, Direction.NORTH);

        ConfigDiff preview = registry.dispatchPreviewDiff(ctxB, modAConfig, options, id -> false);
        assertEquals(CompatibilityStatus.INCOMPATIBLE, preview.status(),
            "Cross-mod preview must return INCOMPATIBLE, never NO_CHANGE");

        ConfigAdapterRegistry.DispatchApplyResult apply = registry.dispatchApply(
            ctxB, modAConfig, options, IConsumableProvider.empty(), id -> false
        );
        assertEquals(CompatibilityStatus.INCOMPATIBLE, apply.result().status(),
            "Cross-mod apply must return INCOMPATIBLE, never NO_CHANGE");
        assertFalse(apply.result().modified());
    }

    @Test
    void commonBaseAdapterRejectsUnrelatedNamespacesAndAllowsSameNamespace() {
        ResourceLocation commonId = ResourceLocation.fromNamespaceAndPath("testmod", "common_base");
        BlockState targetState = Blocks.IRON_BLOCK.defaultBlockState(); // namespace "minecraft"

        IConfigAdapter commonAdapter = new FakeAdapter(commonId, Set.of(targetState), Set.of("redstone_mode"), false);
        ConfigAdapterRegistry registry = ConfigAdapterRegistry.get();
        registry.register(commonAdapter);

        BrushContext targetCtx = new BrushContext(stubLevel, BlockPos.ZERO, targetState, null, null, Direction.NORTH, null);
        ApplyOptions options = ApplyOptions.preview(false, true, false, Direction.NORTH);

        CompoundTag payload = new CompoundTag();
        payload.putString("redstone_mode", "high");

        // Foreign source namespace (mod_x -> minecraft) must be rejected as INCOMPATIBLE.
        BrushConfigData foreignData = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            commonId,
            ResourceLocation.fromNamespaceAndPath("mod_x", "machine"),
            "Mod X Machine",
            payload,
            List.of(),
            Map.of()
        );
        assertEquals(CompatibilityStatus.INCOMPATIBLE,
            registry.dispatchPreviewDiff(targetCtx, foreignData, options, id -> false).status());
        assertEquals(CompatibilityStatus.INCOMPATIBLE,
            registry.dispatchApply(targetCtx, foreignData, options, IConsumableProvider.empty(), id -> false).result().status());

        // Same namespace (minecraft -> minecraft) is accepted and returns NO_CHANGE when matching.
        BrushConfigData sameNsData = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            commonId,
            ResourceLocation.withDefaultNamespace("iron_block"),
            "Iron Block",
            payload,
            List.of(),
            Map.of()
        );
        assertEquals(CompatibilityStatus.NO_CHANGE,
            registry.dispatchPreviewDiff(targetCtx, sameNsData, options, id -> false).status());
        assertEquals(CompatibilityStatus.NO_CHANGE,
            registry.dispatchApply(targetCtx, sameNsData, options, IConsumableProvider.empty(), id -> false).result().status());

        // Real common-lib adapters strictly enforce same-namespace matching.
        for (IConfigAdapter baseAdapter : List.of(
            new TitaniumBaseAdapter(),
            new McJtyLibBaseAdapter(),
            new CyclopsCoreBaseAdapter()
        )) {
            assertFalse(baseAdapter.isCompatibleNamespace("mod_y", "mod_x"),
                baseAdapter.id() + " must reject cross-namespace apply");
            assertTrue(baseAdapter.isCompatibleNamespace("mod_x", "mod_x"),
                baseAdapter.id() + " must allow same-namespace apply");
        }
    }

    @Test
    void ecosystemNamespaceAllowlistsMatchOnlyIntendedAddons() {
        Ae2ConfigAdapter ae2 = new Ae2ConfigAdapter();
        assertTrue(ae2.isCompatibleNamespace("extendedae", "ae2"));
        assertTrue(ae2.isCompatibleNamespace("advancedae", "megacells"));
        assertFalse(ae2.isCompatibleNamespace("mekanism", "ae2"));

        MekanismConfigAdapter mek = new MekanismConfigAdapter();
        assertTrue(mek.isCompatibleNamespace("mekanismgenerators", "mekanism"));
        assertTrue(mek.isCompatibleNamespace("mekanism_extras", "mekanism"));
        assertFalse(mek.isCompatibleNamespace("ae2", "mekanism"));

        ModernIndustrializationAdapter mi = new ModernIndustrializationAdapter();
        assertTrue(mi.isCompatibleNamespace("extended_industrialization", "modern_industrialization"));
        assertTrue(mi.isCompatibleNamespace("industrialization_overdrive", "modern_industrialization"));
        assertFalse(mi.isCompatibleNamespace("create", "modern_industrialization"));

        IndustrialForegoingAdapter ifAdapter = new IndustrialForegoingAdapter();
        assertTrue(ifAdapter.isCompatibleNamespace("industrialforegoingsouls", "industrialforegoing"));
        assertFalse(ifAdapter.isCompatibleNamespace("mekanism", "industrialforegoing"));

        SignConfigAdapter sign = new SignConfigAdapter();
        assertTrue(sign.isCompatibleNamespace("biomesoplenty", "minecraft"));
    }

    @Test
    void unmappablePayloadFieldsReturnIncompatibleNotNoChange() {
        ResourceLocation adapterId = ResourceLocation.fromNamespaceAndPath("testmod", "partial_machine");
        BlockState state = Blocks.DIAMOND_BLOCK.defaultBlockState();

        // Adapter supports only "supported_key", but incoming payload contains only "unsupported_key".
        IConfigAdapter adapter = new FakeAdapter(adapterId, Set.of(state), Set.of("supported_key"), true);
        ConfigAdapterRegistry registry = ConfigAdapterRegistry.get();
        registry.register(adapter);

        CompoundTag disjointPayload = new CompoundTag();
        disjointPayload.putString("unsupported_key", "value");
        BrushConfigData disjointData = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            adapterId,
            ResourceLocation.withDefaultNamespace("diamond_block"),
            "Disjoint",
            disjointPayload,
            List.of(),
            Map.of()
        );

        BrushContext ctx = new BrushContext(stubLevel, BlockPos.ZERO, state, null, null, Direction.NORTH, null);
        ApplyOptions options = ApplyOptions.preview(false, true, false, Direction.NORTH);

        ConfigDiff diff = registry.dispatchPreviewDiff(ctx, disjointData, options, id -> false);
        assertEquals(CompatibilityStatus.INCOMPATIBLE, diff.status(),
            "Payload with zero recognized fields must return INCOMPATIBLE, not NO_CHANGE");

        ApplyResult applied = registry.dispatchApply(ctx, disjointData, options, IConsumableProvider.empty(), id -> false).result();
        assertEquals(CompatibilityStatus.INCOMPATIBLE, applied.status());
        assertFalse(applied.modified());
    }

    @Test
    void emptyShellConfigsRejectedWhileExplicitEmptyUpgradeMapsPreserved() {
        ResourceLocation adapterId = ResourceLocation.fromNamespaceAndPath("testmod", "shell_test");
        ResourceLocation blockId = ResourceLocation.fromNamespaceAndPath("testmod", "machine");

        BrushConfigData completelyEmpty = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION, adapterId, blockId, "Empty", new CompoundTag(), List.of(), Map.of()
        );
        assertFalse(completelyEmpty.hasEffectiveConfig(), "Empty payload and empty consumables must be rejected");

        CompoundTag onlyFacing = new CompoundTag();
        onlyFacing.putString("source_facing", "north");
        BrushConfigData facingShell = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION, adapterId, blockId, "FacingOnly", onlyFacing, List.of(), Map.of()
        );
        assertFalse(facingShell.hasEffectiveConfig(), "source_facing-only payload must be rejected");

        CompoundTag onlyKindAndFacing = new CompoundTag();
        onlyKindAndFacing.putString("kind", "machine");
        onlyKindAndFacing.putString("source_facing", "south");
        BrushConfigData kindShell = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION, adapterId, blockId, "KindOnly", onlyKindAndFacing, List.of(), Map.of()
        );
        assertFalse(kindShell.hasEffectiveConfig(), "kind + source_facing-only payload must be rejected");

        // Deliberate 0-addon capture (stores explicit empty compound under "addons") must be preserved.
        CompoundTag zeroAddons = new CompoundTag();
        zeroAddons.putString("source_facing", "north");
        zeroAddons.put("addons", new CompoundTag());
        BrushConfigData zeroAddonConfig = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION, adapterId, blockId, "ZeroAddons", zeroAddons, List.of(), Map.of()
        );
        assertTrue(zeroAddonConfig.hasEffectiveConfig(), "Explicit empty addons map must be accepted");

        // Deliberate 0-upgrade capture (stores explicit empty compound under "upgrades") must be preserved.
        CompoundTag zeroUpgrades = new CompoundTag();
        zeroUpgrades.put("upgrades", new CompoundTag());
        BrushConfigData zeroUpgradeConfig = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION, adapterId, blockId, "ZeroUpgrades", zeroUpgrades, List.of(), Map.of()
        );
        assertTrue(zeroUpgradeConfig.hasEffectiveConfig(), "Explicit empty upgrades map must be accepted");

        // Consumables alone also constitute an effective config.
        BrushConfigData consumablesOnly = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            adapterId,
            blockId,
            "Consumable",
            new CompoundTag(),
            List.of(new ConsumableRequirement("slot", ResourceLocation.withDefaultNamespace("redstone"), false, 1, null, true)),
            Map.of()
        );
        assertTrue(consumablesOnly.hasEffectiveConfig());
    }

    @Test
    void allRegisteredAdaptersRejectForeignAdapterIdAsIncompatible() {
        List<IConfigAdapter> adapters = new ArrayList<>(List.of(
            new ModernIndustrializationAdapter(),
            new MekanismConfigAdapter(),
            new Ae2ConfigAdapter(),
            new CreateConfigAdapter(),
            new FluxNetworksAdapter(),
            new RefinedStorage2Adapter(),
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
            new PipezConfigAdapter(),
            new EnderIoConfigAdapter(),
            new OritechConfigAdapter(),
            new PowahConfigAdapter(),
            new IronFurnacesConfigAdapter(),
            new ModularRoutersConfigAdapter(),
            new PneumaticCraftConfigAdapter(),
            new JustDireThingsConfigAdapter(),
            new TitaniumBaseAdapter(),
            new McJtyLibBaseAdapter(),
            new CyclopsCoreBaseAdapter(),
            new GtceuModernAdapterReservation(),
            new CrafterConfigAdapter(),
            new RedstoneConfigAdapter(),
            new SignConfigAdapter()
        ));

        CompoundTag foreignPayload = new CompoundTag();
        foreignPayload.putString("some_setting", "value");
        BrushConfigData foreignData = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ResourceLocation.fromNamespaceAndPath("foreign_mod", "foreign_adapter"),
            ResourceLocation.fromNamespaceAndPath("foreign_mod", "foreign_machine"),
            "Foreign Machine",
            foreignPayload,
            List.of(),
            Map.of()
        );

        BrushContext ctx = new BrushContext(
            stubLevel, BlockPos.ZERO, Blocks.STONE.defaultBlockState(), null, null, Direction.NORTH, null
        );
        ApplyOptions options = ApplyOptions.preview(false, true, false, Direction.NORTH);

        for (IConfigAdapter adapter : adapters) {
            assertFalse(adapter.isCompatibleTarget(ctx, foreignData),
                adapter.id() + " must reject foreign adapterId in isCompatibleTarget");

            ConfigDiff preview = adapter.previewDiff(ctx, foreignData, options);
            assertEquals(CompatibilityStatus.INCOMPATIBLE, preview.status(),
                adapter.id() + " previewDiff must return INCOMPATIBLE for foreign config");
            assertNotEquals(CompatibilityStatus.NO_CHANGE, preview.status());

            ApplyResult applied = adapter.apply(ctx, foreignData, options, IConsumableProvider.empty());
            assertEquals(CompatibilityStatus.INCOMPATIBLE, applied.status(),
                adapter.id() + " apply must return INCOMPATIBLE for foreign config");
            assertFalse(applied.modified());
        }
    }

    private static final class FakeAdapter implements IConfigAdapter {
        private final ResourceLocation id;
        private final Set<BlockState> supportedStates;
        private final Set<String> knownKeys;
        private final boolean allowAnyNamespace;

        FakeAdapter(
            ResourceLocation id,
            Set<BlockState> supportedStates,
            Set<String> knownKeys,
            boolean allowAnyNamespace
        ) {
            this.id = id;
            this.supportedStates = supportedStates;
            this.knownKeys = knownKeys;
            this.allowAnyNamespace = allowAnyNamespace;
        }

        @Override
        public ResourceLocation id() {
            return id;
        }

        @Override
        public boolean supports(BrushContext ctx) {
            return supportedStates.contains(ctx.state());
        }

        @Override
        public boolean isCompatibleNamespace(String targetNamespace, String sourceNamespace) {
            return allowAnyNamespace || IConfigAdapter.super.isCompatibleNamespace(targetNamespace, sourceNamespace);
        }

        @Override
        public Optional<BrushConfigData> capture(BrushContext ctx) {
            return Optional.empty();
        }

        @Override
        public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
            if (!isCompatibleTarget(ctx, data)) {
                return ConfigDiff.incompatible("Incompatible target");
            }
            CompoundTag payload = data.virtualPayload();
            boolean comparedAny = false;
            for (String key : payload.getAllKeys()) {
                if (knownKeys.contains(key)) {
                    comparedAny = true;
                }
            }
            if (!comparedAny) {
                return ConfigDiff.incompatible("No matching fields");
            }
            return ConfigDiff.noChange("Already matches");
        }

        @Override
        public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
            if (!isCompatibleTarget(ctx, data)) {
                return ApplyResult.incompatible("Incompatible target");
            }
            CompoundTag payload = data.virtualPayload();
            boolean comparedAny = false;
            for (String key : payload.getAllKeys()) {
                if (knownKeys.contains(key)) {
                    comparedAny = true;
                }
            }
            if (!comparedAny) {
                return ApplyResult.incompatible("No matching fields");
            }
            return ApplyResult.noChange("Already matches");
        }
    }
}
