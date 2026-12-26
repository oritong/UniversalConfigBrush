package com.oritong.configbrush.core.security;

import com.oritong.configbrush.core.config.ConfigBrushServerConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Server-authoritative permission, reach, chunk, spawn-protection, and claim guard
 * evaluated before every capture, apply, and undo operation.
 */
public final class BrushPermissionGuard {
    @FunctionalInterface
    public interface PermissionHook {
        boolean canModify(ServerPlayer player, ServerLevel level, BlockPos pos);
    }

    private static final List<PermissionHook> HOOKS = new CopyOnWriteArrayList<>();

    private static volatile boolean claimsInitialized = false;
    private static volatile boolean ftbChunksLoaded = false;
    private static volatile boolean opClaimsLoaded = false;

    private BrushPermissionGuard() {
    }

    public static void registerHook(PermissionHook hook) {
        HOOKS.add(Objects.requireNonNull(hook, "hook must not be null"));
    }

    public static void clearHooks() {
        HOOKS.clear();
    }

    public static double standardReach(ServerPlayer player) {
        return Math.max(player.blockInteractionRange() + 2.5, 8.0);
    }

    public static double boxReach(ServerPlayer player) {
        return Math.max(standardReach(player), ConfigBrushServerConfig.maxBoxSideLength() + 12.0);
    }

    public static boolean canCapture(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return canModifyBlock(player, level, pos, standardReach(player));
    }

    public static boolean canApplySingleOrDrag(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return canModifyBlock(player, level, pos, standardReach(player));
    }

    public static boolean canUndo(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return canModifyBlock(player, level, pos, standardReach(player));
    }

    public static boolean canUseBoxBounds(ServerPlayer player, ServerLevel level, BlockPos anchorA, BlockPos anchorB) {
        if (player == null || level == null || anchorA == null || anchorB == null) {
            return false;
        }
        double maxReach = boxReach(player);
        if (!isWithinReach(player, anchorA, maxReach) || !isWithinReach(player, anchorB, maxReach)) {
            return false;
        }
        int sizeX = Math.abs(anchorA.getX() - anchorB.getX()) + 1;
        int sizeY = Math.abs(anchorA.getY() - anchorB.getY()) + 1;
        int sizeZ = Math.abs(anchorA.getZ() - anchorB.getZ()) + 1;
        int maxSide = ConfigBrushServerConfig.maxBoxSideLength();
        if (sizeX > maxSide || sizeY > maxSide || sizeZ > maxSide) {
            return false;
        }
        long volume = (long) sizeX * sizeY * sizeZ;
        return volume <= ConfigBrushServerConfig.maxBatchBlockCount();
    }

    public static boolean canApplyBoxBlock(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return canModifyBlock(player, level, pos, boxReach(player));
    }

    public static boolean canModifyBlock(ServerPlayer player, ServerLevel level, BlockPos pos, double maxReach) {
        if (player == null || level == null || pos == null) {
            return false;
        }
        if (!level.isLoaded(pos)) {
            return false;
        }
        if (!level.getWorldBorder().isWithinBounds(pos)) {
            return false;
        }
        if (!isWithinReach(player, pos, maxReach)) {
            return false;
        }
        MinecraftServer server = level.getServer();
        if (server != null && server.isUnderSpawnProtection(level, pos, player)) {
            return false;
        }
        if (!level.mayInteract(player, pos)) {
            return false;
        }
        if (player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())) {
            return false;
        }
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
        if (ConfigBrushServerConfig.isBlockBlocked(blockId)) {
            return false;
        }
        for (PermissionHook hook : HOOKS) {
            try {
                if (!hook.canModify(player, level, pos)) {
                    return false;
                }
            } catch (Throwable ignored) {
                // Never crash on third-party permission hook failures.
            }
        }
        return checkExternalClaims(player, level, pos);
    }

    private static boolean isWithinReach(ServerPlayer player, BlockPos pos, double maxReach) {
        Vec3 center = Vec3.atCenterOf(pos);
        return player.getEyePosition().distanceToSqr(center) <= maxReach * maxReach;
    }

    private static boolean checkExternalClaims(ServerPlayer player, ServerLevel level, BlockPos pos) {
        ensureClaimsInitialized();
        if (ftbChunksLoaded && !checkFtbChunks(player, level, pos)) {
            return false;
        }
        if (opClaimsLoaded && !checkOpenPartiesAndClaims(player, level, pos)) {
            return false;
        }
        return true;
    }

    private static void ensureClaimsInitialized() {
        if (claimsInitialized) {
            return;
        }
        try {
            ModList modList = ModList.get();
            if (modList != null) {
                ftbChunksLoaded = modList.isLoaded("ftbchunks");
                opClaimsLoaded = modList.isLoaded("openpartiesandclaims");
            }
        } catch (Throwable ignored) {
            ftbChunksLoaded = false;
            opClaimsLoaded = false;
        }
        claimsInitialized = true;
    }

    private static boolean checkFtbChunks(ServerPlayer player, ServerLevel level, BlockPos pos) {
        try {
            Class<?> apiClass = Class.forName("dev.ftb.mods.ftbchunks.api.FTBChunksAPI");
            Method apiMethod = apiClass.getMethod("api");
            Object api = apiMethod.invoke(null);
            if (api == null) {
                return true;
            }
            Method getManager = api.getClass().getMethod("getManager");
            Object manager = getManager.invoke(api);
            if (manager == null) {
                return true;
            }
            Class<?> chunkDimPosClass = Class.forName("dev.ftb.mods.ftblibrary.math.ChunkDimPos");
            Object chunkDimPos = chunkDimPosClass
                .getConstructor(net.minecraft.world.level.Level.class, BlockPos.class)
                .newInstance(level, pos);
            Method getChunk = manager.getClass().getMethod("getChunk", chunkDimPosClass);
            Object claimedChunk = getChunk.invoke(manager, chunkDimPos);
            if (claimedChunk == null) {
                return true;
            }
            Method canEdit = claimedChunk.getClass().getMethod("canEdit", net.minecraft.world.entity.player.Player.class);
            Object result = canEdit.invoke(claimedChunk, player);
            return !(result instanceof Boolean allowed) || allowed;
        } catch (Throwable ignored) {
            // Soft reflective check: fail open if API signature differs.
            return true;
        }
    }

    private static boolean checkOpenPartiesAndClaims(ServerPlayer player, ServerLevel level, BlockPos pos) {
        try {
            Class<?> apiClass = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
            Method getMethod = apiClass.getMethod("get", MinecraftServer.class);
            MinecraftServer server = level.getServer();
            if (server == null) {
                return true;
            }
            Object api = getMethod.invoke(null, server);
            if (api == null) {
                return true;
            }
            Method getProtection = api.getClass().getMethod("getChunkProtection");
            Object protection = getProtection.invoke(api);
            if (protection == null) {
                return true;
            }
            Method onBlockInteraction = protection.getClass().getMethod(
                "onBlockInteraction",
                net.minecraft.world.entity.Entity.class,
                net.minecraft.world.InteractionHand.class,
                net.minecraft.world.item.ItemStack.class,
                ServerLevel.class,
                BlockPos.class,
                net.minecraft.core.Direction.class,
                boolean.class,
                boolean.class
            );
            Object protectedFlag = onBlockInteraction.invoke(
                protection,
                player,
                net.minecraft.world.InteractionHand.MAIN_HAND,
                player.getMainHandItem(),
                level,
                pos,
                net.minecraft.core.Direction.UP,
                false,
                true
            );
            return !(protectedFlag instanceof Boolean isProtected) || !isProtected;
        } catch (Throwable ignored) {
            // Soft reflective check: fail open if API signature differs.
            return true;
        }
    }
}
