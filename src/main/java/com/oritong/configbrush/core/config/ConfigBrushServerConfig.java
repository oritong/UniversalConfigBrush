package com.oritong.configbrush.core.config;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;

/**
 * Server-authoritative configuration for Universal Config Brush.
 * All getters safely return defaults when the spec is not loaded (e.g. during unit tests).
 */
public final class ConfigBrushServerConfig {
    public static final int DEFAULT_MAX_BOX_SIDE_LENGTH = 16;
    public static final int DEFAULT_MAX_BATCH_BLOCK_COUNT = 512;
    public static final int DEFAULT_DRAG_PAINT_TICK_COOLDOWN = 2;
    public static final int DEFAULT_UNDO_HISTORY_SIZE = 5;
    public static final int DEFAULT_UNDO_EXPIRE_SECONDS = 300;
    public static final boolean DEFAULT_ALLOW_CONSUMABLE_AUTO_INSERT = true;

    public static final ModConfigSpec SPEC;

    private static final ModConfigSpec.IntValue MAX_BOX_SIDE_LENGTH;
    private static final ModConfigSpec.IntValue MAX_BATCH_BLOCK_COUNT;
    private static final ModConfigSpec.IntValue DRAG_PAINT_TICK_COOLDOWN;
    private static final ModConfigSpec.IntValue UNDO_HISTORY_SIZE;
    private static final ModConfigSpec.IntValue UNDO_EXPIRE_SECONDS;
    private static final ModConfigSpec.BooleanValue ALLOW_CONSUMABLE_AUTO_INSERT;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> DISABLED_ADAPTERS;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> GLOBAL_BLOCKED_BLOCKS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.push("limits");
        MAX_BOX_SIDE_LENGTH = builder
            .comment("Maximum side length allowed for 3D box selection.")
            .defineInRange("maxBoxSideLength", DEFAULT_MAX_BOX_SIDE_LENGTH, 1, 64);
        MAX_BATCH_BLOCK_COUNT = builder
            .comment("Maximum number of blocks modified in a single batch/box operation.")
            .defineInRange("maxBatchBlockCount", DEFAULT_MAX_BATCH_BLOCK_COUNT, 1, 4096);
        DRAG_PAINT_TICK_COOLDOWN = builder
            .comment("Minimum tick cooldown between drag-paint batches per player.")
            .defineInRange("dragPaintTickCooldown", DEFAULT_DRAG_PAINT_TICK_COOLDOWN, 1, 20);
        builder.pop();

        builder.push("undo");
        UNDO_HISTORY_SIZE = builder
            .comment("Maximum number of unified undo entries retained in memory per player.")
            .defineInRange("undoHistorySize", DEFAULT_UNDO_HISTORY_SIZE, 1, 50);
        UNDO_EXPIRE_SECONDS = builder
            .comment("Seconds before an undo entry expires in memory.")
            .defineInRange("undoExpireSeconds", DEFAULT_UNDO_EXPIRE_SECONDS, 10, 3600);
        builder.pop();

        builder.push("gameplay");
        ALLOW_CONSUMABLE_AUTO_INSERT = builder
            .comment("Whether the brush may automatically insert physical consumables (upgrades, covers, etc.) from player inventory.")
            .define("allowConsumableAutoInsert", DEFAULT_ALLOW_CONSUMABLE_AUTO_INSERT);
        builder.pop();

        builder.push("filters");
        DISABLED_ADAPTERS = builder
            .comment("Adapter ResourceLocation IDs disabled globally on this server.")
            .defineListAllowEmpty("disabledAdapters", List.of(), () -> "", ConfigBrushServerConfig::isValidResourceLocationEntry);
        GLOBAL_BLOCKED_BLOCKS = builder
            .comment("Block ResourceLocation IDs blocked from brush capture/apply/undo.")
            .defineListAllowEmpty("globalBlockedBlocks", List.of(), () -> "", ConfigBrushServerConfig::isValidResourceLocationEntry);
        builder.pop();

        SPEC = builder.build();
    }

    private ConfigBrushServerConfig() {
    }

    private static boolean isValidResourceLocationEntry(Object value) {
        return value instanceof String str && ResourceLocation.tryParse(str) != null;
    }

    public static int maxBoxSideLength() {
        return SPEC.isLoaded() ? MAX_BOX_SIDE_LENGTH.get() : DEFAULT_MAX_BOX_SIDE_LENGTH;
    }

    public static int maxBatchBlockCount() {
        return SPEC.isLoaded() ? MAX_BATCH_BLOCK_COUNT.get() : DEFAULT_MAX_BATCH_BLOCK_COUNT;
    }

    public static int dragPaintTickCooldown() {
        return SPEC.isLoaded() ? DRAG_PAINT_TICK_COOLDOWN.get() : DEFAULT_DRAG_PAINT_TICK_COOLDOWN;
    }

    public static int undoHistorySize() {
        return SPEC.isLoaded() ? UNDO_HISTORY_SIZE.get() : DEFAULT_UNDO_HISTORY_SIZE;
    }

    public static int undoExpireSeconds() {
        return SPEC.isLoaded() ? UNDO_EXPIRE_SECONDS.get() : DEFAULT_UNDO_EXPIRE_SECONDS;
    }

    public static long undoExpireTicks() {
        return undoExpireSeconds() * 20L;
    }

    public static boolean allowConsumableAutoInsert() {
        return SPEC.isLoaded() ? ALLOW_CONSUMABLE_AUTO_INSERT.get() : DEFAULT_ALLOW_CONSUMABLE_AUTO_INSERT;
    }

    public static List<? extends String> disabledAdapters() {
        return SPEC.isLoaded() ? DISABLED_ADAPTERS.get() : List.of();
    }

    public static List<? extends String> globalBlockedBlocks() {
        return SPEC.isLoaded() ? GLOBAL_BLOCKED_BLOCKS.get() : List.of();
    }

    public static boolean isAdapterDisabled(ResourceLocation adapterId) {
        if (adapterId == null) {
            return false;
        }
        String key = adapterId.toString();
        for (String disabled : disabledAdapters()) {
            if (key.equals(disabled)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isBlockBlocked(ResourceLocation blockId) {
        if (blockId == null) {
            return false;
        }
        String key = blockId.toString();
        for (String blocked : globalBlockedBlocks()) {
            if (key.equals(blocked)) {
                return true;
            }
        }
        return false;
    }
}
