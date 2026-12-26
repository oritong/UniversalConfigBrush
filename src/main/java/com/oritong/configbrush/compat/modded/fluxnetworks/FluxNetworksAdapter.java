package com.oritong.configbrush.compat.modded.fluxnetworks;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Native soft-compat adapter for Flux Networks 1.21.1 ({@code TileFluxDevice}).
 *
 * <p>Supports pure virtual configs:
 * <ul>
 *   <li>Network ID ({@code getNetworkID / setConnectionOwner / connectToNetwork})</li>
 *   <li>Transfer limit ({@code getRawLimit / setLimit})</li>
 *   <li>Priority ({@code getRawPriority / setPriority})</li>
 *   <li>Disable/ignore limit ({@code getDisableLimit / setDisableLimit})</li>
 *   <li>Surge mode ({@code getSurgeMode / setSurgeMode})</li>
 *   <li>Chunk loading ({@code isForcedLoading / setForcedLoading}), gated by permission level &gt;= 2
 *       or {@code canPlayerAccess(player)}</li>
 * </ul>
 */
public final class FluxNetworksAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "fluxnetworks");

    private static final String CLS_FLUX_DEVICE = "sonar.fluxnetworks.common.device.TileFluxDevice";

    private static final String KEY_NETWORK_ID = "network_id";
    private static final String KEY_LIMIT = "limit";
    private static final String KEY_PRIORITY = "priority";
    private static final String KEY_DISABLE_LIMIT = "disable_limit";
    private static final String KEY_SURGE_MODE = "surge_mode";
    private static final String KEY_FORCED_LOADING = "forced_loading";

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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_FLUX_DEVICE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        int netId = ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getNetworkID").orElse(-1), -1);
        long limit = ReflectiveBridge.asLong(ReflectiveBridge.invoke(be, "getRawLimit").orElse(0L), 0L);
        int priority = ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getRawPriority").orElse(0), 0);
        boolean disableLimit = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getDisableLimit").orElse(false), false);
        boolean surgeMode = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getSurgeMode").orElse(false), false);
        boolean forcedLoading = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "isForcedLoading").orElse(false), false);

        payload.putInt(KEY_NETWORK_ID, netId);
        payload.putLong(KEY_LIMIT, limit);
        payload.putInt(KEY_PRIORITY, priority);
        payload.putBoolean(KEY_DISABLE_LIMIT, disableLimit);
        payload.putBoolean(KEY_SURGE_MODE, surgeMode);
        payload.putBoolean(KEY_FORCED_LOADING, forcedLoading);

        summary.put("network", String.valueOf(netId));
        summary.put("limit", disableLimit ? "unlimited" : String.valueOf(limit));
        summary.put("priority", String.valueOf(priority));
        if (surgeMode) summary.put("surge", "on");
        if (forcedLoading) summary.put("chunkload", "on");

        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            List.of(),
            summary
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Flux Networks target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a Flux Networks device");
        }
        if (!canAccess(be, ctx.player())) {
            return ConfigDiff.rejected("No permission to modify this Flux device");
        }
        CompoundTag payload = data.virtualPayload();
        boolean comparedAny = false;
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();

        if (payload.contains(KEY_NETWORK_ID)) {
            comparedAny = true;
            compareInt(changes, "network", ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getNetworkID").orElse(-1), -1), payload.getInt(KEY_NETWORK_ID));
        }
        if (payload.contains(KEY_LIMIT)) {
            comparedAny = true;
            compareLong(changes, "limit", ReflectiveBridge.asLong(ReflectiveBridge.invoke(be, "getRawLimit").orElse(0L), 0L), payload.getLong(KEY_LIMIT));
        }
        if (payload.contains(KEY_PRIORITY)) {
            comparedAny = true;
            compareInt(changes, "priority", ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getRawPriority").orElse(0), 0), payload.getInt(KEY_PRIORITY));
        }
        if (payload.contains(KEY_DISABLE_LIMIT)) {
            comparedAny = true;
            compareBool(changes, "disable_limit", ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getDisableLimit").orElse(false), false), payload.getBoolean(KEY_DISABLE_LIMIT));
        }
        if (payload.contains(KEY_SURGE_MODE)) {
            comparedAny = true;
            compareBool(changes, "surge_mode", ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getSurgeMode").orElse(false), false), payload.getBoolean(KEY_SURGE_MODE));
        }

        if (payload.contains(KEY_FORCED_LOADING) && canToggleChunkLoad(be, ctx.player())) {
            comparedAny = true;
            compareBool(changes, "chunk_load", ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "isForcedLoading").orElse(false), false), payload.getBoolean(KEY_FORCED_LOADING));
        }

        if (!comparedAny) {
            return ConfigDiff.incompatible("Flux device blueprint has no recognized fields");
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Flux device configuration already matches");
        }
        return ConfigDiff.compatible(changes, "Flux device ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Flux Networks target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a Flux Networks device");
        }
        if (!canAccess(be, ctx.player())) {
            return ApplyResult.rejected("No permission to modify this Flux device");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = payload.contains(KEY_NETWORK_ID)
            || payload.contains(KEY_LIMIT)
            || payload.contains(KEY_PRIORITY)
            || payload.contains(KEY_DISABLE_LIMIT)
            || payload.contains(KEY_SURGE_MODE)
            || (payload.contains(KEY_FORCED_LOADING) && canToggleChunkLoad(be, ctx.player()));
        if (!comparedAny) {
            return ApplyResult.incompatible("Flux device blueprint has no recognized fields");
        }

        int wantNet = payload.getInt(KEY_NETWORK_ID);
        int curNet = ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getNetworkID").orElse(-1), -1);
        if (payload.contains(KEY_NETWORK_ID) && curNet != wantNet) {
            ReflectiveBridge.invokeAny(be, "connectToNetwork", wantNet);
            if (ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getNetworkID").orElse(-1), -1) != wantNet) {
                ReflectiveBridge.invokeAny(be, "setNetworkID", wantNet);
            }
            if (ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getNetworkID").orElse(-1), -1) != wantNet) {
                ReflectiveBridge.setField(be, "mNetworkID", wantNet);
            }
            if (ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getNetworkID").orElse(-1), -1) == wantNet) {
                modified = true;
            }
        }

        long wantLimit = payload.getLong(KEY_LIMIT);
        if (payload.contains(KEY_LIMIT) && ReflectiveBridge.asLong(ReflectiveBridge.invoke(be, "getRawLimit").orElse(0L), 0L) != wantLimit) {
            ReflectiveBridge.invokeAny(be, "setLimit", wantLimit);
            modified = true;
        }

        int wantPriority = payload.getInt(KEY_PRIORITY);
        if (payload.contains(KEY_PRIORITY) && ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getRawPriority").orElse(0), 0) != wantPriority) {
            ReflectiveBridge.invokeAny(be, "setPriority", wantPriority);
            modified = true;
        }

        boolean wantDisable = payload.getBoolean(KEY_DISABLE_LIMIT);
        if (payload.contains(KEY_DISABLE_LIMIT) && ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getDisableLimit").orElse(false), false) != wantDisable) {
            ReflectiveBridge.invokeAny(be, "setDisableLimit", wantDisable);
            modified = true;
        }

        boolean wantSurge = payload.getBoolean(KEY_SURGE_MODE);
        if (payload.contains(KEY_SURGE_MODE) && ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getSurgeMode").orElse(false), false) != wantSurge) {
            ReflectiveBridge.invokeAny(be, "setSurgeMode", wantSurge);
            modified = true;
        }

        // Security check: chunk loading only applied when player has OP or verified network access.
        if (payload.contains(KEY_FORCED_LOADING) && canToggleChunkLoad(be, ctx.player())) {
            boolean wantForce = payload.getBoolean(KEY_FORCED_LOADING);
            boolean curForce = ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "isForcedLoading").orElse(false), false);
            if (curForce != wantForce) {
                ReflectiveBridge.invokeAny(be, "setForcedLoading", wantForce);
                modified = true;
            }
        }

        if (!modified) {
            return ApplyResult.noChange("Flux device unchanged");
        }
        ReflectiveBridge.invoke(be, "markFullUpdate");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Flux Networks configuration");
    }

    private static boolean canAccess(BlockEntity be, Player player) {
        if (player == null) {
            return false;
        }
        if (player.hasPermissions(2)) {
            return true;
        }
        return ReflectiveBridge.asBoolean(
            ReflectiveBridge.invokeAny(be, "canPlayerAccess", player).orElse(true),
            true
        );
    }

    private static boolean canToggleChunkLoad(BlockEntity be, Player player) {
        if (player == null) {
            return false;
        }
        if (player.hasPermissions(2)) {
            return true;
        }
        return ReflectiveBridge.asBoolean(
            ReflectiveBridge.invokeAny(be, "canPlayerAccess", player).orElse(false),
            false
        );
    }

    private static void compareInt(List<ConfigDiff.DiffEntry> out, String key, int cur, int want) {
        if (cur != want) out.add(new ConfigDiff.DiffEntry(key, String.valueOf(cur), String.valueOf(want)));
    }

    private static void compareLong(List<ConfigDiff.DiffEntry> out, String key, long cur, long want) {
        if (cur != want) out.add(new ConfigDiff.DiffEntry(key, String.valueOf(cur), String.valueOf(want)));
    }

    private static void compareBool(List<ConfigDiff.DiffEntry> out, String key, boolean cur, boolean want) {
        if (cur != want) out.add(new ConfigDiff.DiffEntry(key, String.valueOf(cur), String.valueOf(want)));
    }
}
