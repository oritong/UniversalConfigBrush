package com.oritong.configbrush.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.client.IItemDecorator;

import java.util.Optional;

/**
 * Renders a 0.5x source-machine icon at the bottom-right corner of the brush item
 * whenever an active configuration is loaded.
 */
public final class BrushItemDecorator implements IItemDecorator {
    @Override
    public boolean render(GuiGraphics guiGraphics, Font font, ItemStack stack, int xOffset, int yOffset) {
        BrushStorageComponent storage = BrushComponents.get(stack);
        Optional<BrushConfigData> activeOpt = storage.activeConfig();
        if (activeOpt.isEmpty()) {
            return false;
        }

        ItemStack badgeStack = resolveIconStack(activeOpt.get().sourceBlockId());
        if (badgeStack.isEmpty()) {
            return false;
        }

        PoseStack pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(xOffset + 8.0F, yOffset + 8.0F, 200.0F);
        pose.scale(0.5F, 0.5F, 0.5F);
        guiGraphics.renderFakeItem(badgeStack, 0, 0);
        pose.popPose();
        return true;
    }

    /**
     * Safely resolves an {@link ItemStack} icon for a captured source block id, skipping air
     * and falling back to an item of the same id if the block has no direct BlockItem.
     */
    public static ItemStack resolveIconStack(ResourceLocation sourceBlockId) {
        if (sourceBlockId == null) {
            return ItemStack.EMPTY;
        }
        Optional<Block> blockOpt = BuiltInRegistries.BLOCK.getOptional(sourceBlockId);
        if (blockOpt.isPresent()) {
            Block block = blockOpt.get();
            if (block != Blocks.AIR) {
                Item blockItem = block.asItem();
                if (blockItem != Items.AIR) {
                    return new ItemStack(blockItem);
                }
            }
        }
        Optional<Item> itemOpt = BuiltInRegistries.ITEM.getOptional(sourceBlockId);
        if (itemOpt.isPresent() && itemOpt.get() != Items.AIR) {
            return new ItemStack(itemOpt.get());
        }
        return ItemStack.EMPTY;
    }

    /**
     * Resolves a concise human-readable display label for a config snapshot.
     */
    public static String resolveDisplayLabel(BrushConfigData data) {
        if (data == null) {
            return "";
        }
        if (!data.displayLabel().isBlank()) {
            return data.displayLabel();
        }
        Optional<Block> blockOpt = BuiltInRegistries.BLOCK.getOptional(data.sourceBlockId());
        if (blockOpt.isPresent() && blockOpt.get() != Blocks.AIR) {
            return blockOpt.get().getName().getString();
        }
        return data.sourceBlockId().getPath();
    }
}
