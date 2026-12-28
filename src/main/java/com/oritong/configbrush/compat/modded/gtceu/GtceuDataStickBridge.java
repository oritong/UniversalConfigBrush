package com.oritong.configbrush.compat.modded.gtceu;

import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Pure soft-dependency bridge enabling the Universal Config Brush to act as a native
 * GregTech CEu Modern {@code gtceu:data_stick} (闪存) on machines, hatches, and covers
 * that implement {@code IDataStickInteractable}.
 *
 * <p>Covers all native GTM targets verified against {@code gregtech-modern}:
 * <ul>
 *   <li>{@code MEInputBusPartMachine} ({@code MEInputBus} tag copy/paste)</li>
 *   <li>{@code MEInputHatchPartMachine} ({@code MEInputHatch} tag copy/paste)</li>
 *   <li>{@code MEPatternBufferPartMachine} &amp; {@code MEPatternBufferProxyPartMachine} (proxy {@code pos} binding)</li>
 *   <li>{@code ComputerMonitorCover} ({@code computer_monitor_cover_config} copy/paste)</li>
 *   <li>{@code WirelessTransmitterCover} (target coordinate/face/dim binding)</li>
 * </ul>
 *
 * <p>The virtual Data Stick NBT is stored inside the brush's ItemStack tag under
 * {@link #NBT_KEY_DATA_STICK} so it never overwrites regular brush configs or the 8 preset slots.
 */
public final class GtceuDataStickBridge {
    public static final String NBT_KEY_DATA_STICK = "config_brush_gtceu_data_stick";

    private static final ResourceLocation DATA_STICK_ID = new ResourceLocation("gtceu", "data_stick");
    private static final String CLS_DATA_STICK_INTERACTABLE =
        "com.gregtechceu.gtceu.api.machine.feature.IDataStickInteractable";
    private static final String CLS_META_MACHINE =
        "com.gregtechceu.gtceu.api.machine.MetaMachine";
    private static final String CLS_COVERABLE =
        "com.gregtechceu.gtceu.api.capability.ICoverable";
    private static final String CLS_MACHINE_OWNER =
        "com.gregtechceu.gtceu.common.machine.owner.MachineOwner";
    private static final String CLS_RESEARCH_MANAGER =
        "com.gregtechceu.gtceu.utils.ResearchManager";

    private GtceuDataStickBridge() {
    }

    /**
     * Returns true if the target block face cover or MetaMachine implements {@code IDataStickInteractable}.
     * Safe on both client and server (never mutates state).
     */
    public static boolean isDataStickTarget(@Nullable Level level, @Nullable BlockPos pos, @Nullable Direction face) {
        if (level == null || pos == null) {
            return false;
        }
        return resolveInteractable(level, pos, face) != null;
    }

    /**
     * Checks whether the player has an active virtual GTCEu Data Stick payload saved on the brush.
     */
    public static boolean hasStoredDataStick(ItemStack brushStack) {
        CompoundTag root = brushStack.getTag();
        return root != null && root.contains(NBT_KEY_DATA_STICK, Tag.TAG_COMPOUND)
            && !root.getCompound(NBT_KEY_DATA_STICK).isEmpty();
    }

    /**
     * Handles Shift+RMB (copy) or RMB (paste / bind) on any GTCEu {@code IDataStickInteractable}
     * machine, hatch, or cover. Returns {@code null} when the target is not an {@code IDataStickInteractable}
     * so normal brush capture/apply can proceed.
     */
    public static @Nullable InteractionResult tryHandleDataStickInteraction(
        ServerPlayer player,
        InteractionHand hand,
        UseOnContext context
    ) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction face = context.getClickedFace();
        Target target = resolveInteractable(level, pos, face);
        if (target == null) {
            return null;
        }

        // Respect GTM MachineOwner protection on MetaMachines.
        if (target.ownerMachine != null && !canOpenOwnerMachine(player, target.ownerMachine)) {
            return InteractionResult.FAIL;
        }

        ItemStack brushStack = player.getItemInHand(hand);
        ItemStack virtualStick = createVirtualDataStick(brushStack);
        if (virtualStick.isEmpty()) {
            return null;
        }

        CompoundTag beforeTag = virtualStick.getTag() == null ? new CompoundTag() : virtualStick.getTag().copy();
        boolean isShift = context.isSecondaryUseActive() || player.isShiftKeyDown();

        InteractionResult result;
        if (isShift) {
            if (readResearchId(virtualStick) != null) {
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            result = invokeDataStickMethod(target.interactable, "onDataStickShiftUse", player, virtualStick);
        } else {
            result = invokeDataStickMethod(target.interactable, "onDataStickUse", player, virtualStick);
        }

        if (result == null) {
            return null;
        }

        CompoundTag afterTag = virtualStick.getTag() == null ? new CompoundTag() : virtualStick.getTag().copy();
        if (!Objects.equals(beforeTag, afterTag)) {
            saveVirtualDataStick(brushStack, afterTag);
            player.inventoryMenu.broadcastChanges();
        }
        return result;
    }

    private static @Nullable Target resolveInteractable(Level level, BlockPos pos, @Nullable Direction face) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) {
            return null;
        }

        // Check cover on clicked face first (mirrors GTM DataItemBehavior.onItemUseFirst).
        if (face != null && ReflectiveBridge.isInstance(be, CLS_COVERABLE)) {
            Object coverContainer = ReflectiveBridge.invoke(be, "getCoverContainer").orElse(null);
            Object cover = coverContainer != null
                ? ReflectiveBridge.invoke(coverContainer, "getCoverAtSide", new Class<?>[]{Direction.class}, face).orElse(null)
                : ReflectiveBridge.invoke(be, "getCoverAtSide", new Class<?>[]{Direction.class}, face).orElse(null);
            if (cover != null && ReflectiveBridge.isInstance(cover, CLS_DATA_STICK_INTERACTABLE)) {
                Object ownerMachine = ReflectiveBridge.isInstance(be, CLS_META_MACHINE) ? be : null;
                return new Target(cover, ownerMachine);
            }
        }

        if (ReflectiveBridge.isInstance(be, CLS_META_MACHINE)
            && ReflectiveBridge.isInstance(be, CLS_DATA_STICK_INTERACTABLE)) {
            return new Target(be, be);
        }
        return null;
    }

    private static boolean canOpenOwnerMachine(Player player, Object machine) {
        OptionalBooleanResult res = callOwnerCheck(player, machine);
        return res.value;
    }

    private static OptionalBooleanResult callOwnerCheck(Player player, Object machine) {
        try {
            Class<?> machineCls = ReflectiveBridge.findClass(CLS_META_MACHINE).orElse(null);
            if (machineCls == null) {
                return new OptionalBooleanResult(true);
            }
            Object result = ReflectiveBridge.invokeStatic(
                CLS_MACHINE_OWNER,
                "canOpenOwnerMachine",
                new Class<?>[]{Player.class, machineCls},
                player,
                machine
            ).orElse(Boolean.TRUE);
            return new OptionalBooleanResult(ReflectiveBridge.asBoolean(result, true));
        } catch (Throwable ignored) {
            return new OptionalBooleanResult(true);
        }
    }

    private static @Nullable Object readResearchId(ItemStack stick) {
        return ReflectiveBridge.invokeStatic(
            CLS_RESEARCH_MANAGER,
            "readResearchId",
            new Class<?>[]{ItemStack.class},
            stick
        ).orElse(null);
    }

    private static @Nullable InteractionResult invokeDataStickMethod(
        Object interactable,
        String methodName,
        Player player,
        ItemStack stick
    ) {
        Object res = ReflectiveBridge.invoke(
            interactable,
            methodName,
            new Class<?>[]{Player.class, ItemStack.class},
            player,
            stick
        ).orElse(null);
        return res instanceof InteractionResult ir ? ir : null;
    }

    private static ItemStack createVirtualDataStick(ItemStack brushStack) {
        if (!BuiltInRegistries.ITEM.containsKey(DATA_STICK_ID)) {
            return ItemStack.EMPTY;
        }
        Item dataStickItem = BuiltInRegistries.ITEM.get(DATA_STICK_ID);
        ItemStack stick = new ItemStack(dataStickItem, 1);
        CompoundTag root = brushStack.getTag();
        if (root != null && root.contains(NBT_KEY_DATA_STICK, Tag.TAG_COMPOUND)) {
            CompoundTag stored = root.getCompound(NBT_KEY_DATA_STICK);
            if (!stored.isEmpty()) {
                stick.setTag(stored.copy());
            }
        }
        return stick;
    }

    private static void saveVirtualDataStick(ItemStack brushStack, CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            CompoundTag root = brushStack.getTag();
            if (root != null) {
                root.remove(NBT_KEY_DATA_STICK);
            }
        } else {
            brushStack.getOrCreateTag().put(NBT_KEY_DATA_STICK, tag.copy());
        }
    }

    private record Target(Object interactable, @Nullable Object ownerMachine) {
    }

    private record OptionalBooleanResult(boolean value) {
    }
}
