package com.oritong.configbrush.compat.modded.gtceu;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Schema placeholder adapter for GregTech CEu Modern (for 1.20.1 Forge and future 1.21.1 builds).
 * Registered only when {@code "gtceu"} is loaded.
 *
 * <p>Planned payload keys:
 * <ul>
 *   <li>{@link #KEY_CIRCUIT_CONFIG}: programming circuit index (0-32)</li>
 *   <li>{@link #KEY_OUTPUT_FACING_ITEMS} / {@link #KEY_OUTPUT_FACING_FLUIDS}: auto-output faces</li>
 *   <li>{@link #KEY_ALLOW_INPUT_FROM_OUTPUT_ITEMS} / {@link #KEY_ALLOW_INPUT_FROM_OUTPUT_FLUIDS}</li>
 *   <li>{@link #KEY_MUFFLED}, {@link #KEY_WORKING_ENABLED}, {@link #KEY_VOIDING_MODE}, {@link #KEY_PARALLEL_LIMIT}</li>
 *   <li>{@link #KEY_COVERS}: 6-face cover consumables and sub-config (slot prefix {@link #COVER_SLOT_PREFIX})</li>
 * </ul>
 */
public final class GtceuModernAdapterReservation implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "gtceu_modern");

    public static final String CLS_META_MACHINE_BE = "com.gregtechceu.gtceu.api.blockentity.MetaMachineBlockEntity";
    public static final String COVER_SLOT_PREFIX = "gtceu_cover";

    public static final String KEY_SOURCE_FACING = "source_facing";
    public static final String KEY_CIRCUIT_CONFIG = "circuit_config";
    public static final String KEY_OUTPUT_FACING_ITEMS = "output_facing_items";
    public static final String KEY_OUTPUT_FACING_FLUIDS = "output_facing_fluids";
    public static final String KEY_AUTO_OUTPUT_ITEMS = "auto_output_items";
    public static final String KEY_AUTO_OUTPUT_FLUIDS = "auto_output_fluids";
    public static final String KEY_ALLOW_INPUT_FROM_OUTPUT_ITEMS = "allow_input_from_output_items";
    public static final String KEY_ALLOW_INPUT_FROM_OUTPUT_FLUIDS = "allow_input_from_output_fluids";
    public static final String KEY_MUFFLED = "muffled";
    public static final String KEY_WORKING_ENABLED = "working_enabled";
    public static final String KEY_VOIDING_MODE = "voiding_mode";
    public static final String KEY_PARALLEL_LIMIT = "parallel_limit";
    public static final String KEY_COVERS = "covers";

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return PRIORITY_NATIVE_MOD;
    }

    @Override
    public boolean supports(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        return be != null && ReflectiveBridge.isInstance(be, CLS_META_MACHINE_BE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (!supports(ctx) || be == null) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        ctx.targetHorizontalFacing().ifPresent(dir -> payload.putString(KEY_SOURCE_FACING, dir.getSerializedName()));
        // Reservation skeleton: full GTCEu MetaMachine binding lives in the 1.20.1 Forge / GTCEu port module.
        payload.putBoolean("reservation_only", true);
        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            List.of(),
            Map.of("status", "gtceu_reserved")
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!supports(ctx)) {
            return ConfigDiff.incompatible("Not a GTCEu Modern MetaMachine");
        }
        return ConfigDiff.incompatible("GTCEu Modern adapter is reserved for the GTCEu/1.20.1 port");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!supports(ctx)) {
            return ApplyResult.incompatible("Not a GTCEu Modern MetaMachine");
        }
        return ApplyResult.incompatible("GTCEu Modern adapter is reserved for the GTCEu/1.20.1 port");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        return List.of();
    }
}
