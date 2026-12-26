package com.oritong.configbrush.api;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;

/**
 * Context passed into {@link IConfigAdapter} for support checks, capture, preview, apply, and undo.
 */
public record BrushContext(
    Level level,
    BlockPos pos,
    BlockState state,
    @Nullable BlockEntity blockEntity,
    @Nullable Player player,
    @Nullable Direction clickedFace,
    @Nullable Direction sourceFacing
) {
    public BrushContext {
        Objects.requireNonNull(level, "level must not be null");
        Objects.requireNonNull(pos, "pos must not be null");
        Objects.requireNonNull(state, "state must not be null");
        pos = pos.immutable();
    }

    public static BrushContext of(Level level, BlockPos pos, @Nullable Player player, @Nullable Direction clickedFace) {
        BlockPos immutablePos = pos.immutable();
        BlockState state = level.getBlockState(immutablePos);
        BlockEntity blockEntity = level.getBlockEntity(immutablePos);
        return new BrushContext(level, immutablePos, state, blockEntity, player, clickedFace, null);
    }

    public BrushContext withSourceFacing(@Nullable Direction newSourceFacing) {
        return new BrushContext(level, pos, state, blockEntity, player, clickedFace, newSourceFacing);
    }

    public BrushContext refreshed() {
        return new BrushContext(level, pos, level.getBlockState(pos), level.getBlockEntity(pos), player, clickedFace, sourceFacing);
    }

    public ResourceLocation blockId() {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock());
    }

    public boolean isClientSide() {
        return level.isClientSide();
    }

    public Optional<Direction> targetHorizontalFacing() {
        return extractHorizontalFacing(state);
    }

    public Direction remapDirection(Direction original, boolean relativeFacing) {
        if (!relativeFacing) {
            return original;
        }
        return RelativeFacingUtil.remap(original, sourceFacing, targetHorizontalFacing().orElse(null));
    }

    public static Optional<Direction> extractHorizontalFacing(BlockState state) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return Optional.of(state.getValue(BlockStateProperties.HORIZONTAL_FACING));
        }
        if (state.hasProperty(BlockStateProperties.FACING)) {
            Direction dir = state.getValue(BlockStateProperties.FACING);
            if (dir.getAxis().isHorizontal()) {
                return Optional.of(dir);
            }
        }
        if (state.hasProperty(BlockStateProperties.FACING_HOPPER)) {
            Direction dir = state.getValue(BlockStateProperties.FACING_HOPPER);
            if (dir.getAxis().isHorizontal()) {
                return Optional.of(dir);
            }
        }
        return Optional.empty();
    }
}
