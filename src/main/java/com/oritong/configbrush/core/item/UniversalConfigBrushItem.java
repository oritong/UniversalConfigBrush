package com.oritong.configbrush.core.item;

import com.oritong.chocomocha_core.api.client.TooltipBuilder;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushMode;
import com.oritong.configbrush.compat.modded.ae2.Ae2P2pMemoryCardBridge;
import com.oritong.configbrush.compat.modded.gtceu.GtceuDataStickBridge;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import com.oritong.configbrush.core.interaction.BrushInteractionService;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * The Universal Config Brush tool item (Minecraft 1.20.1 Forge).
 * Single-stack, unbreakable, unenchantable, storing all config and preset state in ItemStack NBT.
 * Acts as a native AE2 Memory Card on P2P tunnels and as a native GTCEu Data Stick (闪存) on
 * {@code IDataStickInteractable} machines, hatches, and covers.
 */
public class UniversalConfigBrushItem extends Item {
    public UniversalConfigBrushItem() {
        super(new Properties().stacksTo(1));
    }

    @Override
    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || oldStack.getItem() != newStack.getItem();
    }

    @Override
    public boolean isEnchantable(ItemStack stack) {
        return false;
    }

    @Override
    public boolean isBookEnchantable(ItemStack stack, ItemStack book) {
        return false;
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }
        InteractionHand hand = context.getHand();
        Vec3 hitLocation = context.getClickLocation();

        // AE2 P2P (including addon Multi-P2P, Pattern P2P, etc.) executes native Memory Card behavior.
        if (level.isClientSide) {
            if (Ae2P2pMemoryCardBridge.isAimingAtP2p(
                level, context.getClickedPos(), context.getClickedFace(), hitLocation
            )) {
                return InteractionResult.SUCCESS;
            }
        } else if (player instanceof ServerPlayer serverPlayer) {
            InteractionResult p2pResult = Ae2P2pMemoryCardBridge.tryHandleP2pInteraction(serverPlayer, hand, context);
            if (p2pResult != null) {
                return p2pResult;
            }
        }

        // GTCEu Modern IDataStickInteractable machines/hatches/covers execute native Data Stick (闪存) behavior.
        if (level.isClientSide) {
            if (GtceuDataStickBridge.isDataStickTarget(level, context.getClickedPos(), context.getClickedFace())) {
                return InteractionResult.SUCCESS;
            }
        } else if (player instanceof ServerPlayer serverPlayer) {
            InteractionResult dsResult = GtceuDataStickBridge.tryHandleDataStickInteraction(serverPlayer, hand, context);
            if (dsResult != null) {
                return dsResult;
            }
        }

        if (player.isShiftKeyDown()) {
            if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
                BrushInteractionService.get().captureBlock(
                    serverPlayer, hand, context.getClickedPos(), context.getClickedFace(), hitLocation
                );
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        BrushStorageComponent storage = BrushComponents.get(stack);
        BrushMode mode = storage.mode();
        if (mode == BrushMode.DRAG_PAINT) {
            if (!storage.hasActiveConfig() && !level.isClientSide && player instanceof ServerPlayer serverPlayer) {
                BrushInteractionService.get().applySingle(
                    serverPlayer, hand, context.getClickedPos(), context.getClickedFace(), hitLocation
                );
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
            if (mode == BrushMode.BOX_SELECT) {
                BrushInteractionService.get().handleBoxAnchorClick(
                    serverPlayer, hand, context.getClickedPos(), context.getClickedFace()
                );
            } else {
                BrushInteractionService.get().applySingle(
                    serverPlayer, hand, context.getClickedPos(), context.getClickedFace(), hitLocation
                );
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return InteractionResult.PASS;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
                BrushInteractionService.get().clearActiveConfig(serverPlayer, hand);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        BrushStorageComponent storage = BrushComponents.get(stack);
        if (storage.mode() == BrushMode.BOX_SELECT && storage.boxAnchorPos().isPresent()) {
            if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
                BrushInteractionService.get().cancelBoxAnchor(serverPlayer, hand);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        return InteractionResultHolder.pass(stack);
    }

    @Override
    public void appendHoverText(
        ItemStack stack,
        @Nullable Level level,
        List<Component> tooltipComponents,
        TooltipFlag tooltipFlag
    ) {
        BrushStorageComponent storage = BrushComponents.get(stack);
        TooltipBuilder builder = new TooltipBuilder();

        if (storage.activeConfig().isPresent()) {
            BrushConfigData active = storage.activeConfig().get();
            String label = active.displayLabel().isEmpty()
                ? active.sourceBlockId().toString()
                : active.displayLabel();
            builder.line(Component.translatable("tooltip.config_brush.active_config", label)
                .withStyle(ChatFormatting.AQUA));
            builder.line(Component.translatable("tooltip.config_brush.source_block", active.sourceBlockId().toString())
                .withStyle(ChatFormatting.GRAY));
        } else {
            builder.line(Component.translatable("tooltip.config_brush.active_config",
                Component.translatable("tooltip.config_brush.empty"))
                .withStyle(ChatFormatting.DARK_GRAY));
        }

        if (GtceuDataStickBridge.hasStoredDataStick(stack)) {
            builder.line(Component.translatable("tooltip.config_brush.gtceu_data_stick_loaded")
                .withStyle(ChatFormatting.LIGHT_PURPLE));
        }

        builder.line(Component.translatable("tooltip.config_brush.mode",
            Component.translatable(storage.mode().translationKey()))
            .withStyle(ChatFormatting.YELLOW));
        builder.line(Component.translatable("tooltip.config_brush.presets_count",
            storage.filledPresetCount(), BrushStorageComponent.PRESET_COUNT)
            .withStyle(ChatFormatting.GRAY));

        if (!isClientShiftDown()) {
            builder.line(Component.translatable("tooltip.config_brush.hold_shift")
                .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        } else {
            builder.emptyLine();
            builder.line(Component.translatable("tooltip.config_brush.controls_header")
                .withStyle(ChatFormatting.GOLD));
            builder.line(Component.translatable("tooltip.config_brush.control.capture")
                .withStyle(ChatFormatting.GRAY));
            builder.line(Component.translatable("tooltip.config_brush.control.clear")
                .withStyle(ChatFormatting.GRAY));
            builder.line(Component.translatable("tooltip.config_brush.control.mode")
                .withStyle(ChatFormatting.GRAY));
            builder.line(Component.translatable("tooltip.config_brush.control.scroll")
                .withStyle(ChatFormatting.GRAY));
            builder.line(Component.translatable("tooltip.config_brush.control.radial")
                .withStyle(ChatFormatting.GRAY));
            builder.line(Component.translatable("tooltip.config_brush.control.relative_facing")
                .withStyle(ChatFormatting.GRAY));
            builder.line(Component.translatable("tooltip.config_brush.control.consumables")
                .withStyle(ChatFormatting.GRAY));
            builder.line(Component.translatable("tooltip.config_brush.control.undo")
                .withStyle(ChatFormatting.GRAY));

            Component onText = Component.translatable("tooltip.config_brush.on").withStyle(ChatFormatting.GREEN);
            Component offText = Component.translatable("tooltip.config_brush.off").withStyle(ChatFormatting.RED);
            builder.emptyLine();
            builder.line(Component.translatable("tooltip.config_brush.consumables_state",
                storage.applyConsumables() ? onText : offText)
                .withStyle(ChatFormatting.GRAY));
            builder.line(Component.translatable("tooltip.config_brush.relative_facing_state",
                storage.relativeFacing() ? onText : offText)
                .withStyle(ChatFormatting.GRAY));

            storage.activeConfig().ifPresent(active -> {
                if (!active.previewSummary().isEmpty()) {
                    builder.emptyLine();
                    builder.line(Component.translatable("tooltip.config_brush.summary_header")
                        .withStyle(ChatFormatting.AQUA));
                    for (Map.Entry<String, String> entry : active.previewSummary().entrySet()) {
                        builder.line(Component.literal("  " + entry.getKey() + ": " + entry.getValue())
                            .withStyle(ChatFormatting.GRAY));
                    }
                }
                if (active.hasConsumables()) {
                    builder.line(Component.translatable("tooltip.config_brush.consumables_needed",
                        active.totalConsumableCount())
                        .withStyle(ChatFormatting.GOLD));
                }
            });
        }

        builder.appendTo(tooltipComponents);
    }

    private static boolean isClientShiftDown() {
        if (FMLEnvironment.dist != Dist.CLIENT) {
            return false;
        }
        return ClientShiftCheck.isShiftDown();
    }

    private static final class ClientShiftCheck {
        private static boolean isShiftDown() {
            return net.minecraft.client.gui.screens.Screen.hasShiftDown();
        }
    }
}
